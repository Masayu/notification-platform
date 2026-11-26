package com.appfuxion.notify.delivery.ratelimit;

import com.appfuxion.notify.shared.domain.Channel;
import java.time.Duration;

/** Throttles calls to a provider channel. */
public interface ChannelRateLimiter {

    /**
     * Takes one token for the channel, waiting up to maxWait for a refill.
     *
     * @return true when a token was obtained, false when the caller should back off
     */
    boolean tryAcquire(Channel channel, Duration maxWait);
}
