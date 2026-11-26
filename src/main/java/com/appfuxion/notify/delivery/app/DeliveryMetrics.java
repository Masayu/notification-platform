package com.appfuxion.notify.delivery.app;

import com.appfuxion.notify.delivery.provider.ProviderCircuitBreakers;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.messaging.MessageBroker;
import com.appfuxion.notify.shared.messaging.Topology;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

/** Throughput, failure, retry, backlog and latency metrics exposed on /actuator/prometheus. */
@Component
public class DeliveryMetrics {

    private final MeterRegistry registry;

    public DeliveryMetrics(MeterRegistry registry, MessageBroker broker, ProviderCircuitBreakers breakers) {
        this.registry = registry;
        for (String queue : List.of(Topology.Q_INGEST, Topology.Q_EVENTS, Topology.Q_DELIVERY_EMAIL,
                Topology.Q_DELIVERY_SMS, Topology.Q_DELIVERY_PUSH)) {
            Gauge.builder("notify.queue.depth", () -> broker.depth(queue)).tag("queue", queue).register(registry);
        }
        for (Channel channel : Channel.values()) {
            // Pre-register so the series exist (at zero) before the first event; alert rules need that.
            registry.counter("notify.retry.total", "channel", channel.name());
            for (String status : List.of("SENT", "FAILED", "SKIPPED", "DISCARDED")) {
                registry.counter("notify.notifications.total", "status", status, "channel", channel.name());
            }
            Gauge.builder("notify.circuit.state", () -> breakers.forChannel(channel).getState().getOrder())
                    .tag("channel", channel.name()).register(registry);
        }
    }

    public void notification(String status, Channel channel) {
        registry.counter("notify.notifications.total", "status", status, "channel", channel.name()).increment();
    }

    public void retry(Channel channel) {
        registry.counter("notify.retry.total", "channel", channel.name()).increment();
    }

    public void processing(Channel channel, Duration d) {
        Timer.builder("notify.processing.seconds").tag("channel", channel.name()).register(registry).record(d);
    }

    public void rateLimitWait(Channel channel, Duration d) {
        Timer.builder("notify.ratelimit.wait.seconds").tag("channel", channel.name()).register(registry).record(d);
    }
}
