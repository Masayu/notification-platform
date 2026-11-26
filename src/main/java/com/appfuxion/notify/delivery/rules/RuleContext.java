package com.appfuxion.notify.delivery.rules;

import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.RecipientId;
import com.appfuxion.notify.shared.domain.TenantId;
import java.time.Instant;
import java.time.ZoneId;

/** Everything a rule may look at when deciding what to do with one notification. */
public record RuleContext(Channel channel, RecipientId recipientId, ZoneId recipientZone, boolean transactional,
                          String contentHash, TenantId tenantId, CampaignId campaignId, Instant now) {
}
