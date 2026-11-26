package com.appfuxion.notify.campaign.streaming;

import java.util.List;

/** Outcome of scanning an upload: how many data rows it has and the first few, for preview. */
public record ScanResult(int rowCount, List<String[]> firstRows) {
}
