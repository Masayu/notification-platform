package com.appfuxion.notify.campaign.ingest;

import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.TenantId;
import java.util.List;

/** Port implemented by the delivery context: turns recipient rows into notification jobs, idempotently. */
public interface JobIntake {

    /** Stores recipients and creates one job per recipient; rows already present are left untouched. */
    void write(IngestContext context, List<RecipientRow> rows);

    JobCounts counts(TenantId tenantId, CampaignId campaignId);
}
