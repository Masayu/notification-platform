package com.appfuxion.notify.delivery.provider;

import com.appfuxion.notify.provider.ProviderSimulator;
import com.appfuxion.notify.provider.ProviderSimulator.Result;
import com.appfuxion.notify.shared.domain.Channel;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Calls the simulator directly, without HTTP. Used by tests that run without a web server. */
@Component
@ConditionalOnProperty(name = "notify.provider.mode", havingValue = "in-process")
public class InProcessProviderClient implements ProviderClient {

    private final ProviderSimulator simulator;

    public InProcessProviderClient(ProviderSimulator simulator) {
        this.simulator = simulator;
    }

    @Override
    public ProviderResult send(Channel channel, String idempotencyKey, String to, String content) {
        Result result = simulator.send(channel.name().toLowerCase(),
                new ProviderSimulator.SendRequest(idempotencyKey, to, content));
        return switch (result.status()) {
            case OK -> ProviderResult.success(result.providerMessageId());
            case RATE_LIMITED -> ProviderResult.rateLimited();
            case UNAVAILABLE -> ProviderResult.failure("HTTP_503");
        };
    }
}
