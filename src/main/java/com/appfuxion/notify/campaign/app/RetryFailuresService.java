package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.campaign.infra.CampaignRepository;
import com.appfuxion.notify.shared.domain.TenantId;
import com.appfuxion.notify.shared.web.ApiException;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RetryFailuresService {

    private static final Logger log = LoggerFactory.getLogger(RetryFailuresService.class);

    private final CampaignRepository campaigns;
    private final JobRetryPort jobs;
    private final Clock clock;

    public RetryFailuresService(CampaignRepository campaigns, JobRetryPort jobs, Clock clock) {
        this.campaigns = campaigns;
        this.jobs = jobs;
        this.clock = clock;
    }

    /** Re-queues the failed deliveries of one of the caller's campaigns and resumes it. */
    @Transactional
    public int retryFailures(TenantId tenantId, UUID campaignId) {
        Campaign campaign = campaigns.findOwnedForUpdate(campaignId, tenantId.value())
                .orElseThrow(() -> ApiException.notFound("Campaign"));
        if (!campaign.isIngested()) {
            throw new ApiException(HttpStatus.CONFLICT, "NOT_RETRIABLE", "Campaign recipients are not ingested yet");
        }
        int reset = jobs.resetFailed(tenantId, campaign.getCampaignId(), clock.instant());
        if (reset > 0) {
            campaign.reopenForRetry(reset);
            campaigns.save(campaign);
        }
        log.info("Retry of failed deliveries requested: {} jobs re-queued", reset);
        return reset;
    }
}
