package com.appfuxion.notify.delivery;

import com.appfuxion.notify.campaign.app.CampaignService;
import com.appfuxion.notify.campaign.app.CampaignService.CreateCommand;
import com.appfuxion.notify.campaign.app.CampaignStarter;
import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.delivery.app.Dispatcher;
import com.appfuxion.notify.delivery.provider.ProviderCircuitBreakers;
import com.appfuxion.notify.provider.ProviderBehavior;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import com.appfuxion.notify.shared.events.OutboxRelay;
import com.appfuxion.notify.shared.messaging.InMemoryBroker;
import com.appfuxion.notify.support.PostgresIntegrationTest;
import com.appfuxion.notify.support.TestTenants;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/** Drives the whole asynchronous pipeline deterministically, one step at a time. */
public abstract class PipelineSupport extends PostgresIntegrationTest {

    protected static final TenantId ACME = TenantId.of("acme");

    @Autowired
    protected CampaignService campaigns;
    @Autowired
    protected CampaignStarter starter;
    @Autowired
    protected Dispatcher dispatcher;
    @Autowired
    protected OutboxRelay relay;
    @Autowired
    protected InMemoryBroker broker;
    @Autowired
    protected ProviderBehavior providerBehavior;
    @Autowired
    protected ProviderCircuitBreakers circuitBreakers;

    @BeforeEach
    void seedTenants() {
        // Spring caches contexts across test classes, so put every shared mutable thing back to a known state.
        broker.reset();
        providerBehavior.configure(0, 0, 0, 1_000_000, new Random(11));
        for (Channel channel : Channel.values()) {
            circuitBreakers.forChannel(channel).reset();
        }
        TestTenants.seed(jdbc, "acme", "acme-key");
        TestTenants.seed(jdbc, "globex", "globex-key");
    }

    protected static String csvOf(int rows, String emailDomain) {
        StringBuilder sb = new StringBuilder("recipientId,email,phone\n");
        for (int i = 1; i <= rows; i++) {
            sb.append("r").append(i).append(",u").append(i).append("@").append(emailDomain).append(",+6012345").append(String.format("%04d", i)).append("\n");
        }
        return sb.toString();
    }

    protected Campaign create(Channel channel, String csv) throws IOException {
        return create(channel, csv, "Hello there", false);
    }

    protected Campaign create(Channel channel, String csv, String template, boolean transactional) throws IOException {
        return campaigns.create(new CreateCommand(ACME, "c-" + UUID.randomUUID(), channel, template, null, transactional, null),
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
    }

    /** Relay events, ingest, start due campaigns, dispatch and deliver, repeated until nothing moves. */
    protected void pump() {
        for (int round = 0; round < 6; round++) {
            relay.pollOnce(10_000);
            broker.deliverAll();
            starter.startDue();
            int dispatched = 0;
            for (Channel channel : Channel.values()) {
                dispatched += dispatcher.dispatchOnce(channel);
            }
            broker.deliverAll();
            relay.pollOnce(10_000);
            broker.deliverAll();
            if (dispatched == 0 && round > 0) {
                return;
            }
        }
    }

    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    protected String str(String sql, Object... args) {
        return jdbc.queryForObject(sql, String.class, args);
    }
}
