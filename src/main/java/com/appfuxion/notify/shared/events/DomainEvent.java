package com.appfuxion.notify.shared.events;

import java.util.Map;

/** A fact that happened in one bounded context and that others may react to. */
public record DomainEvent(String tenantId, String aggregateId, String type, Map<String, Object> data) {
}
