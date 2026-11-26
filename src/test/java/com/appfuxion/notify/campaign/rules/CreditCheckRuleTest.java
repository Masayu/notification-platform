package com.appfuxion.notify.campaign.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.appfuxion.notify.delivery.rules.Action;
import com.appfuxion.notify.delivery.rules.RuleDecision;
import org.junit.jupiter.api.Test;

class CreditCheckRuleTest {

    private final CreditCheckRule rule = new CreditCheckRule();

    @Test
    void allowsWhenUnderBothLimits() {
        assertThat(rule.evaluate(new TenantQuota(10, 1000, 9, 100), 900).action()).isEqualTo(Action.ALLOW);
    }

    @Test
    void rejectsWhenCampaignLimitReached() {
        RuleDecision d = rule.evaluate(new TenantQuota(10, 1000, 10, 0), 1);
        assertThat(d.action()).isEqualTo(Action.REJECT);
        assertThat(d.reason()).isEqualTo("CAMPAIGN_QUOTA_EXCEEDED");
    }

    @Test
    void rejectsWhenMessagesWouldExceedMonthlyLimit() {
        RuleDecision d = rule.evaluate(new TenantQuota(10, 1000, 1, 100), 901);
        assertThat(d.action()).isEqualTo(Action.REJECT);
        assertThat(d.reason()).isEqualTo("MESSAGE_QUOTA_EXCEEDED");
    }

    @Test
    void exactlyReachingTheMessageLimitIsAllowed() {
        assertThat(rule.evaluate(new TenantQuota(10, 1000, 1, 100), 900).action()).isEqualTo(Action.ALLOW);
    }
}
