package com.appfuxion.notify.campaign.infra;

import com.appfuxion.notify.shared.domain.CampaignId;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class LocalUploadStore implements UploadStore {

    private final Path dir;

    public LocalUploadStore(@Value("${notify.upload-dir}") String dir) throws IOException {
        this.dir = Path.of(dir).toAbsolutePath();
        Files.createDirectories(this.dir);
    }

    private Path path(CampaignId id) {
        return dir.resolve(id.value() + ".csv");
    }

    @Override
    public OutputStream openForWrite(CampaignId id) throws IOException {
        return new BufferedOutputStream(Files.newOutputStream(path(id)));
    }

    @Override
    public InputStream openForRead(CampaignId id) throws IOException {
        return Files.newInputStream(path(id));
    }

    @Override
    public void delete(CampaignId id) {
        try {
            Files.deleteIfExists(path(id));
        } catch (IOException ignored) {
            // best effort clean-up of an abandoned upload
        }
    }
}
