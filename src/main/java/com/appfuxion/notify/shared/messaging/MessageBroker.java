package com.appfuxion.notify.shared.messaging;

import java.util.function.Consumer;

/** The messaging port. Implemented in memory (tests, local runs) and with RabbitMQ (production). */
public interface MessageBroker {

    /** Routes the message by key to every bound queue; throws BrokerRejectedException when a queue is full. */
    void publish(String routingKey, Message message);

    /** Registers the handler for a queue. A handler that throws gets the message redelivered. */
    void subscribe(String queue, Consumer<Message> handler);

    /** Number of messages waiting in the queue; drives back-pressure decisions. */
    int depth(String queue);
}
