package com.appfuxion.notify.campaign.rules;

import com.appfuxion.notify.delivery.rules.RuleDecision;

/** Tenant-level rule applied when a campaign is created: REJECT when over the package limits. */
public class CreditCheckRule {

    public RuleDecision evaluate(TenantQuota quota, long newMessages) {
        if (quota.usedCampaigns() >= quota.maxCampaignsPerMonth()) {
            return RuleDecision.reject("CAMPAIGN_QUOTA_EXCEEDED");
        }
        if (quota.usedMessages() + newMessages > quota.maxMessagesPerMonth()) {
            return RuleDecision.reject("MESSAGE_QUOTA_EXCEEDED");
        }
        return RuleDecision.allow();
    }
}
