package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.TenantId;
import java.util.Map;

/** Read-model port: the delivery context answers these questions about a campaign's jobs. */
public interface CampaignJobStats {
    Map<String, Long> errorBreakdown(TenantId tenantId, CampaignId campaignId);

    long retryQueueSize(TenantId tenantId, CampaignId campaignId);
}
