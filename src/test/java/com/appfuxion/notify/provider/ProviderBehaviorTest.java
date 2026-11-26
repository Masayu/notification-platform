package com.appfuxion.notify.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;
import org.junit.jupiter.api.Test;

class ProviderBehaviorTest {

    @Test
    void failureRateConvergesToConfiguredTwentyPercent() {
        ProviderBehavior behavior = new ProviderBehavior(0.20, 0, 0, 1_000_000, new Random(42));
        int failures = 0;
        for (int i = 0; i < 2000; i++) {
            if (behavior.shouldFail()) {
                failures++;
            }
        }
        assertThat(failures / 2000.0).isBetween(0.15, 0.25);
    }

    @Test
    void latencyIsAlwaysBetweenFiftyAndTwoHundredMs() {
        ProviderBehavior behavior = new ProviderBehavior(0.2, 50, 200, 100, new Random(7));
        for (int i = 0; i < 1000; i++) {
            assertThat(behavior.sampleLatencyMs()).isBetween(50L, 200L);
        }
    }

    @Test
    void slidingWindowAllowsHundredPerMinutePerChannelThenRejects() {
        ProviderBehavior behavior = new ProviderBehavior(0, 0, 0, 100, new Random(1));
        long t0 = 1_000_000L;
        for (int i = 0; i < 100; i++) {
            assertThat(behavior.tryAcquire("sms", t0 + i)).isTrue();
        }
        assertThat(behavior.tryAcquire("sms", t0 + 101)).isFalse();
        assertThat(behavior.tryAcquire("email", t0 + 101)).isTrue();
        assertThat(behavior.tryAcquire("sms", t0 + 60_001)).isTrue();
    }
}
