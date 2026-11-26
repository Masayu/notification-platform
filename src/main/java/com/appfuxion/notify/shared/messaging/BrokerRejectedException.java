package com.appfuxion.notify.shared.messaging;

/** The broker refused a publish (bounded queue full, or no publisher confirm). Callers must back off. */
public class BrokerRejectedException extends RuntimeException {
    public BrokerRejectedException(String message) {
        super(message);
    }

    public BrokerRejectedException(String message, Throwable cause) {
        super(message, cause);
    }
}
