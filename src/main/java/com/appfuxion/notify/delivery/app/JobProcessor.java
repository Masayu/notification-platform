package com.appfuxion.notify.delivery.app;

import com.appfuxion.notify.delivery.domain.FailureOutcome;
import com.appfuxion.notify.delivery.domain.JobStatus;
import com.appfuxion.notify.delivery.domain.NotificationJob;
import com.appfuxion.notify.delivery.domain.RetryPolicy;
import com.appfuxion.notify.delivery.infra.NotificationJobRepository;
import com.appfuxion.notify.delivery.provider.ProviderCircuitBreakers;
import com.appfuxion.notify.delivery.provider.ProviderClient;
import com.appfuxion.notify.delivery.provider.ProviderResult;
import com.appfuxion.notify.delivery.ratelimit.ChannelRateLimiter;
import com.appfuxion.notify.delivery.rules.RuleContext;
import com.appfuxion.notify.delivery.rules.RuleDecision;
import com.appfuxion.notify.delivery.rules.RuleEngine;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import com.appfuxion.notify.shared.logging.Masker;
import com.appfuxion.notify.shared.logging.MdcKeys;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers one notification job. Safe to run twice for the same job: the claim is a compare-and-set on
 * the job version plus a lease, and the provider call carries the job id as its idempotency key.
 */
@Component
public class JobProcessor {

    public enum Result { SENT, RETRY_SCHEDULED, FAILED, SKIPPED, DISCARDED, DELAYED, RELEASED, NOT_OWNED }

    private static final Logger log = LoggerFactory.getLogger(JobProcessor.class);

    private record JobContext(String template, boolean transactional, String email, String phone, ZoneId zone) {
    }

    private record Outcome(Result result, int retryCount) {
    }

    /** What happened to a job, with the owner needed to report it to the campaign. campaignId is null when not owned. */
    public record Processed(Result result, TenantId tenantId, UUID campaignId) {
        /** The terminal job status this result produced, or null when the job is not finished. */
        public JobStatus terminalStatus() {
            return switch (result) {
                case SENT -> JobStatus.SENT;
                case FAILED -> JobStatus.FAILED;
                case SKIPPED -> JobStatus.SKIPPED;
                case DISCARDED -> JobStatus.DISCARDED;
                default -> null;
            };
        }
    }

    private final NotificationJobRepository jobs;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final RuleEngine rules;
    private final ChannelRateLimiter limiter;
    private final ProviderCircuitBreakers breakers;
    private final ProviderClient provider;
    private final RetryPolicy retryPolicy;
    private final DeliveryEvents events;
    private final DeliveryMetrics metrics;
    private final DeliveryProperties props;
    private final Clock clock;

    public JobProcessor(NotificationJobRepository jobs, JdbcTemplate jdbc, TransactionTemplate tx, RuleEngine rules,
                        ChannelRateLimiter limiter, ProviderCircuitBreakers breakers, ProviderClient provider,
                        RetryPolicy retryPolicy, DeliveryEvents events,
                        DeliveryMetrics metrics, DeliveryProperties props, Clock clock) {
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.tx = tx;
        this.rules = rules;
        this.limiter = limiter;
        this.breakers = breakers;
        this.provider = provider;
        this.retryPolicy = retryPolicy;
        this.events = events;
        this.metrics = metrics;
        this.props = props;
        this.clock = clock;
    }

    public Processed process(UUID jobId) {
        long started = System.nanoTime();
        NotificationJob job = claim(jobId);
        if (job == null) {
            return new Processed(Result.NOT_OWNED, null, null);
        }
        MDC.put(MdcKeys.TENANT_ID, job.getTenantId().value());
        MDC.put(MdcKeys.CAMPAIGN_ID, job.getCampaignId().toString());
        MDC.put(MdcKeys.NOTIFICATION_ID, job.getId().toString());
        try {
            Outcome outcome = run(job);
            MDC.put(MdcKeys.RETRY_COUNT, String.valueOf(outcome.retryCount()));
            MDC.put(MdcKeys.STATUS, outcome.result().name());
            log.info("Notification processed");
            return new Processed(outcome.result(), job.getTenantId(), job.getCampaignId().value());
        } finally {
            metrics.processing(job.getChannel(), Duration.ofNanos(System.nanoTime() - started));
            MDC.remove(MdcKeys.TENANT_ID);
            MDC.remove(MdcKeys.CAMPAIGN_ID);
            MDC.remove(MdcKeys.NOTIFICATION_ID);
            MDC.remove(MdcKeys.RETRY_COUNT);
            MDC.remove(MdcKeys.STATUS);
            MDC.remove(MdcKeys.RECIPIENT);
        }
    }

