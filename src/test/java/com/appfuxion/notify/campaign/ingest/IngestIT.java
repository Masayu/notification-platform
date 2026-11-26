package com.appfuxion.notify.campaign.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.campaign.app.CampaignService;
import com.appfuxion.notify.campaign.app.CampaignService.CreateCommand;
import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import com.appfuxion.notify.shared.events.OutboxRelay;
import com.appfuxion.notify.shared.messaging.InMemoryBroker;
import com.appfuxion.notify.support.PostgresIntegrationTest;
import com.appfuxion.notify.support.TestTenants;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class IngestIT extends PostgresIntegrationTest {

    @Autowired
    CampaignService campaigns;
    @Autowired
    CsvIngestor ingestor;
    @Autowired
    OutboxRelay relay;
    @Autowired
    InMemoryBroker broker;

    static final TenantId ACME = TenantId.of("acme");

    @BeforeEach
    void seed() {
        broker.reset();
        TestTenants.seed(jdbc, "acme", "acme-key");
    }

    Campaign create(Channel channel, String csv, Instant scheduleAt) throws IOException {
        return create(channel, new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), scheduleAt);
    }

    Campaign create(Channel channel, InputStream csv, Instant scheduleAt) throws IOException {
        return campaigns.create(new CreateCommand(ACME, "c", channel, "Hello", scheduleAt, false, null), csv);
    }

    int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void duplicateRecipientIdInOneCsvYieldsOneJob() throws IOException {
        Campaign c = create(Channel.EMAIL, "recipientId,email,phone\nr1,a@b.com,\nr2,c@d.com,\nr1,a@b.com,\nr3,e@f.com,\n", null);
        ingestor.ingest(c.getId(), "acme");
        assertThat(count("select count(*) from notification_job where campaign_id = ?", c.getId())).isEqualTo(3);
        assertThat(count("select total_recipients from campaign where id = ?", c.getId())).isEqualTo(3);
    }

    @Test
    void ingestingTwiceAfterACrashChangesNothing() throws IOException {
        Campaign c = create(Channel.EMAIL, "recipientId,email,phone\nr1,a@b.com,\nr2,c@d.com,\nr3,e@f.com,\n", null);
        ingestor.ingest(c.getId(), "acme");
        ingestor.ingest(c.getId(), "acme");
        assertThat(count("select count(*) from notification_job where campaign_id = ?", c.getId())).isEqualTo(3);
        assertThat(count("select count(*) from recipient where campaign_id = ?", c.getId())).isEqualTo(3);
        assertThat(count("select total_recipients from campaign where id = ?", c.getId())).isEqualTo(3);
        assertThat(jdbc.queryForObject("select status from campaign where id = ?", String.class, c.getId())).isEqualTo("RUNNING");
    }

    @Test
    void smsRowWithoutPhoneBecomesNonRetriableInvalidRecipient() throws IOException {
        Campaign c = create(Channel.SMS, "recipientId,email,phone\nr1,a@b.com,\nr2,,+60123456789\n", null);
        ingestor.ingest(c.getId(), "acme");
        var invalid = jdbc.queryForMap("select status, failure_reason, retry_count from notification_job where recipient_id = 'r1'");
        assertThat(invalid).containsEntry("status", "FAILED").containsEntry("failure_reason", "INVALID_RECIPIENT")
                .containsEntry("retry_count", 0);
        assertThat(jdbc.queryForObject("select status from notification_job where recipient_id = 'r2'", String.class))
                .isEqualTo("PENDING");
        assertThat(count("select failed_count from campaign where id = ?", c.getId())).isEqualTo(1);
    }

    @Test
    void emailRowWithMalformedAddressIsInvalid() throws IOException {
        Campaign c = create(Channel.EMAIL, "recipientId,email,phone\nr1,not-an-email,\n", null);
        ingestor.ingest(c.getId(), "acme");
        assertThat(jdbc.queryForObject("select failure_reason from notification_job", String.class)).isEqualTo("INVALID_RECIPIENT");
    }

    @Test
    void unknownTimezoneFallsBackToNullAndJobStaysPending() throws IOException {
        Campaign c = create(Channel.EMAIL, "recipientId,email,phone,timezone\nr1,a@b.com,,Mars/Base\nr2,c@d.com,,Asia/Singapore\n", null);
        ingestor.ingest(c.getId(), "acme");
        assertThat(jdbc.queryForObject("select timezone from recipient where recipient_id = 'r1'", String.class)).isNull();
        assertThat(jdbc.queryForObject("select timezone from recipient where recipient_id = 'r2'", String.class)).isEqualTo("Asia/Singapore");
        assertThat(count("select count(*) from notification_job where status = 'PENDING'")).isEqualTo(2);
    }

    @Test
    void futureScheduleStaysScheduledAndImmediateBecomesRunning() throws IOException {
        Campaign later = create(Channel.EMAIL, "recipientId,email,phone\nr1,a@b.com,\n", Instant.now().plusSeconds(3600));
        Campaign now = create(Channel.EMAIL, "recipientId,email,phone\nr1,a@b.com,\n", null);
        ingestor.ingest(later.getId(), "acme");
        ingestor.ingest(now.getId(), "acme");
        assertThat(jdbc.queryForObject("select status from campaign where id = ?", String.class, later.getId())).isEqualTo("SCHEDULED");
        assertThat(jdbc.queryForObject("select ingested from campaign where id = ?", Boolean.class, later.getId())).isTrue();
        assertThat(jdbc.queryForObject("select status from campaign where id = ?", String.class, now.getId())).isEqualTo("RUNNING");
    }

    @Test
    void campaignWhereEveryRecipientIsInvalidFailsImmediately() throws IOException {
        Campaign c = create(Channel.SMS, "recipientId,email,phone\nr1,a@b.com,\nr2,c@d.com,\n", null);
        ingestor.ingest(c.getId(), "acme");
        assertThat(jdbc.queryForObject("select status from campaign where id = ?", String.class, c.getId())).isEqualTo("FAILED");
    }

    @Test
    void ingestRunsWhenTheCampaignCreatedEventIsRelayed() throws IOException {
        Campaign c = create(Channel.EMAIL, "recipientId,email,phone\nr1,a@b.com,\n", null);
        assertThat(relay.pollOnce(10)).isEqualTo(1);
        broker.deliverAll();
        assertThat(count("select count(*) from notification_job where campaign_id = ?", c.getId())).isEqualTo(1);
        assertThat(count("select count(*) from outbox_event where type = 'CampaignIngested'")).isEqualTo(1);
    }

    @Test
    void ingestOfUnknownCampaignIsIgnoredNotRetriedForever() {
        ingestor.ingest(UUID.randomUUID(), "acme");
        assertThat(count("select count(*) from notification_job")).isZero();
    }

    @Test
    void hundredFiftyThousandRowsIngestInConstantMemory() throws IOException {
        int rows = 150_000;
        Campaign c = create(Channel.EMAIL, new GeneratedCsv(rows), null);
        ingestor.ingest(c.getId(), "acme");
        assertThat(count("select count(*) from notification_job where campaign_id = ?", c.getId())).isEqualTo(rows);
        assertThat(count("select total_recipients from campaign where id = ?", c.getId())).isEqualTo(rows);
    }

    static final class GeneratedCsv extends InputStream {
        private final int rows;
        private int row = -1;
        private byte[] current = "recipientId,email,phone\n".getBytes(StandardCharsets.UTF_8);
        private int pos;

        GeneratedCsv(int rows) {
            this.rows = rows;
        }

        @Override
        public int read() {
            while (pos >= current.length) {
                row++;
                if (row >= rows) {
                    return -1;
                }
                current = ("r" + row + ",user" + row + "@example.com,+60123456789\n").getBytes(StandardCharsets.UTF_8);
                pos = 0;
            }
            return current[pos++];
        }
    }
}
