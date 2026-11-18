package com.ccms.storage;

import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import com.azure.storage.blob.sas.BlobSasPermission;
import com.azure.storage.blob.sas.BlobServiceSasSignatureValues;
import com.ccms.config.CcmsProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;

@Service
public class AzureBlobStorageService implements BlobStorageService {
    private final CcmsProperties properties;
    private final Path localStorageRoot;

    private volatile boolean containerInitialized = false;

    public AzureBlobStorageService(
        CcmsProperties properties,
        @Value("${ccms.storage.local-dir:./ccms-recordings-storage}") String localDir
    ) {
        this.properties = properties;
        this.localStorageRoot = Path.of(localDir).toAbsolutePath().normalize();
    }

    private boolean isAzureConfigured() {
        String conn = properties.getAzure().getConnectionString();
        if (conn == null || conn.isBlank()) {
            return false;
        }
        String trimmed = conn.trim();
        if (trimmed.contains("REPLACE_ACCOUNT") ||
            trimmed.contains("REPLACE_KEY") ||
            trimmed.contains("your_") ||
            trimmed.startsWith("<")
        ) {
            return false;
        }
        return trimmed.contains("AccountName=") &&
            (trimmed.contains("AccountKey=") || trimmed.contains("SharedAccessSignature="));
    }

    private BlobContainerClient containerClient() {
        String conn = properties.getAzure().getConnectionString();
        if (conn == null || conn.isBlank()) {
            throw new IllegalStateException(
                "AZURE_STORAGE_CONNECTION_STRING is not configured on the backend server."
            );
        }
        BlobServiceClient serviceClient = new BlobServiceClientBuilder()
            .connectionString(conn)
            .buildClient();
        BlobContainerClient container = serviceClient.getBlobContainerClient(
            properties.getAzure().getContainerName()
        );
        if (!containerInitialized) {
            synchronized (this) {
                if (!containerInitialized) {
                    if (!container.exists()) {
                        container.create();
                    }
                    containerInitialized = true;
                }
            }
        }
        return container;
    }

    @Override
    public SasUploadTicket generateWriteOnlyUploadSas(String deviceUuid, String recordingUuid) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String blobPath = String.format("%04d/%02d/%s/%s.enc",
            now.getYear(), now.getMonthValue(), deviceUuid, recordingUuid);

        if (!isAzureConfigured()) {
            long expiresAtUtc = now.plusMinutes(properties.getAzure().getSasExpiryMinutes()).toInstant().toEpochMilli();
            String sig = signLocalUpload(recordingUuid, blobPath, expiresAtUtc);
            String uploadUrl = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/recordings/")
                .path(recordingUuid)
                .path("/blob-upload")
                .queryParam("blobPath", blobPath)
                .queryParam("expires", expiresAtUtc)
                .queryParam("sig", sig)
                .build()
                .toUriString();
            return new SasUploadTicket(uploadUrl, blobPath, expiresAtUtc);
        }

        BlobClient blobClient = containerClient().getBlobClient(blobPath);
        OffsetDateTime expires = now.plusMinutes(properties.getAzure().getSasExpiryMinutes());
        BlobSasPermission permission = new BlobSasPermission()
            .setWritePermission(true)
            .setCreatePermission(true);

