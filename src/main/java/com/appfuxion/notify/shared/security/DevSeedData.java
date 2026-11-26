package com.appfuxion.notify.shared.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Seeds demo tenants and API keys for local runs. Disabled with notify.dev-seed=false. */
@Component
@ConditionalOnProperty(name = "notify.dev-seed", havingValue = "true")
public class DevSeedData implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DevSeedData.class);
    private final JdbcTemplate jdbc;

    public DevSeedData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(String... args) {
        Integer existing = jdbc.queryForObject("select count(*) from tenant", Integer.class);
        if (existing != null && existing > 0) {
            return;
        }
        seed("acme", "Acme Bank", "Asia/Kuala_Lumpur", false, "acme-dev-key");
        seed("globex", "Globex Airlines", "Asia/Singapore", false, "globex-dev-key");
        seed("platform", "Platform Admin", "UTC", true, "platform-dev-key");
        log.info("Seeded demo tenants acme, globex, platform (dev only; keys are <tenant>-dev-key)");
    }

    private void seed(String id, String name, String timezone, boolean admin, String rawKey) {
        jdbc.update("""
                insert into tenant(id, name, timezone, platform_admin, plan_max_campaigns_per_month,
                                   plan_max_messages_per_month)
                values (?, ?, ?, ?, 1000, 100000000)""", id, name, timezone, admin);
        jdbc.update("insert into api_key(key_hash, tenant_id) values (?, ?)", ApiKeys.hash(rawKey), id);
    }
}
