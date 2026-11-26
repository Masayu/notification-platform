package com.appfuxion.notify.delivery.rules;

import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.RecipientId;
import com.appfuxion.notify.shared.domain.TenantId;
import java.time.Duration;
import java.time.Instant;

public interface RecentSendLookup {
    boolean sentWithin(TenantId tenantId, RecipientId recipientId, Channel channel, String contentHash,
                       Duration window, Instant now);
}
