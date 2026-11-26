package com.appfuxion.notify.shared.logging;

public final class MdcKeys {
    public static final String TENANT_ID = "tenantId";
    public static final String CAMPAIGN_ID = "campaignId";
    public static final String NOTIFICATION_ID = "notificationId";
    public static final String RETRY_COUNT = "retryCount";
    public static final String RECIPIENT = "recipient";
    public static final String STATUS = "status";
    public static final String CORRELATION_ID = "correlationId";

    private MdcKeys() {
    }
}
