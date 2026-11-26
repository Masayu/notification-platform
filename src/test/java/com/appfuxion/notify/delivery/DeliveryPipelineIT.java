package com.appfuxion.notify.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.delivery.provider.ProviderCircuitBreakers;
import com.appfuxion.notify.provider.ProviderBehavior;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.messaging.Message;
import com.appfuxion.notify.shared.messaging.Topology;
import com.appfuxion.notify.support.MutableClock;
import com.appfuxion.notify.support.TestClockConfig;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
@Import(TestClockConfig.class)
@TestPropertySource(properties = {"notify.delivery.batch-size=10", "notify.delivery.high-water-batches=5"})
class DeliveryPipelineIT extends PipelineSupport {

    @Autowired
    MutableClock clock;
    @Autowired
    ProviderBehavior provider;
    @Autowired
    ProviderCircuitBreakers breakers;
    @Autowired
    MockMvc mvc;

    @BeforeEach
    void resetWorld() {
        clock.reset();
        provider.configure(0, 0, 0, 1_000_000, new Random(11));
        for (Channel c : Channel.values()) {
            breakers.forChannel(c).reset();
        }
    }

    @AfterEach
    void cleanUp() {
        clock.reset();
    }

    @Test
    void fiftyRecipientsAreAllSentAndTheCampaignCompletes() throws IOException {
        Campaign c = create(Channel.EMAIL, csvOf(50, "example.com"));
        pump();
        assertThat(count("select count(*) from notification_job where status = 'SENT'")).isEqualTo(50);
        assertThat(str("select status from campaign where id = ?", c.getId())).isEqualTo("COMPLETED");
        assertThat(count("select sent_count from campaign where id = ?", c.getId())).isEqualTo(50);
        assertThat(count("select count(*) from delivery_attempt where outcome = 'SENT'")).isEqualTo(50);
        assertThat(count("select count(*) from outbox_event where type = 'NotificationSent'")).isEqualTo(50);
        assertThat(count("select count(*) from outbox_event where type = 'CampaignCompleted'")).isEqualTo(1);
        assertThat(count("select count(*) from provider_log")).isEqualTo(50);
    }

