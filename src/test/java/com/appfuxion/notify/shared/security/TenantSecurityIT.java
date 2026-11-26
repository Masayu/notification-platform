package com.appfuxion.notify.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.appfuxion.notify.support.PostgresIntegrationTest;
import com.appfuxion.notify.support.TestTenants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class TenantSecurityIT extends PostgresIntegrationTest {

    @Autowired
    MockMvc mvc;

    private ListAppender<ILoggingEvent> appender;
    private Logger rootLogger;

    @BeforeEach
    void seed() {
        TestTenants.seed(jdbc, "acme", "acme-key");
        TestTenants.seed(jdbc, "globex", "globex-key");
        rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        appender = new ListAppender<>();
        appender.start();
        rootLogger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        rootLogger.detachAppender(appender);
    }

    @Test
    void missingApiKeyIs401() throws Exception {
        mvc.perform(get("/tenants/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void unknownApiKeyIs401() throws Exception {
        mvc.perform(get("/tenants/me").header("X-Api-Key", "nope")).andExpect(status().isUnauthorized());
    }

    @Test
    void validApiKeyResolvesTenantFromKeyNotFromRequest() throws Exception {
        mvc.perform(get("/tenants/me").header("X-Api-Key", "acme-key").header("X-Tenant-Id", "globex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("acme"));
    }

    @Test
    void correlationIdIsEchoedWhenSuppliedAndGeneratedWhenAbsent() throws Exception {
        mvc.perform(get("/tenants/me").header("X-Api-Key", "acme-key").header("X-Correlation-Id", "corr-123"))
                .andExpect(header().string("X-Correlation-Id", "corr-123"));
        String generated = mvc.perform(get("/tenants/me").header("X-Api-Key", "acme-key"))
                .andReturn().getResponse().getHeader("X-Correlation-Id");
        assertThat(generated).isNotBlank();
    }

    @Test
    void healthEndpointDoesNotRequireAnApiKey() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void logLinesInsideARequestCarryTenantAndCorrelationIds() throws Exception {
        mvc.perform(get("/tenants/me").header("X-Api-Key", "acme-key").header("X-Correlation-Id", "corr-xyz"))
                .andExpect(status().isOk());
        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getFormattedMessage()).contains("Tenant profile requested");
            assertThat(event.getMDCPropertyMap()).containsEntry("tenantId", "acme")
                    .containsEntry("correlationId", "corr-xyz");
        });
    }
}
