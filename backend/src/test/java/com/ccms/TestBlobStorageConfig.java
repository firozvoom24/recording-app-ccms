package com.ccms;

import com.ccms.storage.BlobStorageService;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@TestConfiguration
public class TestBlobStorageConfig {

    public static class InMemoryTestBlobStorage implements BlobStorageService {
        private final Map<String, byte[]> blobs = new ConcurrentHashMap<>();

        public void putBlobBytes(String blobPath, byte[] bytes) {
            blobs.put(blobPath, bytes);
        }

        @Override
        public SasUploadTicket generateWriteOnlyUploadSas(String deviceUuid, String recordingUuid) {
            String blobPath = "test/" + deviceUuid + "/" + recordingUuid + ".enc";
            long expires = Instant.now().plusSeconds(900).toEpochMilli();
            return new SasUploadTicket("https://test-storage.local/container/" + blobPath + "?sig=test", blobPath, expires);
        }

        @Override
        public BlobVerificationResult verifyBlobAndComputeSha256(String blobPath) {
            byte[] data = blobs.get(blobPath);
            if (data == null) {
                return new BlobVerificationResult(false, 0L, null);
            }
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
                return new BlobVerificationResult(true, data.length, HexFormat.of().formatHex(digest));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public boolean existsInStorage(String blobPath) {
            return blobPath != null && blobs.containsKey(blobPath);
        }

        @Override
        public InputStream openBlobStream(String blobPath) {
            byte[] data = blobs.get(blobPath);
            if (data == null) {
                throw new IllegalArgumentException("Blob missing: " + blobPath);
            }
            return new ByteArrayInputStream(data);
        }

        @Override
        public void deleteBlob(String blobPath) {
            if (blobPath != null) {
                blobs.remove(blobPath);
            }
        }

        @Override
        public DirectUploadResult storeDirect(String deviceUuid, String recordingUuid, InputStream content) {
            String blobPath = "test/" + deviceUuid + "/" + recordingUuid + ".enc";
            try {
                byte[] data = content.readAllBytes();
                blobs.put(blobPath, data);
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
                return new DirectUploadResult(blobPath, data.length, HexFormat.of().formatHex(digest));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Bean
    @Primary
    public InMemoryTestBlobStorage testBlobStorageService() {
        return new InMemoryTestBlobStorage();
    }
}
