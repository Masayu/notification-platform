package com.appfuxion.notify.delivery.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.delivery.provider.ProviderCircuitBreakers;
import com.appfuxion.notify.shared.domain.Channel;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;

class ProviderCircuitBreakersTest {

    @Test
    void opensAfterHalfOfTwentyCallsFailAndThenRejectsCalls() {
        ProviderCircuitBreakers breakers = new ProviderCircuitBreakers();
        CircuitBreaker breaker = breakers.forChannel(Channel.SMS);
        for (int i = 0; i < 20; i++) {
            breaker.onError(0, java.util.concurrent.TimeUnit.MILLISECONDS, new RuntimeException("503"));
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        org.assertj.core.api.Assertions.assertThatThrownBy(breaker::acquirePermission)
                .isInstanceOf(CallNotPermittedException.class);
    }

    @Test
    void breakersAreIndependentPerChannel() {
        ProviderCircuitBreakers breakers = new ProviderCircuitBreakers();
        for (int i = 0; i < 20; i++) {
            breakers.forChannel(Channel.SMS)
                    .onError(0, java.util.concurrent.TimeUnit.MILLISECONDS, new RuntimeException("503"));
        }
        assertThat(breakers.forChannel(Channel.EMAIL).getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}
