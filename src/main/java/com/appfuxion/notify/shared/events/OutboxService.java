package com.appfuxion.notify.shared.events;

import com.appfuxion.notify.shared.logging.MdcKeys;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional outbox: events are inserted in the same transaction as the state change they describe,
 * and relayed to the broker only after that transaction has committed.
 */
@Service
public class OutboxService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public OutboxService(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(DomainEvent event) {
        try {
            jdbc.update("""
                    insert into outbox_event(tenant_id, aggregate_id, type, payload, correlation_id)
                    values (?, ?, ?, ?::jsonb, ?)""",
                    event.tenantId(), event.aggregateId(), event.type(),
                    json.writeValueAsString(event.data()), MDC.get(MdcKeys.CORRELATION_ID));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Event payload is not serialisable", e);
        }
    }
}
