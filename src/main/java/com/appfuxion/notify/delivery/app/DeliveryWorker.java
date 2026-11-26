package com.appfuxion.notify.delivery.app;

import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.messaging.Message;
import com.appfuxion.notify.shared.messaging.MessageBroker;
import com.appfuxion.notify.shared.messaging.Topology;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Consumes delivery batches and processes the jobs on virtual threads, a bounded number at a time. */
@Component
public class DeliveryWorker {

    private static final Logger log = LoggerFactory.getLogger(DeliveryWorker.class);

    private final MessageBroker broker;
    private final JobProcessor processor;
    private final ObjectMapper json;
    private final Semaphore permits;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public DeliveryWorker(MessageBroker broker, JobProcessor processor, ObjectMapper json, DeliveryProperties props) {
        this.broker = broker;
        this.processor = processor;
        this.json = json;
        this.permits = new Semaphore(Math.max(1, props.getParallelism()));
    }

    @PostConstruct
    void subscribe() {
        for (Channel channel : Channel.values()) {
            broker.subscribe(Topology.deliveryQueue(channel), this::handle);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }

    void handle(Message message) {
        List<UUID> ids = parse(message);
        List<Future<?>> running = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            permits.acquireUninterruptibly();
            running.add(executor.submit(() -> {
                try {
                    processor.process(id);
                } catch (RuntimeException e) {
                    // The lease expires and the dispatcher offers the job again; the provider call is idempotent.
                    log.error("Job {} failed unexpectedly and will be re-offered after its lease: {}", id, e.toString());
                } finally {
                    permits.release();
                }
            }));
        }
        for (Future<?> f : running) {
            try {
                f.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (java.util.concurrent.ExecutionException e) {
                log.error("Unexpected worker error", e);
            }
        }
    }

    private List<UUID> parse(Message message) {
        try {
            JsonNode body = json.readTree(message.payloadJson());
            List<UUID> ids = new ArrayList<>();
            body.get("jobIds").forEach(n -> ids.add(UUID.fromString(n.asText())));
            return ids;
        } catch (IOException e) {
            throw new IllegalArgumentException("Unreadable delivery batch", e);
        }
    }
}
