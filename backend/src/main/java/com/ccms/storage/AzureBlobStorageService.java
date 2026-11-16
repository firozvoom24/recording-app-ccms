package com.ccms.storage;

import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import com.azure.storage.blob.sas.BlobSasPermission;
import com.azure.storage.blob.sas.BlobServiceSasSignatureValues;
import com.ccms.config.CcmsProperties;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;

@Service
public class AzureBlobStorageService implements BlobStorageService {
    private final CcmsProperties properties;

    public AzureBlobStorageService(CcmsProperties properties) {
        this.properties = properties;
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
        if (!container.exists()) {
            container.create();
        }
        return container;
    }

    @Override
    public SasUploadTicket generateWriteOnlyUploadSas(String deviceUuid, String recordingUuid) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String blobPath = String.format("%04d/%02d/%s/%s.enc",
            now.getYear(), now.getMonthValue(), deviceUuid, recordingUuid);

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
    public BlobVerificationResult verifyBlobAndComputeSha256(String blobPath) {
        BlobClient blobClient = containerClient().getBlobClient(blobPath);
        if (!Boolean.TRUE.equals(blobClient.exists())) {
            return new BlobVerificationResult(false, 0L, null);
        }
        long size = blobClient.getProperties().getBlobSize();
        try (InputStream in = blobClient.openInputStream()) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int read;
            while ((read = in.read(buf)) != -1) {
                md.update(buf, 0, read);
            }
            String hex = HexFormat.of().formatHex(md.digest());
            return new BlobVerificationResult(true, size, hex);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to verify Azure blob SHA-256 checksum", ex);
        }
    }

    @Override
    public InputStream openBlobStream(String blobPath) {
        BlobClient blobClient = containerClient().getBlobClient(blobPath);
        if (!Boolean.TRUE.equals(blobClient.exists())) {
            throw new IllegalArgumentException("Recording blob not found in storage: " + blobPath);
        }
        return blobClient.openInputStream();
    }

    @Override
    public void deleteBlob(String blobPath) {
        if (blobPath == null || blobPath.isBlank()) return;
        BlobClient blobClient = containerClient().getBlobClient(blobPath);
        blobClient.deleteIfExists();
    }
}
