package com.appfuxion.notify.delivery.provider;

import com.appfuxion.notify.shared.domain.Channel;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

/**
 * One circuit breaker per provider channel: opens at 50% failures over 20 calls, stays open 30 s,
 * then probes with 5 calls. While open, deliveries are released without consuming a retry.
 */
public class ProviderCircuitBreakers {

    private final Map<Channel, CircuitBreaker> breakers = new EnumMap<>(Channel.class);

    public ProviderCircuitBreakers() {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .failureRateThreshold(50)
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                .minimumNumberOfCalls(20)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(5)
                .build();
        for (Channel channel : Channel.values()) {
            breakers.put(channel, CircuitBreaker.of("provider-" + channel.name().toLowerCase(), config));
        }
    }

    public CircuitBreaker forChannel(Channel channel) {
        return breakers.get(channel);
    }
}
