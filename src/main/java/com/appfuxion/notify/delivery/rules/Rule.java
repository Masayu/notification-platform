package com.appfuxion.notify.delivery.rules;

@FunctionalInterface
public interface Rule {
    RuleDecision evaluate(RuleContext context);
}
