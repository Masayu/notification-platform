package com.appfuxion.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.appfuxion.notify.support.PostgresIntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class SchemaIT extends PostgresIntegrationTest {

    @Test
    void migrationsCreateAllTables() {
        List<String> tables = jdbc.queryForList(
                "select tablename from pg_tables where schemaname = 'public'", String.class);
        assertThat(tables).contains("tenant", "api_key", "campaign", "recipient", "notification_job",
                "delivery_attempt", "outbox_event", "suppression", "provider_log");
    }

    @Test
    void duplicateJobForSameRecipientInCampaignIsRejected() {
        UUID campaignId = UUID.randomUUID();
        jdbc.update("insert into tenant(id, name) values ('acme', 'Acme')");
        jdbc.update("""
                insert into campaign(id, tenant_id, name, channel, template, status, scheduled_at)
                values (?, 'acme', 'c', 'EMAIL', 'hi', 'SCHEDULED', now())""", campaignId);
        String sql = """
                insert into notification_job(id, tenant_id, campaign_id, recipient_id, channel, status, next_attempt_at)
                values (?, 'acme', ?, 'r1', 'EMAIL', 'PENDING', now())""";
        jdbc.update(sql, UUID.randomUUID(), campaignId);
        assertThatThrownBy(() -> jdbc.update(sql, UUID.randomUUID(), campaignId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void jobCannotReferenceAnotherTenantsCampaign() {
        UUID campaignId = UUID.randomUUID();
        jdbc.update("insert into tenant(id, name) values ('acme', 'Acme'), ('globex', 'Globex')");
        jdbc.update("""
                insert into campaign(id, tenant_id, name, channel, template, status, scheduled_at)
                values (?, 'acme', 'c', 'EMAIL', 'hi', 'SCHEDULED', now())""", campaignId);
        assertThatThrownBy(() -> jdbc.update("""
                insert into notification_job(id, tenant_id, campaign_id, recipient_id, channel, status, next_attempt_at)
                values (?, 'globex', ?, 'r1', 'EMAIL', 'PENDING', now())""", UUID.randomUUID(), campaignId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void invalidStatusIsRejectedByCheckConstraint() {
        UUID campaignId = UUID.randomUUID();
        jdbc.update("insert into tenant(id, name) values ('acme', 'Acme')");
        assertThatThrownBy(() -> jdbc.update("""
                insert into campaign(id, tenant_id, name, channel, template, status, scheduled_at)
                values (?, 'acme', 'c', 'EMAIL', 'hi', 'BOGUS', now())""", campaignId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
