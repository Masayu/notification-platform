package com.appfuxion.notify.campaign.ingest;

import com.appfuxion.notify.shared.messaging.Message;
import com.appfuxion.notify.shared.messaging.MessageBroker;
import com.appfuxion.notify.shared.messaging.Topology;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/** Reacts to CampaignCreated by ingesting the uploaded CSV. */
@Component
public class IngestConsumer {

    private final MessageBroker broker;
    private final CsvIngestor ingestor;
    private final ObjectMapper json;

    public IngestConsumer(MessageBroker broker, CsvIngestor ingestor, ObjectMapper json) {
        this.broker = broker;
        this.ingestor = ingestor;
        this.json = json;
    }

    @PostConstruct
    void subscribe() {
        broker.subscribe(Topology.Q_INGEST, this::handle);
    }

    void handle(Message message) {
        String correlation = message.headers().get("correlationId");
        if (correlation != null) {
            MDC.put("correlationId", correlation);
        }
        try {
            JsonNode body = json.readTree(message.payloadJson());
            ingestor.ingest(UUID.fromString(body.get("campaignId").asText()), body.get("tenantId").asText());
        } catch (IOException e) {
            throw new IllegalArgumentException("Unreadable CampaignCreated payload", e);
        } finally {
            MDC.remove("correlationId");
        }
    }
}
