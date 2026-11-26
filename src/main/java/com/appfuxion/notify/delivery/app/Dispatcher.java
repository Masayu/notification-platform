package com.appfuxion.notify.delivery.app;

import com.appfuxion.notify.delivery.infra.JobClaims;
import com.appfuxion.notify.delivery.provider.ProviderCircuitBreakers;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.messaging.BrokerRejectedException;
import com.appfuxion.notify.shared.messaging.Message;
import com.appfuxion.notify.shared.messaging.MessageBroker;
import com.appfuxion.notify.shared.messaging.Topology;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Pulls due jobs out of the database and hands them to the delivery queues as batches of ids.
 * It is the back-pressure valve: nothing is published while the queue is above its high-water mark,
 * and a rejected publish returns the leases, so the database stays the source of truth.
 */
@Component
public class Dispatcher {

    private static final Logger log = LoggerFactory.getLogger(Dispatcher.class);

    private final JobClaims claims;
    private final MessageBroker broker;
    private final DeliveryProperties props;
    private final Clock clock;
    private final ObjectMapper json;
    private final ProviderCircuitBreakers breakers;

    public Dispatcher(JobClaims claims, MessageBroker broker, DeliveryProperties props, Clock clock,
                      ObjectMapper json, ProviderCircuitBreakers breakers) {
        this.breakers = breakers;
        this.claims = claims;
        this.broker = broker;
        this.props = props;
        this.clock = clock;
        this.json = json;
    }

    /** @return the number of jobs handed to the queue in this pass */
    public int dispatchOnce(Channel channel) {
        String queue = Topology.deliveryQueue(channel);
        CircuitBreaker.State breaker = breakers.forChannel(channel).getState();
        if (breaker == CircuitBreaker.State.OPEN || breaker == CircuitBreaker.State.FORCED_OPEN) {
            log.debug("Circuit breaker for {} is open, not dispatching", channel);
            return 0;
        }
        int dispatched = 0;
        for (int batch = 0; batch < props.getMaxBatchesPerPass(); batch++) {
            if (broker.depth(queue) >= props.getHighWaterBatches()) {
                log.debug("Queue {} above high-water mark, not dispatching", queue);
                break;
            }
            List<UUID> ids = claims.claimDue(channel, props.getBatchSize(), clock.instant(), props.getLease());
            if (ids.isEmpty()) {
                break;
            }
            try {
                broker.publish(Topology.deliveryRoutingKey(channel), message(ids));
                dispatched += ids.size();
            } catch (BrokerRejectedException e) {
                claims.releaseLeases(ids);
                log.warn("Queue {} full, released {} jobs: {}", queue, ids.size(), e.getMessage());
                break;
            }
        }
        return dispatched;
    }

    private Message message(List<UUID> ids) {
        try {
            String payload = json.writeValueAsString(Map.of("jobIds", ids));
            return new Message(UUID.randomUUID().toString(), "DeliveryBatch", payload,
                    Map.of("correlationId", UUID.randomUUID().toString()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
