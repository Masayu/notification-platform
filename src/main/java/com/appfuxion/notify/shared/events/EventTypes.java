package com.appfuxion.notify.shared.events;

public final class EventTypes {
    public static final String CAMPAIGN_CREATED = "CampaignCreated";
    public static final String CAMPAIGN_INGESTED = "CampaignIngested";
    public static final String CAMPAIGN_COMPLETED = "CampaignCompleted";
    public static final String NOTIFICATION_SENT = "NotificationSent";
    public static final String NOTIFICATION_FAILED = "NotificationFailed";
    public static final String NOTIFICATION_SKIPPED = "NotificationSkipped";

    private EventTypes() {
    }

    /** CampaignCreated becomes campaign.created, NotificationSent becomes notification.sent, and so on. */
    public static String routingKey(String type) {
        StringBuilder words = new StringBuilder();
        for (char ch : type.toCharArray()) {
            if (Character.isUpperCase(ch) && words.length() > 0) {
                words.append('.');
            }
            words.append(Character.toLowerCase(ch));
        }
        String[] parts = words.toString().split("\\.");
        return parts[0] + "." + String.join("-", java.util.Arrays.copyOfRange(parts, 1, parts.length));
    }
}
