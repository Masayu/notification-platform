package com.appfuxion.notify.delivery.provider;

public record ProviderResult(Outcome outcome, String providerMessageId, String error) {

    public enum Outcome { SUCCESS, RETRYABLE_FAILURE, RATE_LIMITED }

    public static ProviderResult success(String id) {
        return new ProviderResult(Outcome.SUCCESS, id, null);
    }

    public static ProviderResult failure(String error) {
        return new ProviderResult(Outcome.RETRYABLE_FAILURE, null, error);
    }

    public static ProviderResult rateLimited() {
        return new ProviderResult(Outcome.RATE_LIMITED, null, "RATE_LIMITED");
    }
}
