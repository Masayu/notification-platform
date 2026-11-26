package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.delivery.domain.JobStatus;
import com.appfuxion.notify.shared.domain.TenantId;
import java.util.Map;
import java.util.UUID;

/**
 * Port the delivery context calls to report job outcomes. Outcomes are reported per batch, not per job:
 * updating the campaign row for every job made all workers queue on that one row lock (measured in the
 * load test), so a worker counts a batch's outcomes and applies them in a single update.
 */
public interface CampaignOutcomes {

    /** Adds the terminal outcomes of a batch to the campaign's counters and completes it when nothing is left. */
    void recordBatch(TenantId tenantId, UUID campaignId, Map<JobStatus, Integer> terminalOutcomes);

    /**
     * Safety net: completes RUNNING campaigns that have no outstanding job, recomputing their counters from the
     * job table. Covers a worker that died after its jobs committed but before it reported them.
     */
    void sweepCompleted();
}
