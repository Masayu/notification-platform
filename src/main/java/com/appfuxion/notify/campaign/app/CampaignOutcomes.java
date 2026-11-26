package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.delivery.domain.JobStatus;
import com.appfuxion.notify.shared.domain.TenantId;
import java.util.UUID;

/** Port the delivery context calls when a job reaches a terminal status. */
public interface CampaignOutcomes {
    /** Updates the campaign counters and completes the campaign when its last job finished. Joins the caller's transaction. */
    void record(TenantId tenantId, UUID campaignId, JobStatus terminalStatus);
}
