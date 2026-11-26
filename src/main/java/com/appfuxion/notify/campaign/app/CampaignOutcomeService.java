package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.campaign.domain.CampaignStatus;
import com.appfuxion.notify.campaign.infra.CampaignRepository;
import com.appfuxion.notify.delivery.domain.JobStatus;
import com.appfuxion.notify.shared.domain.TenantId;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class CampaignOutcomeService implements CampaignOutcomes {

    private static final Logger log = LoggerFactory.getLogger(CampaignOutcomeService.class);

    private final CampaignRepository campaigns;
    private final CampaignEvents events;
    private final CampaignJobStats stats;
    private final TransactionTemplate tx;

    CampaignOutcomeService(CampaignRepository campaigns, CampaignEvents events, CampaignJobStats stats,
                           TransactionTemplate tx) {
        this.campaigns = campaigns;
        this.events = events;
        this.stats = stats;
        this.tx = tx;
    }

    @Override
    public void recordBatch(TenantId tenantId, UUID campaignId, Map<JobStatus, Integer> terminalOutcomes) {
        tx.executeWithoutResult(s -> {
            Campaign campaign = campaigns.findOwnedForUpdate(campaignId, tenantId.value()).orElseThrow();
            terminalOutcomes.forEach((status, n) -> {
                for (int i = 0; i < n; i++) {
                    campaign.recordOutcome(status);
                }
            });
            if (campaign.getStatus() == CampaignStatus.RUNNING && campaign.allJobsTerminal()) {
                campaign.finish();
                events.campaignCompleted(campaign);
            }
            campaigns.save(campaign);
        });
    }

    @Override
    public void sweepCompleted() {
        for (Campaign running : campaigns.findRunning()) {
            if (stats.hasOutstandingJobs(running.getTenantId(), running.getCampaignId())) {
                continue;
            }
            tx.executeWithoutResult(s -> {
                Campaign campaign = campaigns.findOwnedForUpdate(running.getId(), running.getTenantId().value())
                        .orElseThrow();
                if (campaign.getStatus() != CampaignStatus.RUNNING) {
                    return;
                }
                Map<JobStatus, Long> counts = stats.statusCounts(campaign.getTenantId(), campaign.getCampaignId());
                campaign.reconcileCounters(count(counts, JobStatus.SENT), count(counts, JobStatus.FAILED),
                        count(counts, JobStatus.SKIPPED), count(counts, JobStatus.DISCARDED));
                if (!campaign.allJobsTerminal()) {
                    log.warn("Campaign {} has no outstanding jobs but its job counts do not add up", campaign.getId());
                    return;
                }
                campaign.finish();
                events.campaignCompleted(campaign);
                campaigns.save(campaign);
            });
        }
    }

    private static int count(Map<JobStatus, Long> counts, JobStatus status) {
        return counts.getOrDefault(status, 0L).intValue();
    }
}
