package com.appfuxion.notify.support;

import com.appfuxion.notify.shared.security.ApiKeys;
import org.springframework.jdbc.core.JdbcTemplate;

public final class TestTenants {
    private TestTenants() {
    }

    public static void seed(JdbcTemplate jdbc, String tenantId, String rawApiKey) {
        seed(jdbc, tenantId, rawApiKey, false, 100, 1_000_000);
    }

    public static void seed(JdbcTemplate jdbc, String tenantId, String rawApiKey, boolean platformAdmin,
                            int maxCampaigns, long maxMessages) {
        jdbc.update("""
                insert into tenant(id, name, timezone, platform_admin, plan_max_campaigns_per_month,
                                   plan_max_messages_per_month)
                values (?, ?, 'Asia/Kuala_Lumpur', ?, ?, ?)""", tenantId, tenantId, platformAdmin, maxCampaigns, maxMessages);
        jdbc.update("insert into api_key(key_hash, tenant_id) values (?, ?)", ApiKeys.hash(rawApiKey), tenantId);
    }
}
