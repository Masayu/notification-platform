package com.appfuxion.notify.delivery.app;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Tunables of the delivery pipeline (notify.delivery.*). */
@ConfigurationProperties(prefix = "notify.delivery")
public class DeliveryProperties {
    /** Jobs per queue message; a batch should take well under the lease to process at the provider rate. */
    private int batchSize = 100;
    /** The dispatcher stops publishing when a delivery queue holds this many batches (back-pressure). */
    private int highWaterBatches = 50;
    private Duration lease = Duration.ofMinutes(5);
    private int parallelism = 8;
    private long rateWaitMs = 30_000;
    private int rateLimitPerMinute = 100;
    private int maxBatchesPerPass = 10;
    private Duration rateReleaseDelay = Duration.ofSeconds(5);
    private Duration breakerReleaseDelay = Duration.ofSeconds(15);
    private long dispatchIntervalMs = 500;

    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int batchSize) { this.batchSize = batchSize; }
    public int getHighWaterBatches() { return highWaterBatches; }
    public void setHighWaterBatches(int highWaterBatches) { this.highWaterBatches = highWaterBatches; }
    public Duration getLease() { return lease; }
    public void setLease(Duration lease) { this.lease = lease; }
    public int getParallelism() { return parallelism; }
    public void setParallelism(int parallelism) { this.parallelism = parallelism; }
    public long getRateWaitMs() { return rateWaitMs; }
    public void setRateWaitMs(long rateWaitMs) { this.rateWaitMs = rateWaitMs; }
    public int getRateLimitPerMinute() { return rateLimitPerMinute; }
    public void setRateLimitPerMinute(int rateLimitPerMinute) { this.rateLimitPerMinute = rateLimitPerMinute; }
    public int getMaxBatchesPerPass() { return maxBatchesPerPass; }
    public void setMaxBatchesPerPass(int maxBatchesPerPass) { this.maxBatchesPerPass = maxBatchesPerPass; }
    public Duration getRateReleaseDelay() { return rateReleaseDelay; }
    public void setRateReleaseDelay(Duration rateReleaseDelay) { this.rateReleaseDelay = rateReleaseDelay; }
    public Duration getBreakerReleaseDelay() { return breakerReleaseDelay; }
    public void setBreakerReleaseDelay(Duration breakerReleaseDelay) { this.breakerReleaseDelay = breakerReleaseDelay; }
    public long getDispatchIntervalMs() { return dispatchIntervalMs; }
    public void setDispatchIntervalMs(long dispatchIntervalMs) { this.dispatchIntervalMs = dispatchIntervalMs; }
}
