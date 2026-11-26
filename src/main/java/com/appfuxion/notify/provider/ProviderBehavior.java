package com.appfuxion.notify.provider;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.random.RandomGenerator;

/** The simulated providers' misbehaviour: latency, random failures and a per-channel request limit. */
public class ProviderBehavior {

    private volatile double failureRate;
    private volatile int minLatencyMs;
    private volatile int maxLatencyMs;
    private volatile int ratePerMinute;
    private volatile RandomGenerator random;
    private final Map<String, Deque<Long>> windows = new HashMap<>();

    public ProviderBehavior(double failureRate, int minLatencyMs, int maxLatencyMs, int ratePerMinute,
                            RandomGenerator random) {
        configure(failureRate, minLatencyMs, maxLatencyMs, ratePerMinute, random);
    }

    public synchronized void configure(double failureRate, int minLatencyMs, int maxLatencyMs, int ratePerMinute,
                                       RandomGenerator random) {
        this.failureRate = failureRate;
        this.minLatencyMs = minLatencyMs;
        this.maxLatencyMs = maxLatencyMs;
        this.ratePerMinute = ratePerMinute;
        this.random = random;
        this.windows.clear();
    }

    public boolean shouldFail() {
        return random.nextDouble() < failureRate;
    }

    public long sampleLatencyMs() {
        if (maxLatencyMs <= minLatencyMs) {
            return minLatencyMs;
        }
        return minLatencyMs + random.nextInt(maxLatencyMs - minLatencyMs + 1);
    }

    public void simulateLatency() {
        long ms = sampleLatencyMs();
        if (ms > 0) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Sliding-window limit: at most ratePerMinute requests in any 60 s window, per channel. */
    public synchronized boolean tryAcquire(String channel, long nowMillis) {
        Deque<Long> window = windows.computeIfAbsent(channel, c -> new ArrayDeque<>());
        while (!window.isEmpty() && window.peekFirst() <= nowMillis - 60_000) {
            window.pollFirst();
        }
        if (window.size() >= ratePerMinute) {
            return false;
        }
        window.addLast(nowMillis);
        return true;
    }
}
