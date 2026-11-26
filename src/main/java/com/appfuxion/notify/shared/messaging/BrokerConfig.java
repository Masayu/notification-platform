package com.appfuxion.notify.shared.messaging;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BrokerConfig {

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "notify.broker", havingValue = "memory", matchIfMissing = true)
    InMemoryBroker inMemoryBroker(@Value("${notify.broker.inmemory.auto-deliver:true}") boolean autoDeliver) {
        return new InMemoryBroker(autoDeliver);
    }
}
