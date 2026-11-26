package com.appfuxion.notify.delivery.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.shared.domain.Channel;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ProviderCircuitBreakersTest {

    private static void call(CircuitBreaker breaker, boolean fail) {
        if (!breaker.tryAcquirePermission()) {
            return;
        }
        if (fail) {
            breaker.onError(1, TimeUnit.MILLISECONDS, new RuntimeException("HTTP_503"));
        } else {
            breaker.onSuccess(1, TimeUnit.MILLISECONDS);
        }
    }

    @Test
    void aSteadyTwentyPercentFailureRateNeverTripsTheBreaker() {
        CircuitBreaker breaker = new ProviderCircuitBreakers().forChannel(Channel.EMAIL);
        Random random = new Random(7);
        for (int i = 0; i < 200_000; i++) {
            call(breaker, random.nextDouble() < 0.20);
            assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        }
    }

    @Test
    void aProviderThatIsDownTripsTheBreakerQuickly() {
        CircuitBreaker breaker = new ProviderCircuitBreakers().forChannel(Channel.EMAIL);
        int calls = 0;
        while (breaker.getState() == CircuitBreaker.State.CLOSED && calls < 1000) {
            call(breaker, true);
            calls++;
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(calls).isLessThanOrEqualTo(100);
    }

    @Test
    void aProviderFailingHalfTheTimeIsConsideredUnhealthy() {
        CircuitBreaker breaker = new ProviderCircuitBreakers().forChannel(Channel.SMS);
        Random random = new Random(3);
        for (int i = 0; i < 2_000 && breaker.getState() == CircuitBreaker.State.CLOSED; i++) {
            call(breaker, random.nextDouble() < 0.60);
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }
}
