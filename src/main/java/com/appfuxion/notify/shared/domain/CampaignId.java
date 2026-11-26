package com.appfuxion.notify.shared.domain;

import java.util.UUID;

public record CampaignId(UUID value) {
    public CampaignId {
        if (value == null) {
            throw new InvalidValueException("campaignId is required");
        }
    }

    public static CampaignId newId() {
        return new CampaignId(UUID.randomUUID());
    }

    public static CampaignId of(UUID value) {
        return new CampaignId(value);
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