        BlobServiceSasSignatureValues sasValues = new BlobServiceSasSignatureValues(expires, permission);
        String sasToken = blobClient.generateSas(sasValues);
        String uploadUrl = blobClient.getBlobUrl() + "?" + sasToken;
        return new SasUploadTicket(uploadUrl, blobPath, expires.toInstant().toEpochMilli());
    }

    @Override
    public void storeSignedUpload(
        String recordingUuid,
        String blobPath,
        long expiresAtUtc,
        String signature,
        InputStream content
    ) {
        if (System.currentTimeMillis() > expiresAtUtc) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Upload URL expired");
        }
        String expected = signLocalUpload(recordingUuid, blobPath, expiresAtUtc);
        if (signature == null || !MessageDigest.isEqual(
            expected.getBytes(StandardCharsets.UTF_8),
            signature.getBytes(StandardCharsets.UTF_8)
        )) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid upload signature");
        }
        Path target = resolveLocalPath(blobPath);
        try {
            Files.createDirectories(target.getParent());
            Files.copy(content, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write recording blob to local storage", ex);
        }
    }

    @Override
    public DirectUploadResult storeDirect(String deviceUuid, String recordingUuid, InputStream content) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String blobPath = String.format("%04d/%02d/%s/%s.enc",
            now.getYear(), now.getMonthValue(), deviceUuid, recordingUuid);

        if (!isAzureConfigured()) {
            Path target = resolveLocalPath(blobPath);
            try {
                Files.createDirectories(target.getParent());
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                long total = 0L;
                try (var out = Files.newOutputStream(target)) {
                    byte[] buf = new byte[8192];
                    int read;
                    while ((read = content.read(buf)) != -1) {
                        md.update(buf, 0, read);
                        out.write(buf, 0, read);
                        total += read;
                    }
                }
                String hex = HexFormat.of().formatHex(md.digest());
                return new DirectUploadResult(blobPath, total, hex);
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to store recording blob to local storage", ex);
            }
        }

        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("ccms-upload-", ".tmp");
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long total = 0L;
            try (var out = Files.newOutputStream(tempFile)) {
                byte[] buf = new byte[8192];
                int read;
                while ((read = content.read(buf)) != -1) {
                    md.update(buf, 0, read);
                    out.write(buf, 0, read);
                    total += read;
                }
            }
            String hex = HexFormat.of().formatHex(md.digest());
            BlobClient blobClient = containerClient().getBlobClient(blobPath);
            blobClient.uploadFromFile(tempFile.toAbsolutePath().toString(), true);
            return new DirectUploadResult(blobPath, total, hex);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to store recording blob to Azure storage", ex);
        } finally {
            if (tempFile != null) {
                try { Files.deleteIfExists(tempFile); } catch (IOException ignored) {}
            }
        }
    }

    @Override
    public BlobVerificationResult verifyBlobAndComputeSha256(String blobPath) {
        if (!isAzureConfigured()) {
            Path target = resolveLocalPath(blobPath);
            if (!Files.exists(target)) {
                return new BlobVerificationResult(false, 0L, null);
            }
            try (InputStream in = Files.newInputStream(target)) {
                long size = Files.size(target);
                return computeSha256(in, size);
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to verify local recording blob checksum", ex);
            }
        }

        BlobClient blobClient = containerClient().getBlobClient(blobPath);
        if (!Boolean.TRUE.equals(blobClient.exists())) {
            return new BlobVerificationResult(false, 0L, null);
        }
        long size = blobClient.getProperties().getBlobSize();
        try (InputStream in = blobClient.openInputStream()) {
            return computeSha256(in, size);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to verify Azure blob SHA-256 checksum", ex);
        }
    }

    @Override
    public InputStream openBlobStream(String blobPath) {
        if (!isAzureConfigured()) {
            Path target = resolveLocalPath(blobPath);
            if (!Files.exists(target)) {
                throw new IllegalArgumentException("Recording blob not found in local storage: " + blobPath);
            }
            try {
                return Files.newInputStream(target);
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to read recording blob from local storage", ex);
            }
        }

        BlobClient blobClient = containerClient().getBlobClient(blobPath);
        if (!Boolean.TRUE.equals(blobClient.exists())) {
            throw new IllegalArgumentException("Recording blob not found in storage: " + blobPath);
        }
        return blobClient.openInputStream();
    }

    @Override
    public StorageHealthReport inspectStorageHealth() {
        if (!isAzureConfigured()) {
            try {
                Files.createDirectories(localStorageRoot);
                boolean writable = Files.isWritable(localStorageRoot);
                if (!writable) {
                    return new StorageHealthReport(
                        "LOCAL_DISK",
                        localStorageRoot.toString(),
                        false,
                        "Local storage directory exists but is not writable by backend process"
                    );
                }
                return new StorageHealthReport(
                    "LOCAL_DISK",
                    localStorageRoot.toString(),
                    true,
                    "Local persistent disk storage is ready and writable"
                );
            } catch (Exception ex) {
                return new StorageHealthReport(
                    "LOCAL_DISK",
                    localStorageRoot.toString(),
                    false,
                    "Failed to initialize local storage directory: " + ex.getMessage()
                );
            }
        }
        String containerName = properties.getAzure().getContainerName();
        try {
            containerClient();
            return new StorageHealthReport(
                "AZURE_BLOB",
                containerName,
                true,
                "Connected to Azure Blob container '" + containerName + "'"
            );
        } catch (Exception ex) {
            return new StorageHealthReport(
                "AZURE_BLOB",
                containerName,
                false,
                "Azure Blob connection failed: " + ex.getMessage()
            );
        }
    }

    @Override
    public void deleteBlob(String blobPath) {
        if (blobPath == null || blobPath.isBlank()) return;
        if (!isAzureConfigured()) {
            try {
                Files.deleteIfExists(resolveLocalPath(blobPath));
            } catch (IOException ignored) {
            }
            return;
        }
        BlobClient blobClient = containerClient().getBlobClient(blobPath);
        blobClient.deleteIfExists();
    }

    private BlobVerificationResult computeSha256(InputStream in, long size) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[8192];
        int read;
        while ((read = in.read(buf)) != -1) {
            md.update(buf, 0, read);
        }
        String hex = HexFormat.of().formatHex(md.digest());
        return new BlobVerificationResult(true, size, hex);
    }

    private Path resolveLocalPath(String blobPath) {
        if (blobPath == null || blobPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Blob path missing");
        }
        Path resolved = localStorageRoot.resolve(blobPath).normalize();
        if (!resolved.startsWith(localStorageRoot)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid blob path");
        }
        return resolved;
    }

    private String signLocalUpload(String recordingUuid, String blobPath, long expiresAtUtc) {
        try {
            String secret = properties.getJwt().getSecret();
            if (secret == null || secret.isBlank()) {
                secret = "ccms-local-storage-fallback-secret";
            }
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String payload = recordingUuid + "|" + blobPath + "|" + expiresAtUtc;
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign local upload URL", ex);
        }
    }
}
