package com.appfuxion.notify.delivery.infra;

import com.appfuxion.notify.campaign.ingest.IngestContext;
import com.appfuxion.notify.campaign.ingest.JobCounts;
import com.appfuxion.notify.campaign.ingest.JobIntake;
import com.appfuxion.notify.campaign.ingest.RecipientRow;
import com.appfuxion.notify.delivery.domain.NotificationJob;
import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.EmailAddress;
import com.appfuxion.notify.shared.domain.InvalidValueException;
import com.appfuxion.notify.shared.domain.PhoneNumber;
import com.appfuxion.notify.shared.domain.RecipientId;
import com.appfuxion.notify.shared.domain.TenantId;
import java.sql.Timestamp;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Bulk, idempotent insertion of recipients and jobs (JDBC batches; ON CONFLICT DO NOTHING). */
@Component
public class JdbcJobIntake implements JobIntake {

    private final JdbcTemplate jdbc;

    public JdbcJobIntake(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void write(IngestContext ctx, List<RecipientRow> rows) {
        List<Object[]> recipients = new ArrayList<>(rows.size());
        List<Object[]> jobs = new ArrayList<>(rows.size());
        Timestamp now = Timestamp.from(ctx.now());
        for (RecipientRow row : rows) {
            String recipientId = row.recipientId().isBlank() ? "row-" + row.rowNumber() : row.recipientId();
            if (recipientId.length() > 128) {
                recipientId = recipientId.substring(0, 128);
            }
            String zone = validZone(row.timezone());
            recipients.add(new Object[]{ctx.tenantId().value(), ctx.campaignId().value(), recipientId,
                    emptyToNull(row.email()), emptyToNull(row.phone()), zone});
            boolean valid = !row.recipientId().isBlank() && isDeliverable(ctx.channel(), row);
            jobs.add(new Object[]{UUID.randomUUID(), ctx.tenantId().value(), ctx.campaignId().value(), recipientId,
                    ctx.channel().name(), valid ? "PENDING" : "FAILED",
                    valid ? null : NotificationJob.INVALID_RECIPIENT, valid ? ctx.contentHash() : null, now, now});
        }
        jdbc.batchUpdate("""
                insert into recipient(tenant_id, campaign_id, recipient_id, email, phone, timezone)
                values (?, ?, ?, ?, ?, ?) on conflict do nothing""", recipients);
        jdbc.batchUpdate("""
                insert into notification_job(id, tenant_id, campaign_id, recipient_id, channel, status,
                                             failure_reason, content_hash, next_attempt_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (tenant_id, campaign_id, recipient_id) do nothing""",
                jobs);
    }

    /** EMAIL needs a valid address, SMS a valid E.164 phone; PUSH is addressed by recipientId. */
    private static boolean isDeliverable(Channel channel, RecipientRow row) {
        try {
            switch (channel) {
                case EMAIL -> EmailAddress.of(row.email());
                case SMS -> PhoneNumber.of(row.phone());
                case PUSH -> RecipientId.of(row.recipientId());
            }
            return true;
        } catch (InvalidValueException e) {
            return false;
        }
    }

    private static String validZone(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ZoneId.of(raw.trim()).getId();
        } catch (java.time.DateTimeException e) {
            return null;
        }
    }

    private static String emptyToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    @Override
    public JobCounts counts(TenantId tenantId, CampaignId campaignId) {
        return jdbc.queryForObject("""
                select count(*),
                       count(*) filter (where status = 'SENT'),
                       count(*) filter (where status = 'FAILED'),
                       count(*) filter (where status = 'SKIPPED'),
                       count(*) filter (where status = 'DISCARDED'),
                       count(*) filter (where status = 'FAILED' and failure_reason = 'INVALID_RECIPIENT')
                from notification_job where tenant_id = ? and campaign_id = ?""",
                (rs, i) -> new JobCounts(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5),
                        rs.getInt(6)),
                tenantId.value(), campaignId.value());
    }
}
