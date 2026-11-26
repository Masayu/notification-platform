package com.appfuxion.notify.shared.security;

import com.appfuxion.notify.shared.domain.TenantId;

/** Holds the tenant resolved from the API key for the duration of one request. */
public final class TenantContext {
    private static final ThreadLocal<TenantId> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void set(TenantId tenantId) {
        CURRENT.set(tenantId);
    }

    public static TenantId current() {
        TenantId tenantId = CURRENT.get();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to this request");
        }
        return tenantId;
    }

    public static void clear() {
        CURRENT.remove();
    }
}
