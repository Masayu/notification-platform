package com.appfuxion.notify.delivery.app;

import com.appfuxion.notify.delivery.domain.NotificationJob;
import com.appfuxion.notify.shared.events.DomainEvent;
import com.appfuxion.notify.shared.events.EventTypes;
import com.appfuxion.notify.shared.events.OutboxService;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Publishes delivery facts through the transactional outbox (call inside the job's transaction). */
@Component
public class DeliveryEvents {

    private final OutboxService outbox;

    public DeliveryEvents(OutboxService outbox) {
        this.outbox = outbox;
    }

    public void notificationSent(NotificationJob job, String providerMessageId) {
        outbox.append(event(job, EventTypes.NOTIFICATION_SENT, Map.of("providerMessageId", providerMessageId)));
    }

    public void notificationFailed(NotificationJob job, String reason) {
        outbox.append(event(job, EventTypes.NOTIFICATION_FAILED, Map.of("reason", String.valueOf(reason))));
    }

    public void notificationSkipped(NotificationJob job, String status, String reason) {
        outbox.append(event(job, EventTypes.NOTIFICATION_SKIPPED,
                Map.of("status", status, "reason", String.valueOf(reason))));
    }

    private static DomainEvent event(NotificationJob job, String type, Map<String, Object> extra) {
        Map<String, Object> data = new HashMap<>(extra);
        data.put("notificationId", job.getId().toString());
        data.put("campaignId", job.getCampaignId().toString());
        data.put("tenantId", job.getTenantId().value());
        data.put("channel", job.getChannel().name());
        data.put("retryCount", job.getRetryCount());
        return new DomainEvent(job.getTenantId().value(), job.getId().toString(), type, data);
    }
}
