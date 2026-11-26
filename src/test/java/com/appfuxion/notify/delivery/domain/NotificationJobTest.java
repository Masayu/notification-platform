package com.appfuxion.notify.delivery.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.RecipientId;
import com.appfuxion.notify.shared.domain.TenantId;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class NotificationJobTest {

    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
    private final RetryPolicy policy = RetryPolicy.defaults();

    private NotificationJob newJob() {
        return NotificationJob.create(TenantId.of("acme"), CampaignId.newId(), RecipientId.of("r1"),
                Channel.EMAIL, "hash", NOW);
    }

    @Test
    void newJobIsPendingWithNoRetries() {
        NotificationJob job = newJob();
        assertThat(job.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(job.getRetryCount()).isZero();
    }

    @Test
    void processingThenSentIsTheHappyPath() {
        NotificationJob job = newJob();
        job.markProcessing(NOW, Duration.ofMinutes(5));
        job.markSent(NOW);
        assertThat(job.getStatus()).isEqualTo(JobStatus.SENT);
    }

    @Test
    void sentCannotBeMarkedSentAgain() {
        NotificationJob job = newJob();
        job.markProcessing(NOW, Duration.ofMinutes(5));
        job.markSent(NOW);
        assertThatThrownBy(() -> job.markSent(NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void processingJobWithLiveLeaseCannotBeReclaimed() {
        NotificationJob job = newJob();
        job.markProcessing(NOW, Duration.ofMinutes(5));
        assertThatThrownBy(() -> job.markProcessing(NOW.plusSeconds(60), Duration.ofMinutes(5)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void processingJobWithExpiredLeaseCanBeReclaimed() {
        NotificationJob job = newJob();
        job.markProcessing(NOW, Duration.ofMinutes(5));
        job.markProcessing(NOW.plusSeconds(301), Duration.ofMinutes(5));
        assertThat(job.getStatus()).isEqualTo(JobStatus.PROCESSING);
    }

    @Test
    void failureSchedulesRetryWithBackoffUntilMaxAttempts() {
        NotificationJob job = newJob();
        for (int attempt = 1; attempt <= 4; attempt++) {
            job.markProcessing(NOW, Duration.ofMinutes(5));
            FailureOutcome outcome = job.recordFailure("503", policy, NOW, () -> 0.5);
            assertThat(outcome).isEqualTo(FailureOutcome.RETRY_SCHEDULED);
            assertThat(job.getStatus()).isEqualTo(JobStatus.PENDING);
            assertThat(job.getRetryCount()).isEqualTo(attempt);
            assertThat(job.getNextAttemptAt()).isEqualTo(NOW.plus(policy.backoff(attempt - 1)));
        }
        job.markProcessing(NOW, Duration.ofMinutes(5));
        FailureOutcome last = job.recordFailure("503", policy, NOW, () -> 0.5);
        assertThat(last).isEqualTo(FailureOutcome.FAILED_FINAL);
        assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);
        assertThat(job.getRetryCount()).isEqualTo(5);
    }

    @Test
    void releaseWithoutAttemptDoesNotConsumeARetry() {
        NotificationJob job = newJob();
        job.markProcessing(NOW, Duration.ofMinutes(5));
        job.releaseWithoutAttempt(NOW.plusSeconds(30));
        assertThat(job.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(job.getRetryCount()).isZero();
        assertThat(job.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
    }

    @Test
    void skipAndDiscardAreTerminalWithReason() {
        NotificationJob skipped = newJob();
        skipped.markProcessing(NOW, Duration.ofMinutes(5));
        skipped.skip("Recipient unsubscribed");
        assertThat(skipped.getStatus()).isEqualTo(JobStatus.SKIPPED);
        assertThat(skipped.getFailureReason()).isEqualTo("Recipient unsubscribed");

        NotificationJob discarded = newJob();
        discarded.markProcessing(NOW, Duration.ofMinutes(5));
        discarded.discard("Duplicate within 5 minutes");
        assertThat(discarded.getStatus()).isEqualTo(JobStatus.DISCARDED);
    }

    @Test
    void invalidRecipientJobStartsFailedAndIsNotRetriable() {
        NotificationJob job = NotificationJob.invalid(TenantId.of("acme"), CampaignId.newId(),
                RecipientId.of("r2"), Channel.SMS, "INVALID_RECIPIENT", NOW);
        assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);
        assertThat(job.getFailureReason()).isEqualTo("INVALID_RECIPIENT");
        assertThat(job.isRetriable()).isFalse();
    }

    @Test
    void delayKeepsJobPendingUntilGivenInstant() {
        NotificationJob job = newJob();
        job.markProcessing(NOW, Duration.ofMinutes(5));
        job.delay(NOW.plus(Duration.ofHours(9)));
        assertThat(job.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(job.getNextAttemptAt()).isEqualTo(NOW.plus(Duration.ofHours(9)));
        assertThat(job.getRetryCount()).isZero();
    }
}
