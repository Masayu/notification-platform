package com.appfuxion.notify.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.appfuxion.notify.shared.domain.Channel;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
@AutoConfigureObservability
class MetricsIT extends PipelineSupport {

    @Autowired
    MockMvc mvc;

    @Test
    void prometheusEndpointExposesTheOperationalMetrics() throws Exception {
        create(Channel.EMAIL, csvOf(5, "example.com"));
        pump();
        String body = mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("notify_notifications_total{channel=\"EMAIL\",status=\"SENT\"} 5.0");
        assertThat(body).contains("notify_retry_total");
        assertThat(body).contains("notify_queue_depth{queue=");
        assertThat(body).contains("notify_processing_seconds_count");
        assertThat(body).contains("notify_ratelimit_wait_seconds_count");
        assertThat(body).contains("notify_circuit_state{channel=\"EMAIL\"}");
    }
}
