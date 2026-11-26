package com.appfuxion.notify.delivery.rules;

/** Global Suppression List: opted-out recipients are SKIPPED (not FAILED). */
public class SuppressionRule implements Rule {

    private final SuppressionLookup lookup;

    public SuppressionRule(SuppressionLookup lookup) {
        this.lookup = lookup;
    }

    @Override
    public RuleDecision evaluate(RuleContext c) {
        return lookup.isSuppressed(c.tenantId(), c.recipientId(), c.channel())
                ? RuleDecision.skip("Recipient unsubscribed")
                : RuleDecision.allow();
    }
}
