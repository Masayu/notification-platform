package com.appfuxion.notify.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.campaign.app.CampaignOutcomes;
import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.shared.domain.Channel;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Workers update campaign counters once per batch, after the jobs committed. If a worker dies in between,
 * the sweeper must still finish the campaign with exact counters.
 */
class CampaignCompletionSweeperIT extends PipelineSupport {

    @Autowired
    CampaignOutcomes outcomes;

    private Campaign runningCampaignWithAllJobsSentButCountersMissing(int rows) throws IOException {
        Campaign c = create(Channel.EMAIL, csvOf(rows, "example.com"));
        relay.pollOnce(1000);
        broker.deliverAll();
        starter.startDue();
        jdbc.update("update notification_job set status = 'SENT', retry_count = 0, lease_until = null");
        assertThat(str("select status from campaign where id = ?", c.getId())).isEqualTo("RUNNING");
        assertThat(count("select sent_count from campaign where id = ?", c.getId())).isZero();
        return c;
    }

    @Test
    void sweeperCompletesACampaignWhoseCounterUpdateWasLostAndRepairsTheCounters() throws IOException {
        Campaign c = runningCampaignWithAllJobsSentButCountersMissing(7);
        outcomes.sweepCompleted();
        assertThat(str("select status from campaign where id = ?", c.getId())).isEqualTo("COMPLETED");
        assertThat(count("select sent_count from campaign where id = ?", c.getId())).isEqualTo(7);
        assertThat(count("select count(*) from outbox_event where type = 'CampaignCompleted'")).isEqualTo(1);
    }

    @Test
    void sweeperLeavesACampaignWithOutstandingJobsAlone() throws IOException {
        Campaign c = runningCampaignWithAllJobsSentButCountersMissing(3);
        jdbc.update("update notification_job set status = 'PENDING' where id = (select id from notification_job limit 1)");
        outcomes.sweepCompleted();
        assertThat(str("select status from campaign where id = ?", c.getId())).isEqualTo("RUNNING");
    }

    @Test
    void sweepingTwiceEmitsTheCompletionEventOnce() throws IOException {
        runningCampaignWithAllJobsSentButCountersMissing(3);
        outcomes.sweepCompleted();
        outcomes.sweepCompleted();
        assertThat(count("select count(*) from outbox_event where type = 'CampaignCompleted'")).isEqualTo(1);
    }
}
