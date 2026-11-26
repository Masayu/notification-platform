package com.appfuxion.notify.campaign.app;

import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.campaign.domain.CampaignStatus;
import com.appfuxion.notify.campaign.infra.CampaignRepository;
import com.appfuxion.notify.campaign.infra.CampaignSpecs;
import com.appfuxion.notify.campaign.infra.UploadStore;
import com.appfuxion.notify.campaign.rules.CreditCheckRule;
import com.appfuxion.notify.campaign.streaming.CsvStreamScanner;
import com.appfuxion.notify.campaign.streaming.ScanResult;
import com.appfuxion.notify.delivery.rules.Action;
import com.appfuxion.notify.delivery.rules.RuleDecision;
import com.appfuxion.notify.shared.domain.CampaignId;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import com.appfuxion.notify.shared.tenant.TenantRecord;
import com.appfuxion.notify.shared.tenant.TenantRepository;
import com.appfuxion.notify.shared.web.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CampaignService {

    private static final Logger log = LoggerFactory.getLogger(CampaignService.class);

    public record CreateCommand(TenantId tenantId, String name, Channel channel, String template,
                                Instant scheduleAt, boolean transactional, String idempotencyKey) {
    }

    private final CampaignRepository campaigns;
    private final TenantRepository tenants;
    private final UploadStore uploads;
    private final CsvStreamScanner scanner;
    private final CampaignJobStats jobStats;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final CreditCheckRule creditCheck = new CreditCheckRule();
    private final CampaignEvents events;

    public CampaignService(CampaignRepository campaigns, TenantRepository tenants, UploadStore uploads,
                           CsvStreamScanner scanner, CampaignJobStats jobStats, TransactionTemplate tx,
                           Clock clock, CampaignEvents events) {
        this.campaigns = campaigns;
        this.tenants = tenants;
        this.uploads = uploads;
        this.scanner = scanner;
        this.jobStats = jobStats;
        this.tx = tx;
        this.clock = clock;
        this.events = events;
    }

    /** Streams the upload to disk while validating it, checks the tenant's quota, then records the campaign. */
    public Campaign create(CreateCommand cmd, InputStream csv) throws IOException {
        if (cmd.idempotencyKey() != null) {
            Optional<Campaign> existing = campaigns.findByIdempotencyKey(cmd.tenantId().value(), cmd.idempotencyKey());
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        CampaignId id = CampaignId.newId();
        ScanResult scan;
        try (OutputStream out = uploads.openForWrite(id)) {
            scan = scanner.scan(csv, out);
        } catch (RuntimeException | IOException e) {
            uploads.delete(id);
            throw e;
        }
        if (scan.rowCount() == 0) {
            uploads.delete(id);
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "EMPTY_CSV", "CSV has a header but no recipients");
        }
        try {
            return tx.execute(status -> register(id, cmd, scan.rowCount()));
        } catch (DataIntegrityViolationException e) {
            uploads.delete(id);
            if (cmd.idempotencyKey() != null) {
                return campaigns.findByIdempotencyKey(cmd.tenantId().value(), cmd.idempotencyKey()).orElseThrow(() -> e);
            }
            throw e;
        } catch (RuntimeException e) {
            uploads.delete(id);
            throw e;
        }
    }

    private Campaign register(CampaignId id, CreateCommand cmd, int rows) {
        TenantRecord tenant = tenants.findForUpdate(cmd.tenantId())
                .orElseThrow(() -> ApiException.notFound("Tenant"));
        RuleDecision decision = creditCheck.evaluate(tenant.quota(), rows);
        if (decision.action() == Action.REJECT) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "QUOTA_EXCEEDED", decision.reason());
        }
        Instant now = clock.instant();
        Campaign campaign = Campaign.create(cmd.tenantId(), cmd.name(), cmd.channel(), cmd.template(),
                cmd.scheduleAt(), cmd.transactional(), cmd.idempotencyKey(), now);
        campaign.attachUpload(id.value() + ".csv");
        campaign = campaigns.saveAndFlush(withId(campaign, id));
        tenants.addUsage(cmd.tenantId(), 1, rows);
        events.campaignCreated(campaign, rows);
        log.info("Campaign accepted: {} recipients", rows);
        return campaign;
    }

    /** The upload file is named by the id chosen before the row exists, so the aggregate must use that id. */
    private static Campaign withId(Campaign campaign, CampaignId id) {
        campaign.assignId(id.value());
        return campaign;
    }

    public Page<Campaign> list(TenantId tenantId, CampaignStatus status, Channel channel, String q, int page, int size) {
        int boundedSize = Math.min(Math.max(size, 1), 100);
        return campaigns.findAll(CampaignSpecs.search(tenantId.value(), status, channel, q),
                PageRequest.of(Math.max(page, 0), boundedSize, Sort.by(Sort.Direction.DESC, "createdAt")));
    }

    public Campaign get(TenantId tenantId, UUID id) {
        return campaigns.findOwned(id, tenantId.value()).orElseThrow(() -> ApiException.notFound("Campaign"));
    }

    public CampaignJobStats stats() {
        return jobStats;
    }
}
