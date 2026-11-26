package com.appfuxion.notify.delivery.provider;

import com.appfuxion.notify.shared.domain.Channel;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

/**
 * One circuit breaker per provider channel: opens at 50% failures over the last 100 calls (judged once at
 * least 50 calls are recorded), stays open 30 s, then probes with 5 calls. While open, the dispatcher stops
 * handing out jobs for the channel and any job already in flight is released without consuming a retry.
 * The window is deliberately large: with 20 calls, ordinary 20% failure noise reaches 50% by chance often
 * enough to trip the breaker at high volume (found in the load test); with 100 it essentially never does.
 */
public class ProviderCircuitBreakers {

    private final Map<Channel, CircuitBreaker> breakers = new EnumMap<>(Channel.class);

    public ProviderCircuitBreakers() {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .failureRateThreshold(50)
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(100)
                .minimumNumberOfCalls(50)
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
