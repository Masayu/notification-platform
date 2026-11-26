package com.appfuxion.notify.shared.events;

import com.appfuxion.notify.shared.messaging.Message;
import com.appfuxion.notify.shared.messaging.MessageBroker;
import com.appfuxion.notify.shared.messaging.Topology;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Subscribes to every domain event: structured audit trail and an events counter by type. */
@Component
public class AuditEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(AuditEventConsumer.class);

    private final MessageBroker broker;
    private final MeterRegistry meters;

    public AuditEventConsumer(MessageBroker broker, MeterRegistry meters) {
        this.broker = broker;
        this.meters = meters;
    }

    @PostConstruct
    void subscribe() {
        broker.subscribe(Topology.Q_EVENTS, this::handle);
    }

    void handle(Message message) {
        meters.counter("notify.events.total", "type", message.type()).increment();
        log.debug("Domain event {} id={}", message.type(), message.id());
    }
}
