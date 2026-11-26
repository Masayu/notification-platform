package com.appfuxion.notify.shared.messaging.rabbit;

import com.appfuxion.notify.shared.messaging.Topology;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the exchange, durable queues, bindings and a dead-letter queue per queue. The delivery queues are
 * bounded: when they hold x-max-length messages the broker refuses further publishes (reject-publish), which
 * the publisher sees as a nack. That is the broker-level layer of back-pressure.
 */
@Configuration
@ConditionalOnProperty(name = "notify.broker", havingValue = "rabbit")
public class RabbitTopology {

    public static final String DEAD_LETTER_SUFFIX = ".dlq";

    @Bean
    Declarables notifyTopology(@Value("${notify.rabbit.delivery-queue-max-length:100}") int deliveryMaxLength) {
        TopicExchange exchange = new TopicExchange(Topology.EXCHANGE, true, false);
        List<Declarable> all = new ArrayList<>();
        all.add(exchange);
        for (String name : List.of(Topology.Q_INGEST, Topology.Q_EVENTS, Topology.Q_DELIVERY_EMAIL,
                Topology.Q_DELIVERY_SMS, Topology.Q_DELIVERY_PUSH)) {
            QueueBuilder builder = QueueBuilder.durable(name)
                    .withArguments(Map.of("x-dead-letter-exchange", "", "x-dead-letter-routing-key", name + DEAD_LETTER_SUFFIX));
            if (name.startsWith("delivery.")) {
                builder.maxLength(deliveryMaxLength).overflow(QueueBuilder.Overflow.rejectPublish);
            }
            all.add(builder.build());
            all.add(QueueBuilder.durable(name + DEAD_LETTER_SUFFIX).build());
        }
        for (Topology.Binding b : Topology.BINDINGS) {
            Binding binding = BindingBuilder.bind(new Queue(b.queue())).to(exchange).with(b.pattern());
            all.add(binding);
        }
        return new Declarables(all);
    }
}
