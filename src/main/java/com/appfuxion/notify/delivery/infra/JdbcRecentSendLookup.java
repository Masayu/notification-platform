package com.appfuxion.notify.delivery.infra;

import com.appfuxion.notify.delivery.rules.RecentSendLookup;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.RecipientId;
import com.appfuxion.notify.shared.domain.TenantId;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class JdbcRecentSendLookup implements RecentSendLookup {

    private final JdbcTemplate jdbc;

    public JdbcRecentSendLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean sentWithin(TenantId tenantId, RecipientId recipientId, Channel channel, String contentHash,
                              Duration window, Instant now) {
        if (contentHash == null) {
            return false;
        }
        Boolean found = jdbc.queryForObject("""
                select exists(select 1 from notification_job
                              where tenant_id = ? and recipient_id = ? and channel = ? and content_hash = ?
                                and status = 'SENT' and sent_at > ?)""",
                Boolean.class, tenantId.value(), recipientId.value(), channel.name(), contentHash,
                Timestamp.from(now.minus(window)));
        return Boolean.TRUE.equals(found);
    }
}
