package com.appfuxion.notify.campaign.api;

import com.appfuxion.notify.campaign.api.CampaignDtos.CampaignDetail;
import com.appfuxion.notify.campaign.api.CampaignDtos.CampaignSummary;
import com.appfuxion.notify.campaign.api.CampaignDtos.CreateCampaignRequest;
import com.appfuxion.notify.campaign.api.CampaignDtos.CreatedResponse;
import com.appfuxion.notify.campaign.api.CampaignDtos.PageResponse;
import com.appfuxion.notify.campaign.app.CampaignService;
import com.appfuxion.notify.campaign.app.RetryFailuresService;
import com.appfuxion.notify.campaign.app.CampaignService.CreateCommand;
import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.campaign.domain.CampaignStatus;
import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import com.appfuxion.notify.shared.security.TenantContext;
import com.appfuxion.notify.shared.web.ApiException;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/campaigns")
public class CampaignController {

    private final CampaignService service;
    private final RetryFailuresService retryFailures;

    public CampaignController(CampaignService service, RetryFailuresService retryFailures) {
        this.service = service;
        this.retryFailures = retryFailures;
    }

    @PostMapping("/{id}/retry-failures")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public java.util.Map<String, Object> retryFailures(@PathVariable UUID id) {
        int retried = retryFailures.retryFailures(TenantContext.current(), id);
        return java.util.Map.of("campaignId", id, "retried", retried);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CreatedResponse create(@RequestPart("metadata") @Valid CreateCampaignRequest request,
                                  @RequestPart("file") MultipartFile file,
                                  @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey)
            throws IOException {
        TenantId tenant = TenantContext.current();
        if (!tenant.value().equals(request.tenantId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "TENANT_MISMATCH",
                    "tenantId does not match the tenant of the API key");
        }
        CreateCommand cmd = new CreateCommand(tenant, request.name().trim(), Channel.parse(request.channel()),
                request.template(), request.scheduleAt(), Boolean.TRUE.equals(request.transactional()),
                idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim());
        try (InputStream in = file.getInputStream()) {
            Campaign campaign = service.create(cmd, in);
            return new CreatedResponse(campaign.getId(), campaign.getStatus().name());
        }
    }

    @GetMapping
    public PageResponse<CampaignSummary> list(@RequestParam(required = false) String status,
                                              @RequestParam(required = false) String channel,
                                              @RequestParam(required = false) String q,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        CampaignStatus statusFilter = status == null || status.isBlank() ? null : parseStatus(status);
        Channel channelFilter = channel == null || channel.isBlank() ? null : Channel.parse(channel);
        Page<Campaign> result = service.list(TenantContext.current(), statusFilter, channelFilter, q, page, size);
        return new PageResponse<>(result.map(CampaignSummary::of).getContent(), result.getNumber(),
                result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    @GetMapping("/{id}")
    public CampaignDetail get(@PathVariable UUID id) {
        TenantId tenant = TenantContext.current();
        Campaign c = service.get(tenant, id);
        double rate = c.getTotalRecipients() == 0 ? 0.0 : (double) c.getSentCount() / c.getTotalRecipients();
        return new CampaignDetail(CampaignSummary.of(c), c.getTemplate(), c.isTransactional(), c.isIngested(),
                c.getFailureReason(), rate, service.stats().retryQueueSize(tenant, c.getCampaignId()),
                service.stats().errorBreakdown(tenant, c.getCampaignId()));
    }

    private static CampaignStatus parseStatus(String raw) {
        try {
            return CampaignStatus.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VALUE", "Unknown status '" + raw + "'");
        }
    }
}
