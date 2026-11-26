package com.appfuxion.notify.campaign.infra;

import com.appfuxion.notify.shared.domain.CampaignId;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Where uploaded recipient files live until they are ingested. Streams only; never whole files in memory. */
public interface UploadStore {
    OutputStream openForWrite(CampaignId id) throws IOException;

    InputStream openForRead(CampaignId id) throws IOException;

    void delete(CampaignId id);
}
