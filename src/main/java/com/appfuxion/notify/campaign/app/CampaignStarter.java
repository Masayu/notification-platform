package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.campaign.infra.CampaignRepository;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Moves ingested campaigns from SCHEDULED to RUNNING once their schedule time has arrived. */
@Component
public class CampaignStarter {

    private static final Logger log = LoggerFactory.getLogger(CampaignStarter.class);

    private final CampaignRepository campaigns;
    private final TransactionTemplate tx;
    private final Clock clock;

    public CampaignStarter(CampaignRepository campaigns, TransactionTemplate tx, Clock clock) {
        this.campaigns = campaigns;
        this.tx = tx;
        this.clock = clock;
    }

    public int startDue() {
        Instant now = clock.instant();
        Integer started = tx.execute(status -> {
            int n = 0;
            for (Campaign c : campaigns.findDueToStart(now)) {
                c.start(now);
                campaigns.save(c);
                log.info("Campaign {} started", c.getId());
                n++;
            }
            return n;
        });
        return started == null ? 0 : started;
    }
}
