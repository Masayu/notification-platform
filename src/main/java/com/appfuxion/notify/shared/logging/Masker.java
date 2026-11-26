package com.appfuxion.notify.shared.logging;

/**
 * Masks personally identifiable information before it reaches logs or delivery records (GDPR / SOC 2).
 * Message bodies are never logged at all, so no body masking is provided here.
 */
public final class Masker {
    private static final String FULL = "***";

    private Masker() {
    }

    public static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return FULL;
        }
        String p = phone.trim();
        if (p.length() <= 5) {
            return FULL;
        }
        return p.substring(0, 3) + "*".repeat(p.length() - 5) + p.substring(p.length() - 2);
    }

    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return FULL;
        }
        int at = email.indexOf('@');
        if (at < 1 || at == email.length() - 1) {
            return FULL;
        }
        String local = email.substring(0, at);
        String domain = email.substring(at + 1);
        int dot = domain.lastIndexOf('.');
        String domainMasked = dot > 0 ? domain.charAt(0) + "***" + domain.substring(dot) : domain.charAt(0) + "***";
        return local.charAt(0) + "***@" + domainMasked;
    }

    /** Masks any destination: email, phone number or opaque push token. */
    public static String maskAny(String value) {
        if (value == null || value.isBlank()) {
            return FULL;
        }
        if (value.contains("@")) {
            return maskEmail(value);
        }
        if (value.startsWith("+")) {
            return maskPhone(value);
        }
        if (value.length() <= 4) {
            return FULL;
        }
        return value.substring(0, 2) + FULL + value.substring(value.length() - 2);
    }
}
