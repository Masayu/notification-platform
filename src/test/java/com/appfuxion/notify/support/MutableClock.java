package com.appfuxion.notify.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A clock tests can freeze at an instant and move forward; follows the real time until frozen. */
public class MutableClock extends Clock {
    private volatile Instant frozen;
    private volatile Duration offset = Duration.ZERO;

    public void freezeAt(Instant instant) {
        this.frozen = instant;
    }

    public void advance(Duration duration) {
        if (frozen != null) {
            frozen = frozen.plus(duration);
        } else {
            offset = offset.plus(duration);
        }
    }

    public void reset() {
        frozen = null;
        offset = Duration.ZERO;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return frozen != null ? frozen : Instant.now().plus(offset);
    }
}
