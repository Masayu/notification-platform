package com.appfuxion.notify.campaign.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.appfuxion.notify.delivery.domain.JobStatus;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class CampaignTest {

    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");

    private Campaign newCampaign(Instant scheduledAt) {
        return Campaign.create(TenantId.of("acme"), "Promo", Channel.EMAIL, "Hello", scheduledAt, false, null, NOW);
    }

    @Test
    void startBeforeIngestIsNoOp() {
        Campaign c = newCampaign(NOW);
        c.start(NOW);
        assertThat(c.getStatus()).isEqualTo(CampaignStatus.SCHEDULED);
    }

    @Test
    void startAfterIngestAndDueMovesToRunning() {
        Campaign c = newCampaign(NOW);
        c.markIngested(3);
        c.start(NOW);
        assertThat(c.getStatus()).isEqualTo(CampaignStatus.RUNNING);
        assertThat(c.getTotalRecipients()).isEqualTo(3);
    }

    @Test
    void futureScheduleStaysScheduled() {
        Campaign c = newCampaign(NOW.plusSeconds(3600));
        c.markIngested(3);
        c.start(NOW);
        assertThat(c.getStatus()).isEqualTo(CampaignStatus.SCHEDULED);
    }

    @Test
    void completesOnlyWhenAllJobsAreTerminal() {
        Campaign c = newCampaign(NOW);
        c.markIngested(2);
        c.start(NOW);
        c.recordOutcome(JobStatus.SENT);
        assertThat(c.allJobsTerminal()).isFalse();
        assertThatThrownBy(c::complete).isInstanceOf(IllegalStateException.class);
        c.recordOutcome(JobStatus.SKIPPED);
        assertThat(c.allJobsTerminal()).isTrue();
        c.complete();
        assertThat(c.getStatus()).isEqualTo(CampaignStatus.COMPLETED);
        assertThat(c.getSentCount()).isEqualTo(1);
        assertThat(c.getSkippedCount()).isEqualTo(1);
    }

    @Test
    void failRecordsReasonAndIsTerminal() {
        Campaign c = newCampaign(NOW);
        c.fail("Ingest failed");
        assertThat(c.getStatus()).isEqualTo(CampaignStatus.FAILED);
        assertThat(c.getFailureReason()).isEqualTo("Ingest failed");
    }

    @Test
    void allJobsFailedMakesCampaignFailedOnCompletion() {
        Campaign c = newCampaign(NOW);
        c.markIngested(2);
        c.start(NOW);
        c.recordOutcome(JobStatus.FAILED);
        c.recordOutcome(JobStatus.FAILED);
        c.finish();
        assertThat(c.getStatus()).isEqualTo(CampaignStatus.FAILED);
    }

    @Test
    void reopenForRetryMovesFailedJobsBackToOutstanding() {
        Campaign c = newCampaign(NOW);
        c.markIngested(2);
        c.start(NOW);
        c.recordOutcome(JobStatus.FAILED);
        c.recordOutcome(JobStatus.SENT);
        c.finish();
        assertThat(c.getStatus()).isEqualTo(CampaignStatus.COMPLETED);
        c.reopenForRetry(1);
        assertThat(c.getStatus()).isEqualTo(CampaignStatus.RUNNING);
        assertThat(c.getFailedCount()).isZero();
        assertThat(c.allJobsTerminal()).isFalse();
    }

    @Test
    void emptyScheduledAtDefaultsToNow() {
        Campaign c = Campaign.create(TenantId.of("acme"), "Promo", Channel.SMS, "Hi", null, true, "k1", NOW);
        assertThat(c.getScheduledAt()).isEqualTo(NOW);
        assertThat(c.isTransactional()).isTrue();
        assertThat(c.getIdempotencyKey()).isEqualTo("k1");
    }
}
