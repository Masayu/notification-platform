package com.appfuxion.notify.delivery.app;

import com.appfuxion.notify.shared.domain.Channel;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "notify.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class DispatchScheduler {

    private final Dispatcher dispatcher;

    DispatchScheduler(Dispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${notify.delivery.dispatch-interval-ms:500}")
    void run() {
        for (Channel channel : Channel.values()) {
            dispatcher.dispatchOnce(channel);
        }
    }
}
