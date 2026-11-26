package com.appfuxion.notify.delivery.rules;

import static com.appfuxion.notify.delivery.rules.RuleTestSupport.ctx;
import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.shared.domain.Channel;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

class DndWindowRuleTest {

    private static final String KL = "Asia/Kuala_Lumpur";
    private final DndWindowRule rule = new DndWindowRule();

    private static Instant at(String zone, String localDateTime) {
        return ZonedDateTime.of(java.time.LocalDateTime.parse(localDateTime), ZoneId.of(zone)).toInstant();
    }

    @Test
    void allowsSmsJustBeforeTenPm() {
        assertThat(rule.evaluate(ctx(Channel.SMS, KL, false, at(KL, "2026-11-26T21:59:59"))).action())
                .isEqualTo(Action.ALLOW);
    }

    @Test
    void delaysSmsAtTenPmUntilNextMorningEight() {
        RuleDecision d = rule.evaluate(ctx(Channel.SMS, KL, false, at(KL, "2026-11-26T22:00:00")));
        assertThat(d.action()).isEqualTo(Action.DELAY);
        assertThat(d.delayUntil()).isEqualTo(at(KL, "2026-11-27T08:00:00"));
    }

    @Test
    void delaysPushJustBeforeEightUntilEightSameDay() {
        RuleDecision d = rule.evaluate(ctx(Channel.PUSH, KL, false, at(KL, "2026-11-26T07:59:59")));
        assertThat(d.action()).isEqualTo(Action.DELAY);
        assertThat(d.delayUntil()).isEqualTo(at(KL, "2026-11-26T08:00:00"));
    }

    @Test
    void allowsAtExactlyEightAm() {
        assertThat(rule.evaluate(ctx(Channel.SMS, KL, false, at(KL, "2026-11-26T08:00:00"))).action())
                .isEqualTo(Action.ALLOW);
    }

    @Test
    void emailIsNeverDelayed() {
        assertThat(rule.evaluate(ctx(Channel.EMAIL, KL, false, at(KL, "2026-11-26T23:00:00"))).action())
                .isEqualTo(Action.ALLOW);
    }

    @Test
    void transactionalSmsIsExempt() {
        assertThat(rule.evaluate(ctx(Channel.SMS, KL, true, at(KL, "2026-11-26T23:00:00"))).action())
                .isEqualTo(Action.ALLOW);
    }

    @Test
    void usesRecipientLocalTimeNotServerTime() {
        // 23:00 in Kuala Lumpur is 10:00 in New York: fine there, delayed in KL.
        Instant instant = at(KL, "2026-11-26T23:00:00");
        assertThat(rule.evaluate(ctx(Channel.SMS, "America/New_York", false, instant)).action())
                .isEqualTo(Action.ALLOW);
        assertThat(rule.evaluate(ctx(Channel.SMS, KL, false, instant)).action()).isEqualTo(Action.DELAY);
    }

    @Test
    void delayAcrossDstEndLandsOnEightLocalNotFixedOffset() {
        // US DST ended on 2026-11-01. 23:30 EDT on Oct 31 must resume at 08:00 EST (13:00Z) on Nov 1.
        Instant now = Instant.parse("2026-11-01T03:30:00Z");
        RuleDecision d = rule.evaluate(ctx(Channel.SMS, "America/New_York", false, now));
        assertThat(d.action()).isEqualTo(Action.DELAY);
        assertThat(d.delayUntil()).isEqualTo(Instant.parse("2026-11-01T13:00:00Z"));
    }
}