    /** Compare-and-set claim: returns null when the job is finished, not due, or owned by someone else. */
    private NotificationJob claim(UUID jobId) {
        Instant now = clock.instant();
        try {
            return tx.execute(s -> {
                NotificationJob job = jobs.findById(jobId).orElse(null);
                if (job == null || job.getStatus().isTerminal()
                        || (job.getStatus() == JobStatus.PENDING && job.getNextAttemptAt().isAfter(now))) {
                    return null;
                }
                try {
                    job.markProcessing(now, props.getLease());
                } catch (IllegalStateException liveLease) {
                    return null;
                }
                return jobs.saveAndFlush(job);
            });
        } catch (OptimisticLockingFailureException lostRace) {
            return null;
        }
    }

    private Outcome run(NotificationJob job) {
        Instant now = clock.instant();
        JobContext ctx = loadContext(job);
        if (ctx == null) {
            return terminal(job, JobStatus.SKIPPED, "CAMPAIGN_NOT_FOUND");
        }
        String to = destination(job, ctx);
        if (to == null || to.isBlank()) {
            return terminal(job, JobStatus.SKIPPED, "NO_DESTINATION");
        }
        MDC.put(MdcKeys.RECIPIENT, Masker.maskAny(to)); // PII is masked before it can reach a log line
        RuleDecision decision = rules.evaluate(new RuleContext(job.getChannel(), job.getRecipientId(), ctx.zone(),
                ctx.transactional(), job.getContentHash(), job.getTenantId(), job.getCampaignId(), now));
        return switch (decision.action()) {
            case SKIP, REJECT -> terminal(job, JobStatus.SKIPPED, decision.reason());
            case DISCARD -> terminal(job, JobStatus.DISCARDED, decision.reason());
            case DELAY -> update(job, Result.DELAYED, j -> j.delay(decision.delayUntil()));
            case ALLOW -> deliver(job, ctx, to);
        };
    }

    private Outcome deliver(NotificationJob job, JobContext ctx, String to) {
        Channel channel = job.getChannel();
        CircuitBreaker breaker = breakers.forChannel(channel);
        if (!breaker.tryAcquirePermission()) {
            return release(job, props.getBreakerReleaseDelay());
        }
        long waitStart = System.nanoTime();
        boolean token = limiter.tryAcquire(channel, Duration.ofMillis(props.getRateWaitMs()));
        metrics.rateLimitWait(channel, Duration.ofNanos(System.nanoTime() - waitStart));
        if (!token) {
            breaker.releasePermission();
            return release(job, props.getRateReleaseDelay());
        }
        long callStart = System.nanoTime();
        ProviderResult result;
        try {
            result = provider.send(channel, job.getId().toString(), to, ctx.template());
        } catch (RuntimeException e) {
            result = ProviderResult.failure("EXCEPTION_" + e.getClass().getSimpleName());
        }
        long callNanos = System.nanoTime() - callStart;
        return switch (result.outcome()) {
            case SUCCESS -> {
                breaker.onSuccess(callNanos, TimeUnit.NANOSECONDS);
                yield sent(job, to, result.providerMessageId());
            }
            case RATE_LIMITED -> {
                breaker.releasePermission();
                yield release(job, props.getRateReleaseDelay());
            }
            case RETRYABLE_FAILURE -> {
                breaker.onError(callNanos, TimeUnit.NANOSECONDS, new RuntimeException(result.error()));
                yield failed(job, to, result.error());
            }
        };
    }

    private Outcome sent(NotificationJob claimed, String to, String providerMessageId) {
        Instant now = clock.instant();
        Outcome outcome = inTx(claimed, Result.SENT, job -> {
            job.markSent(now);
            recordAttempt(job, job.getRetryCount() + 1, "SENT", null, to);
            events.notificationSent(job, providerMessageId);
        });
        if (outcome.result() == Result.SENT) {
            metrics.notification("SENT", claimed.getChannel());
        }
        return outcome;
    }

