package com.appfuxion.notify.delivery.rules;

import static com.appfuxion.notify.delivery.rules.RuleTestSupport.ctx;
import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.shared.domain.Channel;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleEngineTest {

    private static final Instant NOW = Instant.parse("2026-11-26T15:00:00Z"); // 23:00 in Kuala Lumpur

    @Test
    void firstNonAllowDecisionWins() {
        RuleEngine engine = new RuleEngine(List.of(
                new SuppressionRule((t, r, c) -> true),
                new DndWindowRule()));
        RuleDecision d = engine.evaluate(ctx(Channel.SMS, "Asia/Kuala_Lumpur", false, NOW));
        assertThat(d.action()).isEqualTo(Action.SKIP);
    }

    @Test
    void allowsWhenEveryRuleAllows() {
        RuleEngine engine = new RuleEngine(List.of(new SuppressionRule((t, r, c) -> false), new DndWindowRule()));
        assertThat(engine.evaluate(ctx(Channel.EMAIL, "Asia/Kuala_Lumpur", false, NOW)).action())
                .isEqualTo(Action.ALLOW);
    }

    @Test
    void dndStillAppliesWhenNothingEarlierObjects() {
        RuleEngine engine = new RuleEngine(List.of(new SuppressionRule((t, r, c) -> false), new DndWindowRule()));
        assertThat(engine.evaluate(ctx(Channel.SMS, "Asia/Kuala_Lumpur", false, NOW)).action())
                .isEqualTo(Action.DELAY);
    }
}
