package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.campaign.domain.Campaign;

/** Port for publishing campaign lifecycle events (backed by the transactional outbox). */
public interface CampaignEvents {
    void campaignCreated(Campaign campaign, int recipientCount);

    void campaignIngested(Campaign campaign, int total, int invalid);

    void campaignCompleted(Campaign campaign);
}
