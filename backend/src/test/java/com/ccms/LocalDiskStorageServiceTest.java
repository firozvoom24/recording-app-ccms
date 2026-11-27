package com.ccms.storage;

import com.ccms.config.CcmsProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class LocalDiskStorageServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void fallsBackToWritableDirectoryWhenConfiguredPathCannotBeCreated() throws Exception {
        Path blockedFile = tempDir.resolve("blocked-root");
        Files.writeString(blockedFile, "not-a-directory", StandardCharsets.UTF_8);

        CcmsProperties props = new CcmsProperties();
        props.getStorage().setLocalDir(blockedFile.toString());

        LocalDiskStorageService service = new LocalDiskStorageService(props);

        BlobStorageService.StorageHealthReport health = service.inspectStorageHealth();
        assertThat(health.mode()).isEqualTo("LOCAL_DISK");
        assertThat(health.ready()).isTrue();
        assertThat(health.target()).isNotEqualTo(blockedFile.toString());

        byte[] payload = "sample-audio-bytes".getBytes(StandardCharsets.UTF_8);
        BlobStorageService.DirectUploadResult uploaded = service.storeDirect(
            "dev-uuid-1",
            "rec-uuid-1",
            new ByteArrayInputStream(payload)
        );
        assertThat(uploaded.sizeBytes()).isEqualTo(payload.length);
        assertThat(service.existsInStorage(uploaded.blobPath())).isTrue();

        BlobStorageService.BlobVerificationResult verified = service.verifyBlobAndComputeSha256(uploaded.blobPath());
        assertThat(verified.exists()).isTrue();
        assertThat(verified.actualSha256Hex()).isEqualTo(uploaded.actualSha256Hex());

        try (var in = service.openBlobStream(uploaded.blobPath())) {
            assertThat(in.readAllBytes()).isEqualTo(payload);
        }
        service.deleteBlob(uploaded.blobPath());
        assertThat(service.existsInStorage(uploaded.blobPath())).isFalse();
    }
}
