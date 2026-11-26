package com.appfuxion.notify.delivery.domain;

import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.security.ApiKeys;

/** Identity of a message's content, used by the 5-minute deduplication rule. */
public final class ContentHash {
    private ContentHash() {
    }

    public static String of(Channel channel, String renderedMessage) {
        return ApiKeys.hash(channel.name() + "\n" + renderedMessage);
    }
}
