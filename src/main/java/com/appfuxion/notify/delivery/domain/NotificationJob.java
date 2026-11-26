package com.appfuxion.notify.delivery.domain;

import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.RecipientId;
import com.appfuxion.notify.shared.domain.TenantId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.DoubleSupplier;

/**
 * One message to one recipient. Owns its own state machine:
 * PENDING -> PROCESSING -> SENT | FAILED, plus terminal SKIPPED and DISCARDED.
 */
@Entity
@Table(name = "notification_job")
public class NotificationJob {

    public static final String INVALID_RECIPIENT = "INVALID_RECIPIENT";

    @Id
    private UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;
    @Column(name = "campaign_id", nullable = false, updatable = false)
    private UUID campaignId;
    @Column(name = "recipient_id", nullable = false, updatable = false)
    private String recipientId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Channel channel;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private JobStatus status;
    @Column(name = "retry_count", nullable = false)
    private int retryCount;
    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;
    @Column(name = "lease_until")
    private Instant leaseUntil;
    @Column(name = "failure_reason")
    private String failureReason;
    @Column(name = "content_hash")
    private String contentHash;
    @Column(name = "sent_at")
    private Instant sentAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Version
    private long version;

    protected NotificationJob() {
    }

    public static NotificationJob create(TenantId tenantId, CampaignId campaignId, RecipientId recipientId,
                                         Channel channel, String contentHash, Instant now) {
        NotificationJob job = new NotificationJob();
        job.id = UUID.randomUUID();
        job.tenantId = tenantId.value();
        job.campaignId = campaignId.value();
        job.recipientId = recipientId.value();
        job.channel = channel;
        job.status = JobStatus.PENDING;
        job.contentHash = contentHash;
        job.nextAttemptAt = now;
        job.updatedAt = now;
        return job;
    }

    /** A job for a recipient whose data cannot be delivered; it starts FAILED and is never retried. */
    public static NotificationJob invalid(TenantId tenantId, CampaignId campaignId, RecipientId recipientId,
                                          Channel channel, String reason, Instant now) {
        NotificationJob job = create(tenantId, campaignId, recipientId, channel, null, now);
        job.status = JobStatus.FAILED;
        job.failureReason = reason;
        return job;
    }

    public void markProcessing(Instant now, Duration lease) {
        boolean pending = status == JobStatus.PENDING;
        boolean expired = status == JobStatus.PROCESSING && leaseUntil != null && leaseUntil.isBefore(now);
        if (!pending && !expired) {
            throw new IllegalStateException("Job " + id + " cannot start processing from " + status);
        }
        status = JobStatus.PROCESSING;
        leaseUntil = now.plus(lease);
        updatedAt = now;
    }

    public void markSent(Instant now) {
        requireProcessing("mark sent");
        status = JobStatus.SENT;
        sentAt = now;
        leaseUntil = null;
        failureReason = null;
        updatedAt = now;
    }

    public void skip(String reason) {
        requireProcessing("skip");
        status = JobStatus.SKIPPED;
        failureReason = reason;
        leaseUntil = null;
    }

    public void discard(String reason) {
        requireProcessing("discard");
        status = JobStatus.DISCARDED;
        failureReason = reason;
        leaseUntil = null;
    }

    /** Defers the job (for example outside quiet hours) without consuming a retry. */
    public void delay(Instant until) {
        requireProcessing("delay");
        status = JobStatus.PENDING;
        nextAttemptAt = until;
        leaseUntil = null;
    }

    /** Hands the job back because we could not attempt it (rate limit, open circuit); no retry consumed. */
    public void releaseWithoutAttempt(Instant next) {
        requireProcessing("release");
        status = JobStatus.PENDING;
        nextAttemptAt = next;
        leaseUntil = null;
    }

    public FailureOutcome recordFailure(String reason, RetryPolicy policy, Instant now, DoubleSupplier random01) {
        requireProcessing("record failure");
        retryCount++;
        failureReason = reason;
        leaseUntil = null;
        updatedAt = now;
        if (retryCount >= policy.maxAttempts()) {
            status = JobStatus.FAILED;
            return FailureOutcome.FAILED_FINAL;
        }
        status = JobStatus.PENDING;
        nextAttemptAt = now.plus(policy.backoffWithJitter(retryCount - 1, random01));
        return FailureOutcome.RETRY_SCHEDULED;
    }

    public boolean isRetriable() {
        return status == JobStatus.FAILED && !INVALID_RECIPIENT.equals(failureReason);
    }

    private void requireProcessing(String action) {
        if (status != JobStatus.PROCESSING) {
            throw new IllegalStateException("Job " + id + " cannot " + action + " from " + status);
        }
    }

    public UUID getId() { return id; }
    public TenantId getTenantId() { return TenantId.of(tenantId); }
    public CampaignId getCampaignId() { return CampaignId.of(campaignId); }
    public RecipientId getRecipientId() { return RecipientId.of(recipientId); }
    public Channel getChannel() { return channel; }
    public JobStatus getStatus() { return status; }
    public int getRetryCount() { return retryCount; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public Instant getLeaseUntil() { return leaseUntil; }
    public String getFailureReason() { return failureReason; }
    public String getContentHash() { return contentHash; }
    public Instant getSentAt() { return sentAt; }
}
