package com.appfuxion.notify.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.delivery.provider.ProviderClient;
import com.appfuxion.notify.delivery.provider.ProviderResult;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.support.PostgresIntegrationTest;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "notify.dev-seed=false", "notify.scheduling.enabled=false", "notify.broker.inmemory.auto-deliver=false",
        "notify.provider.mode=http", "notify.provider.base-url=http://localhost:${local.server.port}"})
class ProviderHttpIT extends PostgresIntegrationTest {

    @Autowired
    ProviderClient client;
    @Autowired
    ProviderBehavior behavior;

    @BeforeEach
    void quiet() {
        behavior.configure(0, 0, 0, 1_000_000, new Random(5));
    }

    @Test
    void httpClientMapsSuccess() {
        ProviderResult r = client.send(Channel.EMAIL, "http-1", "a@b.com", "hi");
        assertThat(r.outcome()).isEqualTo(ProviderResult.Outcome.SUCCESS);
        assertThat(r.providerMessageId()).isNotBlank();
    }

    @Test
    void httpClientMapsServiceUnavailableToRetryableFailure() {
        behavior.configure(1.0, 0, 0, 1_000_000, new Random(5));
        assertThat(client.send(Channel.SMS, "http-2", "+60123456789", "hi").outcome())
                .isEqualTo(ProviderResult.Outcome.RETRYABLE_FAILURE);
    }

    @Test
    void httpClientMapsTooManyRequestsToRateLimited() {
        behavior.configure(0, 0, 0, 1, new Random(5));
        client.send(Channel.PUSH, "http-3", "device-token-xyz", "hi");
        assertThat(client.send(Channel.PUSH, "http-4", "device-token-xyz", "hi").outcome())
                .isEqualTo(ProviderResult.Outcome.RATE_LIMITED);
    }
}
