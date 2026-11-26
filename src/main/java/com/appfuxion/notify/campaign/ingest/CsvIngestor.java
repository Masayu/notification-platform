package com.appfuxion.notify.campaign.ingest;

import com.appfuxion.notify.campaign.app.CampaignEvents;
import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.campaign.domain.CampaignStatus;
import com.appfuxion.notify.campaign.infra.CampaignRepository;
import com.appfuxion.notify.campaign.infra.UploadStore;
import com.appfuxion.notify.delivery.domain.ContentHash;
import com.appfuxion.notify.shared.logging.MdcKeys;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Streams the stored CSV into recipients and notification jobs in chunks of 1000. Every write is
 * idempotent, so re-running after a crash or a redelivered message converges to the same state.
 */
@Component
public class CsvIngestor {

    private static final Logger log = LoggerFactory.getLogger(CsvIngestor.class);
    static final int CHUNK_SIZE = 1000;

    private final CampaignRepository campaigns;
    private final UploadStore uploads;
    private final JobIntake intake;
    private final CampaignEvents events;
    private final TransactionTemplate tx;
    private final Clock clock;

    public CsvIngestor(CampaignRepository campaigns, UploadStore uploads, JobIntake intake, CampaignEvents events,
                       TransactionTemplate tx, Clock clock) {
        this.campaigns = campaigns;
        this.uploads = uploads;
        this.intake = intake;
        this.events = events;
        this.tx = tx;
        this.clock = clock;
    }

    public void ingest(UUID campaignId, String tenantId) {
        Campaign campaign = campaigns.findOwned(campaignId, tenantId).orElse(null);
        if (campaign == null) {
            log.warn("Ignoring ingest request for unknown campaign {}", campaignId);
            return;
        }
        MDC.put(MdcKeys.TENANT_ID, tenantId);
        MDC.put(MdcKeys.CAMPAIGN_ID, campaignId.toString());
        try {
            IngestContext ctx = new IngestContext(campaign.getTenantId(), campaign.getCampaignId(),
                    campaign.getChannel(), ContentHash.of(campaign.getChannel(), campaign.getTemplate()),
                    clock.instant());
            streamRows(campaign, ctx);
            finish(campaign);
        } catch (IOException | RuntimeException e) {
            if (isRetriable(e)) {
                throw e instanceof RuntimeException re ? re : new IllegalStateException(e);
            }
            log.error("Ingest failed permanently: {}", e.toString());
            tx.executeWithoutResult(s -> campaigns.findOwnedForUpdate(campaignId, tenantId).ifPresent(c -> {
                c.fail("INGEST_FAILED: " + e.getMessage());
                campaigns.save(c);
            }));
        } finally {
            MDC.remove(MdcKeys.TENANT_ID);
            MDC.remove(MdcKeys.CAMPAIGN_ID);
        }
    }

    /** Database trouble is worth a redelivery; a broken file is not. */
    private static boolean isRetriable(Exception e) {
        return e instanceof org.springframework.dao.DataAccessException
                || e instanceof org.springframework.transaction.TransactionException;
    }

    private void streamRows(Campaign campaign, IngestContext ctx) throws IOException {
        CSVFormat format = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(true).setTrim(true).build();
        try (InputStream in = uploads.openForRead(campaign.getCampaignId());
             PushbackReader reader = new PushbackReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1)) {
            int first = reader.read();
            if (first != -1 && first != '﻿') {
                reader.unread(first);
            }
            List<RecipientRow> chunk = new ArrayList<>(CHUNK_SIZE);
            long rowNumber = 0;
            try (CSVParser parser = format.parse(reader)) {
                boolean header = true;
                for (CSVRecord record : parser) {
                    if (header) {
                        header = false;
                        continue;
                    }
                    rowNumber++;
                    chunk.add(new RecipientRow(rowNumber, col(record, 0), col(record, 1), col(record, 2),
                            col(record, 3)));
                    if (chunk.size() == CHUNK_SIZE) {
                        flush(ctx, chunk);
                    }
                }
            }
            flush(ctx, chunk);
        }
    }

    private void flush(IngestContext ctx, List<RecipientRow> chunk) {
        if (chunk.isEmpty()) {
            return;
        }
        List<RecipientRow> copy = List.copyOf(chunk);
        tx.executeWithoutResult(s -> intake.write(ctx, copy));
        chunk.clear();
    }

    private static String col(CSVRecord record, int i) {
        return i < record.size() ? record.get(i).trim() : "";
    }

    private void finish(Campaign snapshot) {
        tx.executeWithoutResult(s -> {
            Campaign c = campaigns.findOwnedForUpdate(snapshot.getId(), snapshot.getTenantId().value()).orElseThrow();
            JobCounts counts = intake.counts(c.getTenantId(), c.getCampaignId());
            Instant now = clock.instant();
            c.markIngested(counts.total());
            c.reconcileCounters(counts.sent(), counts.failed(), counts.skipped(), counts.discarded());
            c.start(now);
            if (c.getStatus() == CampaignStatus.RUNNING && c.allJobsTerminal()) {
                c.finish();
            }
            campaigns.save(c);
            events.campaignIngested(c, counts.total(), counts.invalid());
            log.info("Campaign ingested: {} recipients ({} invalid)", counts.total(), counts.invalid());
        });
    }
}
