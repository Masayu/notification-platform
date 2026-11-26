package com.appfuxion.notify.shared.domain;

/** Thrown when a value object is constructed from invalid input. */
public class InvalidValueException extends RuntimeException {
    public InvalidValueException(String message) {
        super(message);
    }
}
