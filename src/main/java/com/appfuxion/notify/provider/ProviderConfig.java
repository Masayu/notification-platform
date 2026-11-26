package com.appfuxion.notify.provider;

import java.util.Random;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ProviderConfig {

    @Bean
    ProviderBehavior providerBehavior(
            @Value("${notify.provider.failure-rate:0.20}") double failureRate,
            @Value("${notify.provider.latency-min-ms:50}") int minLatencyMs,
            @Value("${notify.provider.latency-max-ms:200}") int maxLatencyMs,
            @Value("${notify.provider.rate-limit-per-minute:100}") int ratePerMinute) {
        return new ProviderBehavior(failureRate, minLatencyMs, maxLatencyMs, ratePerMinute, new Random());
    }
}
