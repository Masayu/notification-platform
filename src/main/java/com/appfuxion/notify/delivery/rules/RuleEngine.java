package com.appfuxion.notify.delivery.rules;

import java.util.List;

/** Evaluates rules in order; the first decision that is not ALLOW wins. */
public class RuleEngine {

    private final List<Rule> rules;

    public RuleEngine(List<Rule> orderedRules) {
        this.rules = List.copyOf(orderedRules);
    }

    public RuleDecision evaluate(RuleContext context) {
        for (Rule rule : rules) {
            RuleDecision decision = rule.evaluate(context);
            if (decision.action() != Action.ALLOW) {
                return decision;
            }
        }
        return RuleDecision.allow();
    }
}
