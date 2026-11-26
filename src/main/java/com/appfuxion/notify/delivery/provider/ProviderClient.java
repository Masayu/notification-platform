package com.appfuxion.notify.delivery.provider;

import com.appfuxion.notify.shared.domain.Channel;

/** Calls a notification provider. The idempotency key makes a repeated call safe. */
public interface ProviderClient {
    ProviderResult send(Channel channel, String idempotencyKey, String to, String content);
}
