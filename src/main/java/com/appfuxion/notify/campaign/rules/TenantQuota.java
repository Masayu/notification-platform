package com.appfuxion.notify.campaign.rules;

public record TenantQuota(int maxCampaignsPerMonth, long maxMessagesPerMonth, int usedCampaigns, long usedMessages) {
}
