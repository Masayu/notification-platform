package com.appfuxion.notify.delivery.infra;

import com.appfuxion.notify.delivery.rules.SuppressionLookup;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.RecipientId;
import com.appfuxion.notify.shared.domain.TenantId;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class JdbcSuppressionLookup implements SuppressionLookup {

    private final JdbcTemplate jdbc;

    public JdbcSuppressionLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isSuppressed(TenantId tenantId, RecipientId recipientId, Channel channel) {
        Boolean found = jdbc.queryForObject("""
                select exists(select 1 from suppression
                              where recipient_id = ? and channel = ? and (tenant_id is null or tenant_id = ?))""",
                Boolean.class, recipientId.value(), channel.name(), tenantId.value());
        return Boolean.TRUE.equals(found);
    }
}
