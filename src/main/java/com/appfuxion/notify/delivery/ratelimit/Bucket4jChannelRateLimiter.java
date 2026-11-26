package com.appfuxion.notify.delivery.ratelimit;

import com.appfuxion.notify.shared.domain.Channel;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BlockingStrategy;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.TimeMeter;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

/**
 * Token bucket per channel (greedy refill, one minute window). In-memory, so correct for a single
 * delivery instance; a distributed bucket (Bucket4j + Redis/Postgres) is the multi-instance change.
 */
public class Bucket4jChannelRateLimiter implements ChannelRateLimiter {

    private final Map<Channel, Bucket> buckets = new EnumMap<>(Channel.class);
    private final BlockingStrategy blockingStrategy;

    public Bucket4jChannelRateLimiter(Map<Channel, Integer> perMinute, TimeMeter clock,
                                      BlockingStrategy blockingStrategy) {
        this.blockingStrategy = blockingStrategy;
        perMinute.forEach((channel, limit) -> buckets.put(channel, Bucket.builder()
                .addLimit(Bandwidth.builder().capacity(limit).refillGreedy(limit, Duration.ofMinutes(1)).build())
                .withCustomTimePrecision(clock)
                .build()));
    }

    public static Bucket4jChannelRateLimiter systemClock(Map<Channel, Integer> perMinute) {
        return new Bucket4jChannelRateLimiter(perMinute, TimeMeter.SYSTEM_NANOTIME, BlockingStrategy.PARKING);
    }

    @Override
    public boolean tryAcquire(Channel channel, Duration maxWait) {
        Bucket bucket = buckets.get(channel);
        if (bucket == null) {
            throw new IllegalArgumentException("No rate limit configured for " + channel);
        }
        if (maxWait.isZero() || maxWait.isNegative()) {
            return bucket.tryConsume(1);
        }
        try {
            return bucket.asBlocking().tryConsume(1, maxWait, blockingStrategy);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
