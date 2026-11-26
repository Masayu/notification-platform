package com.appfuxion.notify.shared.domain;

import java.util.regex.Pattern;

public record EmailAddress(String value) {
    private static final Pattern PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");

    public EmailAddress {
        if (value == null || value.length() > 320 || !PATTERN.matcher(value).matches()) {
            throw new InvalidValueException("Invalid email address");
        }
    }

    public static EmailAddress of(String raw) {
        return new EmailAddress(raw == null ? null : raw.trim());
    }
}
