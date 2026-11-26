package com.appfuxion.notify.delivery.rules;

import java.time.Instant;

public record RuleDecision(Action action, String reason, Instant delayUntil) {

    private static final RuleDecision ALLOW = new RuleDecision(Action.ALLOW, null, null);

    public static RuleDecision allow() {
        return ALLOW;
    }

    public static RuleDecision skip(String reason) {
        return new RuleDecision(Action.SKIP, reason, null);
    }

    public static RuleDecision delay(Instant until, String reason) {
        return new RuleDecision(Action.DELAY, reason, until);
    }

    public static RuleDecision reject(String reason) {
        return new RuleDecision(Action.REJECT, reason, null);
    }

    public static RuleDecision discard(String reason) {
        return new RuleDecision(Action.DISCARD, reason, null);
    }
}
