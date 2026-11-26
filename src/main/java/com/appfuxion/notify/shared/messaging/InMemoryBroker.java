package com.appfuxion.notify.shared.messaging;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * In-process broker with the same routing and bounded-queue semantics as the RabbitMQ topology.
 * With autoDeliver a virtual thread per queue pushes messages to the handler; without it, tests
 * call deliverAll() so every step is deterministic.
 */
public class InMemoryBroker implements MessageBroker {

    private static final Logger log = LoggerFactory.getLogger(InMemoryBroker.class);
    private static final int MAX_DELIVERY_ATTEMPTS = 3;

    private record Envelope(Message message, int attempt) {
    }

    private final Map<String, LinkedBlockingDeque<Envelope>> queues = new ConcurrentHashMap<>();
    private final Map<String, Integer> maxLength = new ConcurrentHashMap<>();
    private final Map<String, Consumer<Message>> handlers = new ConcurrentHashMap<>();
    private final Map<String, Message> lastDelivered = new ConcurrentHashMap<>();
    private final boolean autoDeliver;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean running = true;

    public InMemoryBroker(boolean autoDeliver) {
        this.autoDeliver = autoDeliver;
        for (Topology.Binding b : Topology.BINDINGS) {
            queues.computeIfAbsent(b.queue(), q -> new LinkedBlockingDeque<>());
        }
    }

    @Override
    public void publish(String routingKey, Message message) {
        List<String> targets = new ArrayList<>();
        for (Topology.Binding b : Topology.BINDINGS) {
            if (Topology.matches(b.pattern(), routingKey) && !targets.contains(b.queue())) {
                targets.add(b.queue());
            }
        }
        for (String queue : targets) {
            LinkedBlockingDeque<Envelope> q = queues.get(queue);
            Integer limit = maxLength.get(queue);
            if (limit != null && q.size() >= limit) {
                throw new BrokerRejectedException("Queue " + queue + " is full (" + limit + ")");
            }
            q.addLast(new Envelope(message, 1));
        }
    }

    @Override
    public void subscribe(String queue, Consumer<Message> handler) {
        handlers.put(queue, handler);
        if (autoDeliver) {
            workers.submit(() -> pump(queue));
        }
    }

    @Override
    public int depth(String queue) {
        LinkedBlockingDeque<Envelope> q = queues.get(queue);
        return q == null ? 0 : q.size();
    }

    private void pump(String queue) {
        LinkedBlockingDeque<Envelope> q = queues.get(queue);
        while (running) {
            try {
                Envelope e = q.pollFirst(100, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (e != null) {
                    deliver(queue, e);
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void deliver(String queue, Envelope e) {
        Consumer<Message> handler = handlers.get(queue);
        if (handler == null) {
            queues.get(queue).addFirst(e);
            return;
        }
        try {
            handler.accept(e.message());
            lastDelivered.put(queue, e.message());
        } catch (RuntimeException ex) {
            if (e.attempt() < MAX_DELIVERY_ATTEMPTS) {
                log.warn("Handler for {} failed (attempt {}), redelivering: {}", queue, e.attempt(), ex.toString());
                queues.get(queue).addFirst(new Envelope(e.message(), e.attempt() + 1));
            } else {
                log.error("Dropping message {} from {} after {} attempts", e.message().id(), queue, e.attempt(), ex);
            }
        }
    }

    // ---- test and operations hooks ----

    /** Delivers everything currently queued (and anything it triggers) to the subscribed handlers. */
    public void deliverAll() {
        boolean progressed = true;
        while (progressed) {
            progressed = false;
            for (var entry : queues.entrySet()) {
                if (!handlers.containsKey(entry.getKey())) {
                    continue;
                }
                Envelope e;
                while ((e = entry.getValue().pollFirst()) != null) {
                    deliver(entry.getKey(), e);
                    progressed = true;
                }
            }
        }
    }

    /** Removes and returns the waiting messages without delivering them (test inspection). */
    public List<Message> drain(String queue) {
        List<Message> out = new ArrayList<>();
        Envelope e;
        while ((e = queues.get(queue).pollFirst()) != null) {
            out.add(e.message());
        }
        return out;
    }

    public void setMaxLength(String queue, int max) {
        maxLength.put(queue, max);
    }

    /** Simulates the broker delivering the last message a second time. */
    public void redeliverLast(String queue) {
        Message m = lastDelivered.get(queue);
        if (m != null) {
            queues.get(queue).addLast(new Envelope(m, 1));
        }
    }

    public void reset() {
        queues.values().forEach(LinkedBlockingDeque::clear);
        maxLength.clear();
        lastDelivered.clear();
    }

    public void shutdown() {
        running = false;
        workers.shutdownNow();
    }
}
