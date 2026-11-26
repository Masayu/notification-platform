package com.appfuxion.notify.shared.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.appfuxion.notify.support.PostgresIntegrationTest;
import com.appfuxion.notify.support.TestTenants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
@TestPropertySource(properties = "notify.api.rate-limit-per-minute=3")
class TenantRateLimitIT extends PostgresIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Test
    void fourthRequestInAMinuteIs429ForThatTenantOnly() throws Exception {
        TestTenants.seed(jdbc, "acme", "acme-key");
        TestTenants.seed(jdbc, "globex", "globex-key");
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/tenants/me").header("X-Api-Key", "acme-key")).andExpect(status().isOk());
        }
        mvc.perform(get("/tenants/me").header("X-Api-Key", "acme-key"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
        mvc.perform(get("/tenants/me").header("X-Api-Key", "globex-key")).andExpect(status().isOk());
    }
}
