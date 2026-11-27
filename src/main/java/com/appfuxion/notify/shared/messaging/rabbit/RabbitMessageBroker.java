package com.appfuxion.notify.shared.messaging.rabbit;

import com.appfuxion.notify.shared.messaging.BrokerRejectedException;
import com.appfuxion.notify.shared.messaging.Message;
import com.appfuxion.notify.shared.messaging.MessageBroker;
import com.appfuxion.notify.shared.messaging.Topology;
import com.rabbitmq.client.Channel;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * RabbitMQ implementation of the messaging port.
 * Publishing waits for the broker's publisher confirm; a nack (for example reject-publish on a full queue) or
 * a missing confirm becomes BrokerRejectedException. Consuming uses manual acks with prefetch 1: the message is
 * acknowledged only after the handler returns. A failing handler gets the message requeued once; if it fails
 * again the message goes to the queue's dead-letter queue. Delivery handlers are idempotent, and the
 * jobs of a dead-lettered batch are picked up again by the dispatcher once their lease expires.
 */
@Component
@ConditionalOnProperty(name = "notify.broker", havingValue = "rabbit")
public class RabbitMessageBroker implements MessageBroker {

    private static final Logger log = LoggerFactory.getLogger(RabbitMessageBroker.class);
    private static final long CONFIRM_TIMEOUT_MS = 5_000;

    private final ConnectionFactory connectionFactory;
    private final RabbitTemplate template;
    private final AmqpAdmin admin;  // Boot registers it as AmqpAdmin, so injecting RabbitAdmin finds no bean
    private final List<SimpleMessageListenerContainer> containers = new ArrayList<>();

    public RabbitMessageBroker(ConnectionFactory connectionFactory, RabbitTemplate template, AmqpAdmin admin) {
        this.connectionFactory = connectionFactory;
        this.template = template;
        this.admin = admin;
    }

    @Override
    public void publish(String routingKey, Message message) {
        MessageProperties props = new MessageProperties();
        props.setMessageId(message.id());
        props.setType(message.type());
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        message.headers().forEach(props::setHeader);
        org.springframework.amqp.core.Message amqp =
                MessageBuilder.withBody(message.payloadJson().getBytes(StandardCharsets.UTF_8))
                        .andProperties(props).build();
        try {
            template.invoke(t -> {
                t.send(Topology.EXCHANGE, routingKey, amqp);
                t.waitForConfirmsOrDie(CONFIRM_TIMEOUT_MS);
                return null;
            });
        } catch (AmqpException | IllegalStateException e) {
            throw new BrokerRejectedException("Broker did not confirm " + routingKey + ": " + e.getMessage(), e);
        }
    }

    @Override
    public void subscribe(String queue, Consumer<Message> handler) {
        SimpleMessageListenerContainer container = new SimpleMessageListenerContainer(connectionFactory);
        container.setQueueNames(queue);
        container.setPrefetchCount(1);
        container.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        container.setMissingQueuesFatal(false);
        container.setMessageListener((ChannelAwareMessageListener) (amqp, channel) -> onMessage(handler, amqp, channel));
        container.start();
        containers.add(container);
    }

    private void onMessage(Consumer<Message> handler, org.springframework.amqp.core.Message amqp, Channel channel)
            throws java.io.IOException {
        long tag = amqp.getMessageProperties().getDeliveryTag();
        try {
            handler.accept(toMessage(amqp));
            channel.basicAck(tag, false);
        } catch (RuntimeException e) {
            boolean firstFailure = !amqp.getMessageProperties().isRedelivered();
            log.warn("Handler failed for message {} ({}); {}", amqp.getMessageProperties().getMessageId(), e.toString(),
                    firstFailure ? "requeueing once" : "dead-lettering");
            channel.basicNack(tag, false, firstFailure);
        }
    }

    private static Message toMessage(org.springframework.amqp.core.Message amqp) {
        MessageProperties p = amqp.getMessageProperties();
        Map<String, String> headers = new HashMap<>();
        p.getHeaders().forEach((k, v) -> headers.put(k, String.valueOf(v)));
        return new Message(p.getMessageId(), p.getType(), new String(amqp.getBody(), StandardCharsets.UTF_8), headers);
    }

    @Override
    public int depth(String queue) {
        Properties properties = admin.getQueueProperties(queue);
        if (properties == null) {
            return 0;
        }
        Object count = properties.get(RabbitAdmin.QUEUE_MESSAGE_COUNT);
        return count instanceof Number n ? n.intValue() : 0;
    }

    @PreDestroy
    void stop() {
        containers.forEach(SimpleMessageListenerContainer::stop);
    }
}
