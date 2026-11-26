package com.appfuxion.notify.delivery.app;

import com.appfuxion.notify.delivery.domain.RetryPolicy;
import com.appfuxion.notify.delivery.provider.ProviderCircuitBreakers;
import com.appfuxion.notify.delivery.ratelimit.Bucket4jChannelRateLimiter;
import com.appfuxion.notify.delivery.ratelimit.ChannelRateLimiter;
import com.appfuxion.notify.delivery.rules.DeduplicationRule;
import com.appfuxion.notify.delivery.rules.DndWindowRule;
import com.appfuxion.notify.delivery.rules.RecentSendLookup;
import com.appfuxion.notify.delivery.rules.RuleEngine;
import com.appfuxion.notify.delivery.rules.SuppressionLookup;
import com.appfuxion.notify.delivery.rules.SuppressionRule;
import com.appfuxion.notify.shared.domain.Channel;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(DeliveryProperties.class)
public class DeliveryConfig {

    @Bean
    RetryPolicy retryPolicy() {
        return RetryPolicy.defaults();
    }

    @Bean
    ProviderCircuitBreakers providerCircuitBreakers() {
        return new ProviderCircuitBreakers();
    }

    @Bean
    ChannelRateLimiter channelRateLimiter(DeliveryProperties props) {
        Map<Channel, Integer> limits = new EnumMap<>(Channel.class);
        for (Channel channel : Channel.values()) {
            limits.put(channel, props.getRateLimitPerMinute());
        }
        return Bucket4jChannelRateLimiter.systemClock(limits);
    }

    /** Order matters: opt-outs first, then duplicates, then quiet hours. */
    @Bean
    RuleEngine ruleEngine(SuppressionLookup suppressions, RecentSendLookup recentSends) {
        return new RuleEngine(List.of(new SuppressionRule(suppressions), new DeduplicationRule(recentSends),
                new DndWindowRule()));
    }
}
