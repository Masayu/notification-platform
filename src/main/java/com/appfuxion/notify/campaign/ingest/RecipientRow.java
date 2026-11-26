package com.appfuxion.notify.campaign.ingest;

/** One data row of the uploaded CSV, trimmed; absent columns are empty strings. */
public record RecipientRow(long rowNumber, String recipientId, String email, String phone, String timezone) {
}