    @Test
    void failuresRetryWithBackoffThenFailFinallyAndRetryFailuresRecovers() throws Exception {
        provider.configure(1.0, 0, 0, 1_000_000, new Random(11));
        String csv = "recipientId,email,phone\n" + csvOf(10, "example.com").substring("recipientId,email,phone\n".length())
                + "bad,not-an-email,\n";
        Campaign c = create(Channel.EMAIL, csv);
        pump();
        assertThat(count("select count(*) from notification_job where retry_count = 1 and status = 'PENDING'")).isEqualTo(10);
        Instant firstRetryAt = jdbc.queryForObject("select min(next_attempt_at) from notification_job where status = 'PENDING'",
                java.sql.Timestamp.class).toInstant();
        assertThat(firstRetryAt).isAfter(clock.instant());

        for (int round = 0; round < 5; round++) {
            clock.advance(Duration.ofMinutes(10));
            breakers.forChannel(Channel.EMAIL).reset(); // this test is about backoff, not the breaker
            pump();
        }
        assertThat(count("select count(*) from notification_job where status = 'FAILED' and retry_count = 5")).isEqualTo(10);
        assertThat(count("select count(*) from delivery_attempt where outcome = 'FAILED'")).isEqualTo(50);
        assertThat(str("select status from campaign where id = ?", c.getId())).isEqualTo("FAILED");
        assertThat(count("select failed_count from campaign where id = ?", c.getId())).isEqualTo(11);

        provider.configure(0, 0, 0, 1_000_000, new Random(11));
        mvc.perform(post("/campaigns/" + c.getId() + "/retry-failures").header("X-Api-Key", "acme-key"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.retried").value(10));
        pump();
        assertThat(count("select count(*) from notification_job where status = 'SENT'")).isEqualTo(10);
        assertThat(str("select failure_reason from notification_job where recipient_id = 'bad'")).isEqualTo("INVALID_RECIPIENT");
        assertThat(count("select retry_count from notification_job where recipient_id = 'bad'")).isZero();
        assertThat(str("select status from campaign where id = ?", c.getId())).isEqualTo("COMPLETED");
        assertThat(count("select failed_count from campaign where id = ?", c.getId())).isEqualTo(1);
    }

    @Test
    void retryFailuresOfAnotherTenantsCampaignIs404AndChangesNothing() throws Exception {
        provider.configure(1.0, 0, 0, 1_000_000, new Random(11));
        Campaign c = create(Channel.EMAIL, csvOf(2, "example.com"));
        pump();
        for (int round = 0; round < 5; round++) {
            clock.advance(Duration.ofMinutes(10));
            pump();
        }
        mvc.perform(post("/campaigns/" + c.getId() + "/retry-failures").header("X-Api-Key", "globex-key"))
                .andExpect(status().isNotFound());
        assertThat(count("select count(*) from notification_job where status = 'FAILED'")).isEqualTo(2);
    }

    @Test
    void suppressedRecipientIsSkippedNotFailedAndCampaignStillCompletes() throws IOException {
        jdbc.update("insert into suppression(tenant_id, recipient_id, channel) values ('acme', 'r1', 'EMAIL')");
        jdbc.update("insert into suppression(tenant_id, recipient_id, channel) values (null, 'r2', 'EMAIL')");
        jdbc.update("insert into suppression(tenant_id, recipient_id, channel) values ('globex', 'r3', 'EMAIL')");
        Campaign c = create(Channel.EMAIL, csvOf(4, "example.com"));
        pump();
        assertThat(count("select count(*) from notification_job where status = 'SKIPPED'")).isEqualTo(2);
        assertThat(str("select failure_reason from notification_job where recipient_id = 'r1'")).isEqualTo("Recipient unsubscribed");
        assertThat(str("select status from notification_job where recipient_id = 'r3'")).isEqualTo("SENT");
        assertThat(count("select skipped_count from campaign where id = ?", c.getId())).isEqualTo(2);
        assertThat(count("select failed_count from campaign where id = ?", c.getId())).isZero();
        assertThat(str("select status from campaign where id = ?", c.getId())).isEqualTo("COMPLETED");
    }

    @Test
    void smsInQuietHoursIsDelayedUntilEightLocalUnlessTransactional() throws IOException {
        clock.freezeAt(Instant.parse("2026-11-26T15:00:00Z")); // 23:00 in Kuala Lumpur
        create(Channel.SMS, csvOf(1, "example.com"));
        pump();
        assertThat(str("select status from notification_job")).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select next_attempt_at from notification_job", java.sql.Timestamp.class).toInstant())
                .isEqualTo(Instant.parse("2026-11-27T00:00:00Z"));
        assertThat(count("select count(*) from delivery_attempt")).isZero();
        assertThat(count("select retry_count from notification_job")).isZero();

        jdbc.update("truncate table notification_job, recipient, delivery_attempt, outbox_event, campaign cascade");
        create(Channel.SMS, csvOf(1, "example.com"), "Your OTP is 123456", true);
        pump();
        assertThat(str("select status from notification_job")).isEqualTo("SENT");
    }

    @Test
    void delayedSmsIsSentOnceMorningArrives() throws IOException {
        clock.freezeAt(Instant.parse("2026-11-26T15:00:00Z"));
        create(Channel.SMS, csvOf(1, "example.com"));
        pump();
        clock.freezeAt(Instant.parse("2026-11-27T00:00:01Z"));
        pump();
        assertThat(str("select status from notification_job")).isEqualTo("SENT");
    }

    @Test
    void identicalMessageToSameRecipientWithinFiveMinutesIsDiscarded() throws IOException {
        Campaign first = create(Channel.EMAIL, csvOf(2, "example.com"), "Same text", false);
        pump();
        Campaign second = create(Channel.EMAIL, csvOf(2, "example.com"), "Same text", false);
        pump();
        assertThat(count("select count(*) from notification_job where campaign_id = ? and status = 'DISCARDED'", second.getId())).isEqualTo(2);
        assertThat(count("select discarded_count from campaign where id = ?", second.getId())).isEqualTo(2);
        assertThat(str("select status from campaign where id = ?", second.getId())).isEqualTo("COMPLETED");
        assertThat(count("select count(*) from provider_log")).isEqualTo(2);

        clock.advance(Duration.ofMinutes(6));
        Campaign third = create(Channel.EMAIL, csvOf(2, "example.com"), "Same text", false);
        pump();
        assertThat(count("select count(*) from notification_job where campaign_id = ? and status = 'SENT'", third.getId())).isEqualTo(2);
        assertThat(first.getId()).isNotEqualTo(second.getId());
    }

    @Test
    void redeliveredBatchMessageDoesNotSendTwice() throws IOException {
        Campaign c = create(Channel.EMAIL, csvOf(5, "example.com"));
        pump();
        broker.redeliverLast(Topology.Q_DELIVERY_EMAIL);
        broker.deliverAll();
        assertThat(count("select count(*) from delivery_attempt")).isEqualTo(5);
        assertThat(count("select count(*) from provider_log")).isEqualTo(5);
        assertThat(count("select sent_count from campaign where id = ?", c.getId())).isEqualTo(5);
    }

    @Test
    void workerThatDiedAfterTheProviderAcceptedIsRecoveredWithoutASecondSend() throws IOException {
        Campaign c = create(Channel.EMAIL, csvOf(1, "example.com"));
        relay.pollOnce(100);
        broker.deliverAll();
        String jobId = str("select id::text from notification_job");
        // State a crashed worker leaves behind: job PROCESSING with an expired lease, provider already logged it.
        jdbc.update("update notification_job set status = 'PROCESSING', lease_until = now() - interval '1 hour' where id = ?::uuid", jobId);
        jdbc.update("insert into provider_log(idempotency_key, channel, masked_to, provider_message_id) values (?, 'EMAIL', 'u***@e***.com', 'pm-original')", jobId);
        pump();
        assertThat(str("select status from notification_job")).isEqualTo("SENT");
        assertThat(count("select count(*) from provider_log")).isEqualTo(1);
        assertThat(count("select count(*) from delivery_attempt")).isEqualTo(1);
        assertThat(count("select sent_count from campaign where id = ?", c.getId())).isEqualTo(1);
    }

    @Test
    void jobWithALiveLeaseOwnedByAnotherWorkerIsLeftAlone() throws IOException {
        create(Channel.EMAIL, csvOf(1, "example.com"));
        relay.pollOnce(100);
        broker.deliverAll();
        jdbc.update("update notification_job set status = 'PROCESSING', lease_until = now() + interval '1 hour'");
        pump();
        assertThat(str("select status from notification_job")).isEqualTo("PROCESSING");
        assertThat(count("select count(*) from delivery_attempt")).isZero();
    }

    @Test
    void dispatcherLeavesJobsAloneWhileTheBreakerIsOpen() throws IOException {
        breakers.forChannel(Channel.EMAIL).transitionToForcedOpenState();
        create(Channel.EMAIL, csvOf(5, "example.com"));
        pump();
        assertThat(dispatcher.dispatchOnce(Channel.EMAIL)).isZero();
        assertThat(count("select count(*) from notification_job where lease_until is null and version = 0")).isEqualTo(5);
    }

    @Test
    void openCircuitBreakerReleasesJobsWithoutConsumingARetry() throws IOException {
        breakers.forChannel(Channel.EMAIL).transitionToForcedOpenState();
        Campaign c = create(Channel.EMAIL, csvOf(5, "example.com"));
        pump();
        assertThat(count("select count(*) from notification_job where status = 'PENDING' and retry_count = 0")).isEqualTo(5);
        assertThat(count("select count(*) from delivery_attempt")).isZero();
        assertThat(count("select sent_count + failed_count from campaign where id = ?", c.getId())).isZero();

        breakers.forChannel(Channel.EMAIL).reset();
        clock.advance(Duration.ofMinutes(5));
        pump();
        assertThat(count("select count(*) from notification_job where status = 'SENT'")).isEqualTo(5);
    }

    @Test
    void fullQueueRejectsPublishButNoJobIsLost() throws IOException {
        create(Channel.EMAIL, csvOf(50, "example.com"));
        relay.pollOnce(100);
        broker.deliverAll();
        starter.startDue();
        broker.setMaxLength(Topology.Q_DELIVERY_EMAIL, 1);
        int dispatched = dispatcher.dispatchOnce(Channel.EMAIL);
        assertThat(dispatched).isEqualTo(10);
        assertThat(broker.depth(Topology.Q_DELIVERY_EMAIL)).isEqualTo(1);
        assertThat(count("select count(*) from notification_job where lease_until is not null")).isEqualTo(10);

        broker.setMaxLength(Topology.Q_DELIVERY_EMAIL, 1000);
        pump();
        assertThat(count("select count(*) from notification_job where status = 'SENT'")).isEqualTo(50);
    }

    @Test
    void dispatcherStopsWhenTheQueueIsAboveTheHighWaterMark() throws IOException {
        create(Channel.EMAIL, csvOf(50, "example.com"));
        relay.pollOnce(100);
        broker.deliverAll();
        starter.startDue();
        for (int i = 0; i < 5; i++) {
            broker.publish("delivery.email", new Message("x" + i, "DeliveryBatch", "{\"jobIds\":[]}", Map.of()));
        }
        assertThat(dispatcher.dispatchOnce(Channel.EMAIL)).isZero();
        assertThat(count("select count(*) from notification_job where lease_until is not null")).isZero();
    }

    @Test
    void scheduledCampaignWaitsForItsStartTime() throws IOException {
        Instant start = clock.instant().plus(Duration.ofHours(2));
        Campaign c = campaigns.create(new com.appfuxion.notify.campaign.app.CampaignService.CreateCommand(ACME, "later",
                Channel.EMAIL, "Hello", start, false, null),
                new java.io.ByteArrayInputStream(csvOf(2, "example.com").getBytes()));
        pump();
        assertThat(str("select status from campaign where id = ?", c.getId())).isEqualTo("SCHEDULED");
        assertThat(count("select count(*) from notification_job where status = 'SENT'")).isZero();
        clock.advance(Duration.ofHours(3));
        pump();
        assertThat(str("select status from campaign where id = ?", c.getId())).isEqualTo("COMPLETED");
    }

    @Test
    void logLinesCarryAllIdentifiersAndNeverTheFullPhoneNumber() throws IOException {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            create(Channel.SMS, csvOf(1, "example.com"), "Hi", true);
            pump();
        } finally {
            root.detachAppender(appender);
        }
        assertThat(appender.list).anySatisfy(e -> {
            assertThat(e.getFormattedMessage()).contains("Notification processed");
            assertThat(e.getMDCPropertyMap()).containsKeys("tenantId", "campaignId", "notificationId", "retryCount", "status")
                    .containsEntry("status", "SENT").containsEntry("tenantId", "acme")
                    .containsEntry("recipient", "+60*******01");
        });
        assertThat(appender.list).noneSatisfy(e -> {
            assertThat(e.getFormattedMessage()).contains("+60123450001");
            assertThat(e.getMDCPropertyMap().toString()).contains("+60123450001");
        });
    }
}
