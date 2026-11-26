package com.appfuxion.notify.campaign.app;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "notify.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class CampaignCompletionSweeper {

    private final CampaignOutcomes outcomes;

    CampaignCompletionSweeper(CampaignOutcomes outcomes) {
        this.outcomes = outcomes;
    }

    @Scheduled(fixedDelayString = "${notify.campaign.sweep-ms:5000}")
    void run() {
        outcomes.sweepCompleted();
    }
}
