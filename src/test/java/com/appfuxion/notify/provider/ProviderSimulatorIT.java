package com.appfuxion.notify.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.appfuxion.notify.support.PostgresIntegrationTest;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@AutoConfigureMockMvc
class ProviderSimulatorIT extends PostgresIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ProviderBehavior behavior;

    @BeforeEach
    void quietProvider() {
        behavior.configure(0, 0, 0, 1_000_000, new Random(3));
    }

    ResultActions send(String channel, String key, String to) throws Exception {
        return mvc.perform(post("/provider/" + channel + "/send").contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"%s\",\"to\":\"%s\",\"content\":\"hi\"}".formatted(key, to)));
    }

    @Test
    void successReturnsProviderMessageIdAndLogsMaskedDestination() throws Exception {
        send("sms", "k1", "+60123456789").andExpect(status().isOk()).andExpect(jsonPath("$.providerMessageId").isNotEmpty());
        assertThat(jdbc.queryForObject("select masked_to from provider_log where idempotency_key = 'k1'", String.class))
                .isEqualTo("+60*******89");
        assertThat(jdbc.queryForObject("select count(*) from provider_log where masked_to like '%123456%'", Integer.class)).isZero();
    }

    @Test
    void repeatedIdempotencyKeyReturnsTheSameMessageWithoutASecondLogRow() throws Exception {
        String first = send("email", "same", "a@b.com").andReturn().getResponse().getContentAsString();
        String second = send("email", "same", "a@b.com").andReturn().getResponse().getContentAsString();
        assertThat(second).isEqualTo(first);
        assertThat(jdbc.queryForObject("select count(*) from provider_log", Integer.class)).isEqualTo(1);
    }

    @Test
    void failureRateOneAlwaysReturns503AndLogsNothing() throws Exception {
        behavior.configure(1.0, 0, 0, 1_000_000, new Random(3));
        send("push", "k2", "device-token-xyz").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PROVIDER_UNAVAILABLE"));
        assertThat(jdbc.queryForObject("select count(*) from provider_log", Integer.class)).isZero();
    }

    @Test
    void hundredAndFirstRequestInAMinuteIs429ForThatChannelOnly() throws Exception {
        behavior.configure(0, 0, 0, 100, new Random(3));
        for (int i = 0; i < 100; i++) {
            send("sms", "k" + i, "+60123456789").andExpect(status().isOk());
        }
        send("sms", "k-over", "+60123456789").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
        send("email", "e1", "a@b.com").andExpect(status().isOk());
    }
}
