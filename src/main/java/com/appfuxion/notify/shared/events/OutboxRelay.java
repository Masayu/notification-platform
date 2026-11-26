package com.appfuxion.notify.shared.events;

import com.appfuxion.notify.shared.messaging.BrokerRejectedException;
import com.appfuxion.notify.shared.messaging.Message;
import com.appfuxion.notify.shared.messaging.MessageBroker;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes committed outbox rows. Rows are locked with SKIP LOCKED so several relays can run
 * side by side. Delivery is at-least-once, so consumers must be idempotent.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate jdbc;
    private final MessageBroker broker;

    public OutboxRelay(JdbcTemplate jdbc, MessageBroker broker) {
        this.jdbc = jdbc;
        this.broker = broker;
    }

    private record Row(long id, String tenantId, String type, String payload, String correlationId) {
    }

    /** @return the number of events published in this pass */
    @Transactional
    public int pollOnce(int batchSize) {
        List<Row> rows = jdbc.query("""
                select id, tenant_id, type, payload::text, correlation_id
                from outbox_event where published = false
                order by id limit ? for update skip locked""",
                (rs, i) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)),
                batchSize);
        List<Object[]> published = new ArrayList<>();
        for (Row row : rows) {
            Map<String, String> headers = new HashMap<>();
            headers.put("tenantId", row.tenantId());
            if (row.correlationId() != null) {
                headers.put("correlationId", row.correlationId());
            }
            try {
                broker.publish(EventTypes.routingKey(row.type()),
                        new Message(String.valueOf(row.id()), row.type(), row.payload(), headers));
                published.add(new Object[]{row.id()});
            } catch (BrokerRejectedException e) {
                log.warn("Broker rejected outbox event {}; backing off: {}", row.id(), e.getMessage());
                break;
            }
        }
        if (!published.isEmpty()) {
            jdbc.batchUpdate("update outbox_event set published = true where id = ?", published);
        }
        return published.size();
    }
}
