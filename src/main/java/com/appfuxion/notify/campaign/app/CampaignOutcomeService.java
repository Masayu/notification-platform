package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.campaign.domain.CampaignStatus;
import com.appfuxion.notify.campaign.infra.CampaignRepository;
import com.appfuxion.notify.delivery.domain.JobStatus;
import com.appfuxion.notify.shared.domain.TenantId;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class CampaignOutcomeService implements CampaignOutcomes {

    private final CampaignRepository campaigns;
    private final CampaignEvents events;

    CampaignOutcomeService(CampaignRepository campaigns, CampaignEvents events) {
        this.campaigns = campaigns;
        this.events = events;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(TenantId tenantId, UUID campaignId, JobStatus terminalStatus) {
        Campaign campaign = campaigns.findOwnedForUpdate(campaignId, tenantId.value()).orElseThrow();
        campaign.recordOutcome(terminalStatus);
        if (campaign.getStatus() == CampaignStatus.RUNNING && campaign.allJobsTerminal()) {
            campaign.finish();
            events.campaignCompleted(campaign);
        }
        campaigns.save(campaign);
    }
}
