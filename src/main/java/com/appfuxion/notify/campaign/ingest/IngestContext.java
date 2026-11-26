package com.appfuxion.notify.campaign.ingest;

import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import java.time.Instant;

public record IngestContext(TenantId tenantId, CampaignId campaignId, Channel channel, String contentHash,
                            Instant now) {
}
