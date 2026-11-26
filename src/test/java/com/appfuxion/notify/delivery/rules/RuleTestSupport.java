package com.appfuxion.notify.delivery.rules;

import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.RecipientId;
import com.appfuxion.notify.shared.domain.TenantId;
import java.time.Instant;
import java.time.ZoneId;

final class RuleTestSupport {
    private RuleTestSupport() {
    }

    static RuleContext ctx(Channel channel, String zone, boolean transactional, Instant now) {
        return new RuleContext(channel, RecipientId.of("r1"), ZoneId.of(zone), transactional, "hash",
                TenantId.of("acme"), CampaignId.newId(), now);
    }
}
