package com.ccms.storage;

import java.io.InputStream;

public interface BlobStorageService {
    record SasUploadTicket(String uploadUrl, String blobPath, long expiresAtUtc) {}
    record BlobVerificationResult(boolean exists, long sizeBytes, String actualSha256Hex) {}
    record DirectUploadResult(String blobPath, long sizeBytes, String actualSha256Hex) {}

    SasUploadTicket generateWriteOnlyUploadSas(String deviceUuid, String recordingUuid);
    BlobVerificationResult verifyBlobAndComputeSha256(String blobPath);
    InputStream openBlobStream(String blobPath);
    void deleteBlob(String blobPath);

    default void storeSignedUpload(String recordingUuid, String blobPath, long expiresAtUtc, String signature, InputStream content) {
        throw new UnsupportedOperationException("Direct signed upload is only active in local storage mode");
    }

    default DirectUploadResult storeDirect(String deviceUuid, String recordingUuid, InputStream content) {
        throw new UnsupportedOperationException("Direct authenticated upload is not implemented by this storage provider");
    }
}
