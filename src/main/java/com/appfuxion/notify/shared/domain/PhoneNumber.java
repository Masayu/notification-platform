package com.appfuxion.notify.shared.domain;

import java.util.regex.Pattern;

/** A phone number in E.164 format. */
public record PhoneNumber(String e164) {
    private static final Pattern PATTERN = Pattern.compile("^\\+[1-9]\\d{7,14}$");

    public PhoneNumber {
        if (e164 == null || !PATTERN.matcher(e164).matches()) {
            throw new InvalidValueException("Invalid phone number: expected E.164 such as +60123456789");
        }
    }

    public static PhoneNumber of(String raw) {
        return new PhoneNumber(raw == null ? null : raw.trim());
    }
}
