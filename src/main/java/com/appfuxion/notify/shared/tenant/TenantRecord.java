package com.appfuxion.notify.shared.tenant;

import com.appfuxion.notify.campaign.rules.TenantQuota;
import com.appfuxion.notify.shared.domain.TenantId;
import java.time.ZoneId;

public record TenantRecord(TenantId id, String name, ZoneId timezone, boolean platformAdmin, TenantQuota quota) {
}
