package com.appfuxion.notify.campaign.domain;

import com.appfuxion.notify.delivery.domain.JobStatus;
import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/** Aggregate root of the Campaign Management context. Enforces its own lifecycle. */
@Entity
@Table(name = "campaign")
public class Campaign {

    @Id
    private UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;
    @Column(nullable = false)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Channel channel;
    @Column(nullable = false)
    private String template;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CampaignStatus status;
    @Column(name = "scheduled_at", nullable = false)
    private Instant scheduledAt;
    @Column(nullable = false)
    private boolean transactional;
    @Column(nullable = false)
    private boolean ingested;
    @Column(name = "total_recipients", nullable = false)
    private int totalRecipients;
    @Column(name = "sent_count", nullable = false)
    private int sentCount;
    @Column(name = "failed_count", nullable = false)
    private int failedCount;
    @Column(name = "skipped_count", nullable = false)
    private int skippedCount;
    @Column(name = "discarded_count", nullable = false)
    private int discardedCount;
    @Column(name = "failure_reason")
    private String failureReason;
    @Column(name = "idempotency_key")
    private String idempotencyKey;
    @Column(name = "upload_path")
    private String uploadPath;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Version
    private long version;

    protected Campaign() {
    }

    public static Campaign create(TenantId tenantId, String name, Channel channel, String template,
                                  Instant scheduledAt, boolean transactional, String idempotencyKey, Instant now) {
        Campaign c = new Campaign();
        c.id = UUID.randomUUID();
        c.tenantId = tenantId.value();
        c.name = name;
        c.channel = channel;
        c.template = template;
        c.status = CampaignStatus.SCHEDULED;
        c.scheduledAt = scheduledAt == null ? now : scheduledAt;
        c.transactional = transactional;
        c.idempotencyKey = idempotencyKey;
        c.createdAt = now;
        c.updatedAt = now;
        return c;
    }

    /** Used once, before the first save, when the id had to be chosen ahead of the row (upload file naming). */
    public void assignId(UUID newId) {
        this.id = newId;
    }

    public void attachUpload(String path) {
        this.uploadPath = path;
    }

    public void markIngested(int total) {
        this.ingested = true;
        this.totalRecipients = total;
    }

    /** Recomputes the outcome counters from the job table (the source of truth), e.g. after a re-ingest. */
    public void reconcileCounters(int sent, int failed, int skipped, int discarded) {
        this.sentCount = sent;
        this.failedCount = failed;
        this.skippedCount = skipped;
        this.discardedCount = discarded;
    }

    /** SCHEDULED to RUNNING once recipients are ingested and the schedule time has arrived. */
    public void start(Instant now) {
        if (status == CampaignStatus.SCHEDULED && ingested && !scheduledAt.isAfter(now)) {
            status = CampaignStatus.RUNNING;
            updatedAt = now;
        }
    }

    public void recordOutcome(JobStatus outcome) {
        switch (outcome) {
            case SENT -> sentCount++;
            case FAILED -> failedCount++;
            case SKIPPED -> skippedCount++;
            case DISCARDED -> discardedCount++;
            default -> throw new IllegalArgumentException("Not a terminal status: " + outcome);
        }
    }

    public boolean allJobsTerminal() {
        return ingested && (sentCount + failedCount + skippedCount + discardedCount) >= totalRecipients;
    }

    public void complete() {
        if (!allJobsTerminal()) {
            throw new IllegalStateException("Campaign " + id + " still has outstanding jobs");
        }
        status = CampaignStatus.COMPLETED;
    }

    /** Completes the campaign, or fails it when every single job failed. */
    public void finish() {
        if (!allJobsTerminal()) {
            throw new IllegalStateException("Campaign " + id + " still has outstanding jobs");
        }
        if (totalRecipients > 0 && failedCount == totalRecipients) {
            fail("All deliveries failed");
        } else {
            status = CampaignStatus.COMPLETED;
        }
    }

    public void fail(String reason) {
        status = CampaignStatus.FAILED;
        failureReason = reason;
    }

    /** Puts retried jobs back in the outstanding pool and resumes the campaign. */
    public void reopenForRetry(int retriedCount) {
        failedCount = Math.max(0, failedCount - retriedCount);
        status = CampaignStatus.RUNNING;
        failureReason = null;
    }

    public UUID getId() { return id; }
    public CampaignId getCampaignId() { return CampaignId.of(id); }
    public TenantId getTenantId() { return TenantId.of(tenantId); }
    public String getName() { return name; }
    public Channel getChannel() { return channel; }
    public String getTemplate() { return template; }
    public CampaignStatus getStatus() { return status; }
    public Instant getScheduledAt() { return scheduledAt; }
    public boolean isTransactional() { return transactional; }
    public boolean isIngested() { return ingested; }
    public int getTotalRecipients() { return totalRecipients; }
    public int getSentCount() { return sentCount; }
    public int getFailedCount() { return failedCount; }
    public int getSkippedCount() { return skippedCount; }
    public int getDiscardedCount() { return discardedCount; }
    public String getFailureReason() { return failureReason; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getUploadPath() { return uploadPath; }
    public Instant getCreatedAt() { return createdAt; }
}
