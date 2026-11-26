package com.appfuxion.notify.shared.domain;

public enum Channel {
    EMAIL, SMS, PUSH;

    public static Channel parse(String raw) {
        if (raw == null) {
            throw new InvalidValueException("channel is required");
        }
        try {
            return Channel.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new InvalidValueException("Unknown channel '" + raw + "'; expected EMAIL, SMS or PUSH");
        }
    }
}
