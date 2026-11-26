package com.appfuxion.notify.campaign.infra;

import com.appfuxion.notify.campaign.app.CampaignEvents;
import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.shared.events.DomainEvent;
import com.appfuxion.notify.shared.events.EventTypes;
import com.appfuxion.notify.shared.events.OutboxService;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class OutboxCampaignEvents implements CampaignEvents {

    private final OutboxService outbox;

    OutboxCampaignEvents(OutboxService outbox) {
        this.outbox = outbox;
    }

    @Override
    public void campaignCreated(Campaign campaign, int recipientCount) {
        outbox.append(new DomainEvent(campaign.getTenantId().value(), campaign.getId().toString(),
                EventTypes.CAMPAIGN_CREATED,
                Map.of("campaignId", campaign.getId().toString(), "tenantId", campaign.getTenantId().value(),
                        "channel", campaign.getChannel().name(), "recipientCount", recipientCount)));
    }

    @Override
    public void campaignIngested(Campaign campaign, int total, int invalid) {
        outbox.append(new DomainEvent(campaign.getTenantId().value(), campaign.getId().toString(),
                EventTypes.CAMPAIGN_INGESTED,
                Map.of("campaignId", campaign.getId().toString(), "tenantId", campaign.getTenantId().value(),
                        "total", total, "invalid", invalid)));
    }

    @Override
    public void campaignCompleted(Campaign campaign) {
        outbox.append(new DomainEvent(campaign.getTenantId().value(), campaign.getId().toString(),
                EventTypes.CAMPAIGN_COMPLETED,
                Map.of("campaignId", campaign.getId().toString(), "tenantId", campaign.getTenantId().value(),
                        "status", campaign.getStatus().name(), "sent", campaign.getSentCount(),
                        "failed", campaign.getFailedCount(), "skipped", campaign.getSkippedCount(),
                        "discarded", campaign.getDiscardedCount())));
    }
}
