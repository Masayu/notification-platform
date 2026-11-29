package com.appfuxion.notify.shared.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.appfuxion.notify.campaign.app.CampaignService;
import com.appfuxion.notify.campaign.app.CampaignService.CreateCommand;
import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import com.appfuxion.notify.support.PostgresIntegrationTest;
import com.appfuxion.notify.support.TestTenants;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.RabbitMQContainer;

/**
 * Runs against a real RabbitMQ (Testcontainers). Tagged "docker": excluded from the default build,
 * run with {@code ./mvnw verify -Pdocker} on a machine with Docker.
 * The context is closed after the class: it runs the schedulers and RabbitMQ listeners, and if it stayed cached
 * they would keep ingesting and sending the campaigns of later test classes that share the database.
 */
@Tag("docker")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {"notify.broker=rabbit", "notify.scheduling.enabled=true",
        "notify.delivery.dispatch-interval-ms=100", "notify.outbox.poll-ms=100", "notify.campaign.start-poll-ms=200"})
class RabbitIT extends PostgresIntegrationTest {

    private static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3.13-management");

    @DynamicPropertySource
    static void rabbit(DynamicPropertyRegistry registry) {
        synchronized (RabbitIT.class) {
            if (!RABBIT.isRunning()) {
                RABBIT.start();
            }
        }
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        registry.add("spring.rabbitmq.username", () -> "guest");
        registry.add("spring.rabbitmq.password", () -> "guest");
    }

    @Autowired
    MessageBroker broker;
    @Autowired
    AmqpAdmin admin;
    @Autowired
    CampaignService campaigns;

    @BeforeEach
    void seed() {
        TestTenants.seed(jdbc, "acme", "acme-key");
    }

    private void declareTestQueue(String name, int maxLength) {
        Queue queue = QueueBuilder.durable(name).maxLength(maxLength).overflow(QueueBuilder.Overflow.rejectPublish).build();
        admin.declareQueue(queue);
        admin.declareBinding(BindingBuilder.bind(queue).to(new TopicExchange(Topology.EXCHANGE, true, false)).with(name));
    }

    private static Message message(String id) {
        return new Message(id, "Test", "{\"hello\":\"world\"}", Map.of());
    }

    @Test
    void publishingPastTheQueueLimitIsRejectedByTheBroker() {
        String queue = "it.bounded." + UUID.randomUUID();
        declareTestQueue(queue, 2);
        broker.publish(queue, message("m1"));
        broker.publish(queue, message("m2"));
        assertThatThrownBy(() -> broker.publish(queue, message("m3"))).isInstanceOf(BrokerRejectedException.class);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(broker.depth(queue)).isEqualTo(2));
    }

    @Test
    void aHandlerThatThrowsGetsTheMessageRedeliveredAndItIsAcknowledgedOnlyAfterSuccess() {
        String queue = "it.redeliver." + UUID.randomUUID();
        declareTestQueue(queue, 10);
        AtomicInteger calls = new AtomicInteger();
        List<String> seen = new CopyOnWriteArrayList<>();
        broker.subscribe(queue, m -> {
            seen.add(m.id());
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("boom");
            }
        });
        broker.publish(queue, message("redeliver-me"));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(calls.get()).isEqualTo(2));
        assertThat(seen).containsExactly("redeliver-me", "redeliver-me");
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(broker.depth(queue)).isZero());
    }

    @Test
    void hundredRecipientCampaignCompletesOverRabbitAndEveryJobIsSentExactlyOnce() throws Exception {
        StringBuilder csv = new StringBuilder("recipientId,email,phone\n");
        for (int i = 1; i <= 100; i++) {
            csv.append("r").append(i).append(",u").append(i).append("@example.com,+6012345").append(String.format("%04d", i)).append("\n");
        }
        Campaign c = campaigns.create(new CreateCommand(TenantId.of("acme"), "rabbit-" + UUID.randomUUID(), Channel.EMAIL,
                        "Hello", null, false, null), new ByteArrayInputStream(csv.toString().getBytes(StandardCharsets.UTF_8)));
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select status from campaign where id = ?", String.class, c.getId()))
                        .isEqualTo("COMPLETED"));
        assertThat(jdbc.queryForObject("select count(*) from notification_job where status = 'SENT'", Integer.class)).isEqualTo(100);
        assertThat(jdbc.queryForObject("select count(*) from provider_log", Integer.class)).isEqualTo(100);
        assertThat(jdbc.queryForObject("select count(*) from delivery_attempt where outcome = 'SENT'", Integer.class)).isEqualTo(100);
    }
}
