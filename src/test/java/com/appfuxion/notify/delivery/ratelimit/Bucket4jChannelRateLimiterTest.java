package com.appfuxion.notify.delivery.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.shared.domain.Channel;
import io.github.bucket4j.TimeMeter;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class Bucket4jChannelRateLimiterTest {

    private final AtomicLong nanos = new AtomicLong();
    private Bucket4jChannelRateLimiter limiter;

    @BeforeEach
    void setUp() {
        TimeMeter clock = new TimeMeter() {
            @Override
            public long currentTimeNanos() {
                return nanos.get();
            }

            @Override
            public boolean isWallClockBased() {
                return false;
            }
        };
        // The fake "sleep" simply advances the fake clock, so tests never really wait.
        limiter = new Bucket4jChannelRateLimiter(
                Map.of(Channel.EMAIL, 100, Channel.SMS, 100, Channel.PUSH, 100), clock, nanos::addAndGet);
    }

    @Test
    void allowsExactlyHundredPerMinutePerChannel() {
        for (int i = 0; i < 100; i++) {
            assertThat(limiter.tryAcquire(Channel.EMAIL, Duration.ZERO)).as("request %d", i + 1).isTrue();
        }
        assertThat(limiter.tryAcquire(Channel.EMAIL, Duration.ZERO)).isFalse();
    }

    @Test
    void refillsAfterOneMinute() {
        for (int i = 0; i < 100; i++) {
            limiter.tryAcquire(Channel.EMAIL, Duration.ZERO);
        }
        nanos.addAndGet(Duration.ofMinutes(1).toNanos());
        int granted = 0;
        for (int i = 0; i < 110; i++) {
            if (limiter.tryAcquire(Channel.EMAIL, Duration.ZERO)) {
                granted++;
            }
        }
        assertThat(granted).isEqualTo(100);
    }

    @Test
    void channelsAreIndependent() {
        for (int i = 0; i < 100; i++) {
            limiter.tryAcquire(Channel.SMS, Duration.ZERO);
        }
        assertThat(limiter.tryAcquire(Channel.SMS, Duration.ZERO)).isFalse();
        assertThat(limiter.tryAcquire(Channel.EMAIL, Duration.ZERO)).isTrue();
        assertThat(limiter.tryAcquire(Channel.PUSH, Duration.ZERO)).isTrue();
    }

    @Test
    void waitsForRefillWhenWithinMaxWait() {
        for (int i = 0; i < 100; i++) {
            limiter.tryAcquire(Channel.EMAIL, Duration.ZERO);
        }
        // One token refills every 600 ms.
        assertThat(limiter.tryAcquire(Channel.EMAIL, Duration.ofSeconds(2))).isTrue();
    }

    @Test
    void givesUpWhenRefillWouldTakeLongerThanMaxWait() {
        for (int i = 0; i < 100; i++) {
            limiter.tryAcquire(Channel.EMAIL, Duration.ZERO);
        }
        assertThat(limiter.tryAcquire(Channel.EMAIL, Duration.ofMillis(100))).isFalse();
    }
}
