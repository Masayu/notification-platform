package com.appfuxion.notify.shared.domain;

import java.util.regex.Pattern;

/** Identifies a tenant. Lower-case slug, 3 to 64 characters. */
public record TenantId(String value) {
    private static final Pattern PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{2,63}$");

    public TenantId {
        if (value == null || !PATTERN.matcher(value).matches()) {
            throw new InvalidValueException("Invalid tenantId: must match " + PATTERN.pattern());
        }
    }

    public static TenantId of(String value) {
        return new TenantId(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
