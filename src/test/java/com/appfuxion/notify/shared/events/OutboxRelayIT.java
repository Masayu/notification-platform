package com.appfuxion.notify.shared.events;

import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.shared.messaging.InMemoryBroker;
import com.appfuxion.notify.shared.messaging.Message;
import com.appfuxion.notify.shared.messaging.Topology;
import com.appfuxion.notify.support.PostgresIntegrationTest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class OutboxRelayIT extends PostgresIntegrationTest {

    @Autowired
    OutboxService outbox;
    @Autowired
    OutboxRelay relay;
    @Autowired
    InMemoryBroker broker;
    @Autowired
    TransactionTemplate tx;

    @BeforeEach
    void resetBroker() {
        broker.reset();
        jdbc.update("insert into tenant(id, name) values ('acme', 'Acme') on conflict do nothing");
    }

    private void append(String aggregateId) {
        outbox.append(new DomainEvent("acme", aggregateId, EventTypes.NOTIFICATION_SENT, Map.of("n", aggregateId)));
    }

    @Test
    void eventAppendedInARolledBackTransactionIsNeverPublished() {
        try {
            tx.executeWithoutResult(s -> {
                append("1");
                throw new IllegalStateException("rollback");
            });
        } catch (IllegalStateException expected) {
            // transaction rolled back
        }
        assertThat(relay.pollOnce(100)).isZero();
        assertThat(broker.depth(Topology.Q_EVENTS)).isZero();
    }

    @Test
    void committedEventIsPublishedExactlyOnceAndMarkedPublished() {
        tx.executeWithoutResult(s -> append("1"));
        assertThat(relay.pollOnce(100)).isEqualTo(1);
        assertThat(relay.pollOnce(100)).isZero();
        assertThat(broker.depth(Topology.Q_EVENTS)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where published", Integer.class)).isEqualTo(1);
        Message m = broker.drain(Topology.Q_EVENTS).get(0);
        assertThat(m.type()).isEqualTo(EventTypes.NOTIFICATION_SENT);
        assertThat(m.headers()).containsEntry("tenantId", "acme");
    }

    @Test
    void brokerRejectionLeavesRemainingRowsUnpublishedForTheNextPoll() {
        broker.setMaxLength(Topology.Q_EVENTS, 1);
        tx.executeWithoutResult(s -> {
            append("1");
            append("2");
        });
        assertThat(relay.pollOnce(100)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where not published", Integer.class)).isEqualTo(1);
        broker.drain(Topology.Q_EVENTS);
        assertThat(relay.pollOnce(100)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where not published", Integer.class)).isZero();
    }

    @Test
    void concurrentRelaysNeverPublishTheSameRowTwice() {
        tx.executeWithoutResult(s -> {
            for (int i = 0; i < 60; i++) {
                append(String.valueOf(i));
            }
        });
        List<CompletableFuture<Integer>> runs = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            runs.add(CompletableFuture.supplyAsync(() -> relay.pollOnce(25)));
        }
        runs.forEach(CompletableFuture::join);
        while (relay.pollOnce(25) > 0) {
            // drain the rest
        }
        List<Message> all = broker.drain(Topology.Q_EVENTS);
        Set<String> ids = new HashSet<>();
        all.forEach(m -> ids.add(m.id()));
        assertThat(all).hasSize(60);
        assertThat(ids).hasSize(60);
    }
}
