package com.appfuxion.notify.delivery.rules;

import static com.appfuxion.notify.delivery.rules.RuleTestSupport.ctx;
import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.shared.domain.Channel;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

class SuppressionAndDedupRuleTest {

    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");

    @Test
    void suppressedRecipientIsSkippedForThatChannelOnly() {
        SuppressionRule rule = new SuppressionRule((tenant, recipient, channel) -> channel == Channel.SMS);
        RuleDecision sms = rule.evaluate(ctx(Channel.SMS, "UTC", false, NOW));
        assertThat(sms.action()).isEqualTo(Action.SKIP);
        assertThat(sms.reason()).isEqualTo("Recipient unsubscribed");
        assertThat(rule.evaluate(ctx(Channel.EMAIL, "UTC", false, NOW)).action()).isEqualTo(Action.ALLOW);
    }

    @Test
    void duplicateWithinFiveMinutesIsDiscarded() {
        RecentSendLookup sentFourFiftyNineAgo =
                (tenant, recipient, channel, hash, window, now) -> window.compareTo(Duration.ofSeconds(299)) >= 0;
        DeduplicationRule rule = new DeduplicationRule(sentFourFiftyNineAgo);
        RuleDecision d = rule.evaluate(ctx(Channel.EMAIL, "UTC", false, NOW));
        assertThat(d.action()).isEqualTo(Action.DISCARD);
        assertThat(d.reason()).isEqualTo("Exact message sent in last 5 mins");
    }

    @Test
    void dedupLooksBackExactlyFiveMinutes() {
        Duration[] seen = new Duration[1];
        DeduplicationRule rule = new DeduplicationRule((t, r, c, h, window, now) -> {
            seen[0] = window;
            return false;
        });
        assertThat(rule.evaluate(ctx(Channel.EMAIL, "UTC", false, NOW)).action()).isEqualTo(Action.ALLOW);
        assertThat(seen[0]).isEqualTo(Duration.of(5, ChronoUnit.MINUTES));
    }
}
