package com.appfuxion.notify.shared.domain;

public record RecipientId(String value) {
    private static final int MAX_LENGTH = 128;

    public RecipientId {
        if (value == null || value.isBlank()) {
            throw new InvalidValueException("recipientId is required");
        }
        if (value.length() > MAX_LENGTH) {
            throw new InvalidValueException("recipientId longer than " + MAX_LENGTH);
        }
    }

    public static RecipientId of(String value) {
        return new RecipientId(value == null ? null : value.trim());
    }

    @Override
    public String toString() {
        return value;
    }
}
