package com.appfuxion.notify.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.support.TestTenants;
import java.io.IOException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class SuppressionApiIT extends PipelineSupport {

    @Autowired
    MockMvc mvc;

    @BeforeEach
    void admin() {
        TestTenants.seed(jdbc, "root", "root-key", true, 100, 1_000_000);
    }

    private void suppress(String key, String body, int expected) throws Exception {
        mvc.perform(post("/suppressions").header("X-Api-Key", key).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expected));
    }

    @Test
    void tenantSuppressionSkipsItsOwnSmsJobButNotAnotherTenants() throws Exception {
        suppress("acme-key", "{\"recipientId\":\"r1\",\"channel\":\"SMS\"}", 201);
        create(Channel.SMS, csvOf(2, "example.com"), "Your code", true); // transactional: no quiet-hours delay, suppression still applies
        pump();
        assertThat(str("select status from notification_job where recipient_id = 'r1'")).isEqualTo("SKIPPED");
        assertThat(str("select status from notification_job where recipient_id = 'r2'")).isEqualTo("SENT");

        TestTenants.seed(jdbc, "globex2", "globex2-key");
        assertThat(jdbc.queryForObject("select count(*) from suppression where tenant_id = 'globex2'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select tenant_id from suppression where recipient_id = 'r1'", String.class)).isEqualTo("acme");
    }

    @Test
    void addingTheSameSuppressionTwiceIsIdempotent() throws Exception {
        suppress("acme-key", "{\"recipientId\":\"r1\",\"channel\":\"EMAIL\"}", 201);
        suppress("acme-key", "{\"recipientId\":\"r1\",\"channel\":\"EMAIL\"}", 200);
        assertThat(count("select count(*) from suppression")).isEqualTo(1);
    }

    @Test
    void globalSuppressionIsForbiddenForOrdinaryTenants() throws Exception {
        suppress("acme-key", "{\"recipientId\":\"r1\",\"channel\":\"SMS\",\"global\":true}", 403);
        assertThat(count("select count(*) from suppression")).isZero();
    }

    @Test
    void platformAdminGlobalSuppressionAppliesToEveryTenant() throws Exception {
        suppress("root-key", "{\"recipientId\":\"r1\",\"channel\":\"EMAIL\",\"global\":true}", 201);
        create(Channel.EMAIL, csvOf(2, "example.com"));
        pump();
        assertThat(str("select status from notification_job where recipient_id = 'r1'")).isEqualTo("SKIPPED");
        assertThat(str("select status from notification_job where recipient_id = 'r2'")).isEqualTo("SENT");
    }

    @Test
    void invalidBodyIsRejected() throws Exception {
        suppress("acme-key", "{\"recipientId\":\"\",\"channel\":\"SMS\"}", 400);
        suppress("acme-key", "{\"recipientId\":\"r1\",\"channel\":\"FAX\"}", 400);
        suppress("nope", "{\"recipientId\":\"r1\",\"channel\":\"SMS\"}", 401);
    }
}
