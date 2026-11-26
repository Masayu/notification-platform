package com.appfuxion.notify.delivery.domain;

public enum JobStatus {
    PENDING, PROCESSING, SENT, FAILED, SKIPPED, DISCARDED;

    public boolean isTerminal() {
        return this == SENT || this == FAILED || this == SKIPPED || this == DISCARDED;
    }
}
