package com.appfuxion.notify.shared.messaging;

import com.appfuxion.notify.shared.domain.Channel;
import java.util.List;

/** Queue names and bindings, shared by the in-memory and RabbitMQ brokers. */
public final class Topology {
    public static final String EXCHANGE = "notify.events";

    public static final String Q_INGEST = "campaign.ingest";
    public static final String Q_EVENTS = "events.audit";
    public static final String Q_DELIVERY_EMAIL = "delivery.email";
    public static final String Q_DELIVERY_SMS = "delivery.sms";
    public static final String Q_DELIVERY_PUSH = "delivery.push";

    public record Binding(String queue, String pattern) {
    }

    public static final List<Binding> BINDINGS = List.of(
            new Binding(Q_INGEST, "campaign.created"),
            new Binding(Q_EVENTS, "campaign.*"),
            new Binding(Q_EVENTS, "notification.*"),
            new Binding(Q_DELIVERY_EMAIL, "delivery.email"),
            new Binding(Q_DELIVERY_SMS, "delivery.sms"),
            new Binding(Q_DELIVERY_PUSH, "delivery.push"));

    private Topology() {
    }

    public static String deliveryQueue(Channel channel) {
        return switch (channel) {
            case EMAIL -> Q_DELIVERY_EMAIL;
            case SMS -> Q_DELIVERY_SMS;
            case PUSH -> Q_DELIVERY_PUSH;
        };
    }

    public static String deliveryRoutingKey(Channel channel) {
        return "delivery." + channel.name().toLowerCase();
    }

    /** AMQP-style match where '*' stands for exactly one word. */
    public static boolean matches(String pattern, String routingKey) {
        String[] p = pattern.split("\\.");
        String[] k = routingKey.split("\\.");
        if (p.length != k.length) {
            return false;
        }
        for (int i = 0; i < p.length; i++) {
            if (!p[i].equals("*") && !p[i].equals(k[i])) {
                return false;
            }
        }
        return true;
    }
}
