package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.TenantId;
import java.time.Instant;

/** Implemented by the delivery context: puts retriable FAILED jobs back to PENDING. */
public interface JobRetryPort {
    /** @return how many jobs were reset (invalid-recipient jobs are never reset) */
    int resetFailed(TenantId tenantId, CampaignId campaignId, Instant now);
}
