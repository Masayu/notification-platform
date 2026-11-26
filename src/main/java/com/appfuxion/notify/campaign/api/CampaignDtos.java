package com.appfuxion.notify.campaign.api;

import com.appfuxion.notify.campaign.domain.Campaign;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class CampaignDtos {
    private CampaignDtos() {
    }

    public record CreateCampaignRequest(
            @NotBlank String tenantId,
            @NotBlank @Size(max = 200) String name,
            @NotBlank String channel,
            @NotBlank @Size(max = 5000) String template,
            Instant scheduleAt,
            Boolean transactional) {
    }

    public record CreatedResponse(UUID id, String status) {
    }

    public record CampaignSummary(UUID id, String tenantId, String name, String channel, String status,
                                  int totalRecipients, int sentCount, int failedCount, int skippedCount,
                                  int discardedCount, Instant scheduledAt, Instant createdAt) {
        public static CampaignSummary of(Campaign c) {
            return new CampaignSummary(c.getId(), c.getTenantId().value(), c.getName(), c.getChannel().name(),
                    c.getStatus().name(), c.getTotalRecipients(), c.getSentCount(), c.getFailedCount(),
                    c.getSkippedCount(), c.getDiscardedCount(), c.getScheduledAt(), c.getCreatedAt());
        }
    }

    public record CampaignDetail(CampaignSummary summary, String template, boolean transactional, boolean ingested,
                                 String failureReason, double deliveryRate, long retryQueueSize,
                                 Map<String, Long> errorBreakdown) {
        // Flatten the summary into the JSON body.
        @com.fasterxml.jackson.annotation.JsonUnwrapped
        public CampaignSummary summary() {
            return summary;
        }
    }

    public record PageResponse<T>(List<T> items, int page, int size, long totalElements, int totalPages) {
    }
}
