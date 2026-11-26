package com.appfuxion.notify.shared.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InMemoryBrokerTest {

    private InMemoryBroker broker;

    private static Message msg(String id) {
        return new Message(id, "T", "{}", Map.of());
    }

    @BeforeEach
    void setUp() {
        broker = new InMemoryBroker(false);
    }

    @Test
    void routesByTopologyBindings() {
        broker.publish("campaign.created", msg("1"));
        broker.publish("notification.sent", msg("2"));
        broker.publish("delivery.email", msg("3"));
        assertThat(broker.depth(Topology.Q_INGEST)).isEqualTo(1);
        assertThat(broker.depth(Topology.Q_EVENTS)).isEqualTo(2);
        assertThat(broker.depth(Topology.Q_DELIVERY_EMAIL)).isEqualTo(1);
        assertThat(broker.depth(Topology.Q_DELIVERY_SMS)).isZero();
    }

    @Test
    void rejectsPublishBeyondMaxLength() {
        broker.setMaxLength(Topology.Q_DELIVERY_EMAIL, 2);
        broker.publish("delivery.email", msg("1"));
        broker.publish("delivery.email", msg("2"));
        assertThatThrownBy(() -> broker.publish("delivery.email", msg("3")))
                .isInstanceOf(BrokerRejectedException.class);
        assertThat(broker.depth(Topology.Q_DELIVERY_EMAIL)).isEqualTo(2);
    }

    @Test
    void deliversToSubscribersInOrderOnDeliverAll() {
        List<String> seen = new ArrayList<>();
        broker.subscribe(Topology.Q_INGEST, m -> seen.add(m.id()));
        broker.publish("campaign.created", msg("a"));
        broker.publish("campaign.created", msg("b"));
        assertThat(seen).isEmpty();
        broker.deliverAll();
        assertThat(seen).containsExactly("a", "b");
        assertThat(broker.depth(Topology.Q_INGEST)).isZero();
    }

    @Test
    void failingHandlerCausesRedeliveryUpToThreeTimes() {
        List<String> seen = new ArrayList<>();
        broker.subscribe(Topology.Q_INGEST, m -> {
            seen.add(m.id());
            if (seen.size() < 3) {
                throw new IllegalStateException("boom");
            }
        });
        broker.publish("campaign.created", msg("x"));
        broker.deliverAll();
        assertThat(seen).containsExactly("x", "x", "x");
    }

    @Test
    void redeliverLastDuplicatesTheLastDeliveredMessage() {
        List<String> seen = new ArrayList<>();
        broker.subscribe(Topology.Q_INGEST, m -> seen.add(m.id()));
        broker.publish("campaign.created", msg("a"));
        broker.deliverAll();
        broker.redeliverLast(Topology.Q_INGEST);
        broker.deliverAll();
        assertThat(seen).containsExactly("a", "a");
    }
}
