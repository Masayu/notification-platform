package com.appfuxion.notify.shared.tenant;

import com.appfuxion.notify.campaign.rules.TenantQuota;
import com.appfuxion.notify.shared.domain.TenantId;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TenantRepository {

    private final JdbcTemplate jdbc;

    public TenantRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<TenantRecord> find(TenantId tenantId) {
        return query(tenantId, "");
    }

    /** Reads the tenant row and locks it until the surrounding transaction ends (quota reservation). */
    public Optional<TenantRecord> findForUpdate(TenantId tenantId) {
        return query(tenantId, " for update");
    }

    private Optional<TenantRecord> query(TenantId tenantId, String lockClause) {
        return jdbc.query("""
                select id, name, timezone, platform_admin, plan_max_campaigns_per_month,
                       plan_max_messages_per_month, used_campaigns, used_messages, usage_month
                from tenant where id = ?""" + lockClause, rs -> {
            if (!rs.next()) {
                return Optional.<TenantRecord>empty();
            }
            boolean currentMonth = YearMonth.now(ZoneOffset.UTC).toString().equals(rs.getString("usage_month"));
            TenantQuota quota = new TenantQuota(rs.getInt("plan_max_campaigns_per_month"),
                    rs.getLong("plan_max_messages_per_month"),
                    currentMonth ? rs.getInt("used_campaigns") : 0,
                    currentMonth ? rs.getLong("used_messages") : 0L);
            return Optional.of(new TenantRecord(TenantId.of(rs.getString("id")), rs.getString("name"),
                    ZoneId.of(rs.getString("timezone")), rs.getBoolean("platform_admin"), quota));
        }, tenantId.value());
    }

    /** Adds usage for the current month, rolling the counters over when a new month has started. */
    public void addUsage(TenantId tenantId, int campaigns, long messages) {
        String month = YearMonth.now(ZoneOffset.UTC).toString();
        jdbc.update("""
                update tenant set
                  used_campaigns = case when usage_month = ? then used_campaigns else 0 end + ?,
                  used_messages  = case when usage_month = ? then used_messages  else 0 end + ?,
                  usage_month = ?
                where id = ?""", month, campaigns, month, messages, month, tenantId.value());
    }

    public Optional<TenantId> findByApiKeyHash(String keyHash) {
        return jdbc.query("select tenant_id from api_key where key_hash = ?",
                rs -> rs.next() ? Optional.of(TenantId.of(rs.getString(1))) : Optional.<TenantId>empty(), keyHash);
    }
}
