package com.appfuxion.notify.delivery.infra;

import com.appfuxion.notify.campaign.app.CampaignJobStats;
import com.appfuxion.notify.delivery.domain.JobStatus;
import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.TenantId;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class JdbcCampaignJobStats implements CampaignJobStats {

    private final JdbcTemplate jdbc;

    public JdbcCampaignJobStats(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, Long> errorBreakdown(TenantId tenantId, CampaignId campaignId) {
        Map<String, Long> result = new LinkedHashMap<>();
        jdbc.query("""
                select failure_reason, count(*) from notification_job
                where tenant_id = ? and campaign_id = ? and failure_reason is not null
                  and status in ('FAILED', 'SKIPPED', 'DISCARDED')
                group by failure_reason order by count(*) desc""", rs -> {
            result.put(rs.getString(1), rs.getLong(2));
        }, tenantId.value(), campaignId.value());
        return result;
    }

    @Override
    public long retryQueueSize(TenantId tenantId, CampaignId campaignId) {
        Long n = jdbc.queryForObject("""
                select count(*) from notification_job
                where tenant_id = ? and campaign_id = ? and status = 'PENDING' and retry_count > 0""",
                Long.class, tenantId.value(), campaignId.value());
        return n == null ? 0 : n;
    }

    @Override
    public boolean hasOutstandingJobs(TenantId tenantId, CampaignId campaignId) {
        Boolean found = jdbc.queryForObject("""
                select exists(select 1 from notification_job
                              where tenant_id = ? and campaign_id = ? and status in ('PENDING', 'PROCESSING'))""",
                Boolean.class, tenantId.value(), campaignId.value());
        return Boolean.TRUE.equals(found);
    }

    @Override
    public Map<JobStatus, Long> statusCounts(TenantId tenantId, CampaignId campaignId) {
        Map<JobStatus, Long> result = new EnumMap<>(JobStatus.class);
        jdbc.query("""
                select status, count(*) from notification_job
                where tenant_id = ? and campaign_id = ? group by status""", rs -> {
            result.put(JobStatus.valueOf(rs.getString(1)), rs.getLong(2));
        }, tenantId.value(), campaignId.value());
        return result;
    }
}
