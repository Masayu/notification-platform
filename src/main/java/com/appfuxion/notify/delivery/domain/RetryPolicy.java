package com.appfuxion.notify.delivery.domain;

import java.time.Duration;
import java.util.function.DoubleSupplier;

/** Exponential backoff with jitter and a hard cap on the number of attempts. */
public record RetryPolicy(int maxAttempts, Duration base, double multiplier, Duration cap) {

    public static RetryPolicy defaults() {
        return new RetryPolicy(5, Duration.ofSeconds(2), 2.0, Duration.ofMinutes(5));
    }

    /** Backoff before the (retryCount + 1)-th attempt; retryCount 0 is the wait after the first failure. */
    public Duration backoff(int retryCount) {
        double millis = base.toMillis() * Math.pow(multiplier, retryCount);
        long capped = (long) Math.min(millis, (double) cap.toMillis());
        return Duration.ofMillis(capped);
    }

    /** Backoff scaled by a factor in [0.8, 1.2] chosen by random01 in [0, 1]. */
    public Duration backoffWithJitter(int retryCount, DoubleSupplier random01) {
        double factor = 0.8 + 0.4 * random01.getAsDouble();
        return Duration.ofMillis(Math.round(backoff(retryCount).toMillis() * factor));
    }
}
