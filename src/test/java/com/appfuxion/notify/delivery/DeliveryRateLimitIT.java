package com.appfuxion.notify.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.shared.domain.Channel;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {"notify.delivery.rate-limit-per-minute=10", "notify.delivery.rate-wait-ms=0",
        "notify.delivery.batch-size=100"})
class DeliveryRateLimitIT extends PipelineSupport {

    @Test
    void onlyTenTokensPerMinuteAreSpentAndTheRestWaitWithoutConsumingRetries() throws IOException {
        create(Channel.EMAIL, csvOf(25, "example.com"));
        pump();
        assertThat(count("select count(*) from notification_job where status = 'SENT'")).isEqualTo(10);
        assertThat(count("select count(*) from notification_job where status = 'PENDING' and retry_count = 0")).isEqualTo(15);
        assertThat(count("select count(*) from provider_log")).isEqualTo(10);
        assertThat(count("select count(*) from delivery_attempt")).isEqualTo(10);
    }
}
