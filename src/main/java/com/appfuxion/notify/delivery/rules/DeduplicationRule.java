package com.appfuxion.notify.delivery.rules;

import java.time.Duration;

/** The exact same message to the same recipient within five minutes is DISCARDED. */
public class DeduplicationRule implements Rule {

    public static final Duration WINDOW = Duration.ofMinutes(5);

    private final RecentSendLookup lookup;

    public DeduplicationRule(RecentSendLookup lookup) {
        this.lookup = lookup;
    }

    @Override
    public RuleDecision evaluate(RuleContext c) {
        return lookup.sentWithin(c.tenantId(), c.recipientId(), c.channel(), c.contentHash(), WINDOW, c.now())
                ? RuleDecision.discard("Exact message sent in last 5 mins")
                : RuleDecision.allow();
    }
}
