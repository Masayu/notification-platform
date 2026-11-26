package com.appfuxion.notify.campaign.ingest;

public record JobCounts(int total, int sent, int failed, int skipped, int discarded, int invalid) {
}
