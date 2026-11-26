package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.TenantId;
import com.appfuxion.notify.delivery.domain.JobStatus;
import java.util.Map;

/** Read-model port: the delivery context answers these questions about a campaign's jobs. */
public interface CampaignJobStats {
    Map<String, Long> errorBreakdown(TenantId tenantId, CampaignId campaignId);

    long retryQueueSize(TenantId tenantId, CampaignId campaignId);

    /** True while any job is still PENDING or PROCESSING. Cheap: answered from a partial index. */
    boolean hasOutstandingJobs(TenantId tenantId, CampaignId campaignId);

    /** Exact number of jobs per status, used to repair campaign counters. */
    Map<JobStatus, Long> statusCounts(TenantId tenantId, CampaignId campaignId);
}
