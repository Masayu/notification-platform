package com.appfuxion.notify.shared.events;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "notify.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class OutboxScheduler {

    private final OutboxRelay relay;

    OutboxScheduler(OutboxRelay relay) {
        this.relay = relay;
    }

    @Scheduled(fixedDelayString = "${notify.outbox.poll-ms:200}")
    void relay() {
        while (relay.pollOnce(500) == 500) {
            // keep draining while batches come back full
        }
    }
}
