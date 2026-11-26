package com.appfuxion.notify.delivery.rules;

import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.RecipientId;
import com.appfuxion.notify.shared.domain.TenantId;

public interface SuppressionLookup {
    /** True when the recipient opted out of the channel, via a global or a tenant-scoped entry. */
    boolean isSuppressed(TenantId tenantId, RecipientId recipientId, Channel channel);
}
