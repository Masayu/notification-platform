package com.appfuxion.notify.campaign.app;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "notify.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class CampaignStarterScheduler {

    private final CampaignStarter starter;

    CampaignStarterScheduler(CampaignStarter starter) {
        this.starter = starter;
    }

    @Scheduled(fixedDelayString = "${notify.campaign.start-poll-ms:1000}")
    void run() {
        starter.startDue();
    }
}
