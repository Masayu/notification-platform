package com.appfuxion.notify.delivery.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RetryPolicyTest {

    private final RetryPolicy policy = RetryPolicy.defaults();

    @Test
    void backoffDoublesFromTwoSecondsAndCapsAtFiveMinutes() {
        assertThat(policy.backoff(0)).isEqualTo(Duration.ofSeconds(2));
        assertThat(policy.backoff(1)).isEqualTo(Duration.ofSeconds(4));
        assertThat(policy.backoff(2)).isEqualTo(Duration.ofSeconds(8));
        assertThat(policy.backoff(3)).isEqualTo(Duration.ofSeconds(16));
        assertThat(policy.backoff(4)).isEqualTo(Duration.ofSeconds(32));
        assertThat(policy.backoff(20)).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void jitterStaysWithinPlusMinusTwentyPercent() {
        assertThat(policy.backoffWithJitter(2, () -> 0.0)).isEqualTo(Duration.ofMillis(6400));
        assertThat(policy.backoffWithJitter(2, () -> 1.0)).isEqualTo(Duration.ofMillis(9600));
        assertThat(policy.backoffWithJitter(2, () -> 0.5)).isEqualTo(Duration.ofSeconds(8));
    }

    @Test
    void defaultsAllowFiveAttempts() {
        assertThat(policy.maxAttempts()).isEqualTo(5);
    }
}
