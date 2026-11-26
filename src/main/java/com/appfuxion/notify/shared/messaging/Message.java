package com.appfuxion.notify.shared.messaging;

import java.util.Map;

/** A broker message. The id lets consumers de-duplicate at-least-once deliveries. */
public record Message(String id, String type, String payloadJson, Map<String, String> headers) {
}
