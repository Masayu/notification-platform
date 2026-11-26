package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.campaign.domain.Campaign;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

/** Placeholder until the outbox adapter is wired in. */
@Component
@ConditionalOnMissingBean(value = CampaignEvents.class, ignored = NoopCampaignEvents.class)
class NoopCampaignEvents implements CampaignEvents {
    @Override
    public void campaignCreated(Campaign campaign, int recipientCount) {
        // intentionally empty
    }
}
