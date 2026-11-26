package com.appfuxion.notify.delivery.infra;

import com.appfuxion.notify.campaign.app.JobRetryPort;
import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Bulk SQL for the dispatcher: leases due jobs (FOR UPDATE SKIP LOCKED, so several dispatchers never
 * take the same job) and resets failed jobs for retry-failures.
 */
@Component
public class JobClaims implements JobRetryPort {

    private final JdbcTemplate jdbc;

    public JobClaims(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record RunningCampaign(String tenantId, UUID campaignId) {
    }

    /** Leases up to limit due jobs of the channel, shared out round-robin over RUNNING campaigns. */
    public List<UUID> claimDue(Channel channel, int limit, Instant now, Duration lease) {
        List<RunningCampaign> running = jdbc.query("""
                select tenant_id, id from campaign
                where status = 'RUNNING' and channel = ? and scheduled_at <= ? order by created_at""",
                (rs, i) -> new RunningCampaign(rs.getString(1), (UUID) rs.getObject(2)), channel.name(),
                Timestamp.from(now));
        List<UUID> claimed = new ArrayList<>();
        int remainingCampaigns = running.size();
        for (RunningCampaign c : running) {
            int share = Math.max(1, (limit - claimed.size()) / Math.max(1, remainingCampaigns));
            claimed.addAll(claimFromCampaign(c, share, now, lease));
            remainingCampaigns--;
            if (claimed.size() >= limit) {
                break;
            }
        }
        return claimed;
    }

    private List<UUID> claimFromCampaign(RunningCampaign c, int limit, Instant now, Duration lease) {
        Timestamp nowTs = Timestamp.from(now);
        return jdbc.query("""
                update notification_job
                set lease_until = ?, updated_at = ?, version = version + 1,
                    status = case when status = 'PROCESSING' then 'PENDING' else status end
                where id in (
                    select id from notification_job
                    where tenant_id = ? and campaign_id = ? and status in ('PENDING', 'PROCESSING')
                      and next_attempt_at <= ? and (lease_until is null or lease_until < ?)
                    order by next_attempt_at limit ? for update skip locked)
                returning id""",
                (rs, i) -> (UUID) rs.getObject(1),
                Timestamp.from(now.plus(lease)), nowTs, c.tenantId(), c.campaignId(), nowTs, nowTs, limit);
    }

    /** Gives leases back, e.g. when the broker rejected the batch. */
    public void releaseLeases(List<UUID> ids) {
        jdbc.batchUpdate("update notification_job set lease_until = null where id = ? and status = 'PENDING'",
                ids.stream().map(id -> new Object[]{id}).toList());
    }

    @Override
    public int resetFailed(TenantId tenantId, CampaignId campaignId, Instant now) {
        return jdbc.update("""
                update notification_job
                set status = 'PENDING', retry_count = 0, next_attempt_at = ?, lease_until = null,
                    failure_reason = null, updated_at = ?
                where tenant_id = ? and campaign_id = ? and status = 'FAILED'
                  and failure_reason is distinct from 'INVALID_RECIPIENT'""",
                Timestamp.from(now), Timestamp.from(now), tenantId.value(), campaignId.value());
    }
}