    private Outcome failed(NotificationJob claimed, String to, String error) {
        Instant now = clock.instant();
        FailureOutcome[] holder = new FailureOutcome[1];
        Outcome outcome = inTx(claimed, null, job -> {
            holder[0] = job.recordFailure(error, retryPolicy, now, () -> ThreadLocalRandom.current().nextDouble());
            recordAttempt(job, job.getRetryCount(), "FAILED", error, to);
            if (holder[0] == FailureOutcome.FAILED_FINAL) {
                events.notificationFailed(job, error);
            }
        });
        if (outcome.result() == Result.NOT_OWNED) {
            return outcome;
        }
        if (holder[0] == FailureOutcome.FAILED_FINAL) {
            metrics.notification("FAILED", claimed.getChannel());
            return new Outcome(Result.FAILED, outcome.retryCount());
        }
        metrics.retry(claimed.getChannel());
        return new Outcome(Result.RETRY_SCHEDULED, outcome.retryCount());
    }

    private Outcome terminal(NotificationJob claimed, JobStatus status, String reason) {
        Outcome outcome = inTx(claimed, status == JobStatus.DISCARDED ? Result.DISCARDED : Result.SKIPPED, job -> {
            if (status == JobStatus.DISCARDED) {
                job.discard(reason);
            } else {
                job.skip(reason);
            }
            events.notificationSkipped(job, status.name(), reason);
        });
        if (outcome.result() != Result.NOT_OWNED) {
            metrics.notification(status.name(), claimed.getChannel());
        }
        return outcome;
    }

    private Outcome release(NotificationJob claimed, Duration delay) {
        Instant next = clock.instant().plus(delay);
        return update(claimed, Result.RELEASED, job -> job.releaseWithoutAttempt(next));
    }

    private Outcome update(NotificationJob claimed, Result result, Consumer<NotificationJob> change) {
        return inTx(claimed, result, change);
    }

    /** Reloads the job inside a transaction and applies the change; losing ownership is reported, not thrown. */
    private Outcome inTx(NotificationJob claimed, Result result, Consumer<NotificationJob> change) {
        try {
            return tx.execute(s -> {
                NotificationJob job = jobs.findById(claimed.getId()).orElseThrow();
                change.accept(job);
                jobs.saveAndFlush(job);
                return new Outcome(result, job.getRetryCount());
            });
        } catch (OptimisticLockingFailureException | IllegalStateException lostOwnership) {
            log.debug("Job {} no longer owned by this worker: {}", claimed.getId(), lostOwnership.toString());
            return new Outcome(Result.NOT_OWNED, claimed.getRetryCount());
        }
    }

    private void recordAttempt(NotificationJob job, int attemptNo, String outcome, String error, String to) {
        jdbc.update("""
                insert into delivery_attempt(tenant_id, campaign_id, notification_id, attempt_no, outcome, error,
                                             masked_recipient)
                values (?, ?, ?, ?, ?, ?, ?)""",
                job.getTenantId().value(), job.getCampaignId().value(), job.getId(), attemptNo, outcome, error,
                Masker.maskAny(to));
    }

    private JobContext loadContext(NotificationJob job) {
        var rows = jdbc.query("""
                select c.template, c.transactional, r.email, r.phone, coalesce(r.timezone, t.timezone)
                from campaign c
                join tenant t on t.id = c.tenant_id
                left join recipient r on r.tenant_id = c.tenant_id and r.campaign_id = c.id and r.recipient_id = ?
                where c.id = ? and c.tenant_id = ?""",
                (rs, i) -> new JobContext(rs.getString(1), rs.getBoolean(2), rs.getString(3), rs.getString(4),
                        ZoneId.of(rs.getString(5))),
                job.getRecipientId().value(), job.getCampaignId().value(), job.getTenantId().value());
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static String destination(NotificationJob job, JobContext ctx) {
        return switch (job.getChannel()) {
            case EMAIL -> ctx.email();
            case SMS -> ctx.phone();
            case PUSH -> job.getRecipientId().value();
        };
    }
}
