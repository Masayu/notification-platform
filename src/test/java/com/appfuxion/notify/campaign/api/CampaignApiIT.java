package com.appfuxion.notify.campaign.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.appfuxion.notify.support.PostgresIntegrationTest;
import com.appfuxion.notify.support.TestTenants;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@AutoConfigureMockMvc
class CampaignApiIT extends PostgresIntegrationTest {

    static final String CSV = "recipientId,email,phone\nr1,a@b.com,+60123456789\nr2,c@d.com,+60123456780\n";

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;

    @BeforeEach
    void seed() {
        TestTenants.seed(jdbc, "acme", "acme-key");
        TestTenants.seed(jdbc, "globex", "globex-key");
    }

    String meta(String tenant, String name, String channel) {
        return """
                {"tenantId":"%s","name":"%s","channel":"%s","template":"Hello {{name}}"}""".formatted(tenant, name, channel);
    }

    ResultActions create(String apiKey, String metadata, String csv, String idempotencyKey) throws Exception {
        MockHttpServletRequestBuilder req = multipart("/campaigns")
                .file(new MockMultipartFile("metadata", "", "application/json", metadata.getBytes(StandardCharsets.UTF_8)))
                .file(new MockMultipartFile("file", "recipients.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .header("X-Api-Key", apiKey);
        if (idempotencyKey != null) {
            req.header("Idempotency-Key", idempotencyKey);
        }
        return mvc.perform(req);
    }

    String createdId(ResultActions result) throws Exception {
        JsonNode body = json.readTree(result.andReturn().getResponse().getContentAsString());
        return body.get("id").asText();
    }

    @Test
    void createReturns202WithScheduledStatusAndReservesUsage() throws Exception {
        create("acme-key", meta("acme", "Promo", "EMAIL"), CSV, null)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.id").isNotEmpty());
        assertThat(jdbc.queryForObject("select count(*) from campaign", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select used_campaigns from tenant where id='acme'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select used_messages from tenant where id='acme'", Long.class)).isEqualTo(2L);
    }

    @Test
    void headerOnlyCsvIs422AndWritesNothing() throws Exception {
        create("acme-key", meta("acme", "Promo", "EMAIL"), "recipientId,email,phone\n", null)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EMPTY_CSV"));
        assertThat(jdbc.queryForObject("select count(*) from campaign", Integer.class)).isZero();
    }

    @Test
    void wrongHeaderIs400() throws Exception {
        create("acme-key", meta("acme", "Promo", "EMAIL"), "id,mail,tel\nr1,a@b.com,1\n", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CSV"));
    }

    @Test
    void unknownChannelIs400() throws Exception {
        create("acme-key", meta("acme", "Promo", "FAX"), CSV, null).andExpect(status().isBadRequest());
    }

    @Test
    void overQuotaTenantGets422AndNoCampaignRow() throws Exception {
        TestTenants.seed(jdbc, "tiny", "tiny-key", false, 10, 1);
        create("tiny-key", meta("tiny", "Promo", "EMAIL"), CSV, null)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("QUOTA_EXCEEDED"))
                .andExpect(jsonPath("$.message").value("MESSAGE_QUOTA_EXCEEDED"));
        assertThat(jdbc.queryForObject("select count(*) from campaign", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select used_messages from tenant where id='tiny'", Long.class)).isZero();
    }

    @Test
    void repeatedIdempotencyKeyReturnsTheOriginalCampaign() throws Exception {
        String first = createdId(create("acme-key", meta("acme", "Promo", "EMAIL"), CSV, "key-1").andExpect(status().isAccepted()));
        String second = createdId(create("acme-key", meta("acme", "Promo", "EMAIL"), CSV, "key-1").andExpect(status().isAccepted()));
        assertThat(second).isEqualTo(first);
        assertThat(jdbc.queryForObject("select count(*) from campaign", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select used_messages from tenant where id='acme'", Long.class)).isEqualTo(2L);
    }

    @Test
    void bodyTenantMustMatchTheApiKeyTenant() throws Exception {
        create("acme-key", meta("globex", "Promo", "EMAIL"), CSV, null)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_MISMATCH"));
    }

    @Test
    void listIsTenantScopedFilterableAndPaged() throws Exception {
        create("acme-key", meta("acme", "Summer promo", "EMAIL"), CSV, null).andExpect(status().isAccepted());
        create("acme-key", meta("acme", "OTP notice", "SMS"), CSV, null).andExpect(status().isAccepted());
        create("acme-key", meta("acme", "Winter promo", "EMAIL"), CSV, null).andExpect(status().isAccepted());
        create("globex-key", meta("globex", "Other tenant promo", "EMAIL"), CSV, null).andExpect(status().isAccepted());

        mvc.perform(get("/campaigns").header("X-Api-Key", "acme-key"))
                .andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(get("/campaigns").param("q", "promo").header("X-Api-Key", "acme-key"))
                .andExpect(jsonPath("$.totalElements").value(2));
        mvc.perform(get("/campaigns").param("channel", "SMS").header("X-Api-Key", "acme-key"))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].name").value("OTP notice"));
        mvc.perform(get("/campaigns").param("status", "RUNNING").header("X-Api-Key", "acme-key"))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/campaigns").param("size", "2").param("page", "1").header("X-Api-Key", "acme-key"))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.totalPages").value(2));
    }

    @Test
    void getReturnsDetailForOwnCampaign() throws Exception {
        String id = createdId(create("acme-key", meta("acme", "Promo", "EMAIL"), CSV, null));
        mvc.perform(get("/campaigns/" + id).header("X-Api-Key", "acme-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.channel").value("EMAIL"))
                .andExpect(jsonPath("$.retryQueueSize").value(0))
                .andExpect(jsonPath("$.errorBreakdown").isMap());
    }

    @Test
    void anotherTenantsCampaignIs404() throws Exception {
        String id = createdId(create("acme-key", meta("acme", "Promo", "EMAIL"), CSV, null));
        mvc.perform(get("/campaigns/" + id).header("X-Api-Key", "globex-key")).andExpect(status().isNotFound());
        mvc.perform(get("/campaigns/" + java.util.UUID.randomUUID()).header("X-Api-Key", "acme-key"))
                .andExpect(status().isNotFound());
    }
}
