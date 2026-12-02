package com.ccms.storage;

import com.ccms.config.CcmsProperties;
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
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class LocalDiskStorageService implements BlobStorageService {
    private final CcmsProperties properties;
    private final Path configuredLocalRoot;
    private final Object localRootLock = new Object();
    private volatile Path resolvedLocalRoot;
    private volatile String localFallbackNotice;

    public LocalDiskStorageService(CcmsProperties properties) {
        this.properties = properties;
        String configuredDir = properties.getStorage().getLocalDir();
        if (configuredDir == null || configuredDir.isBlank()) {
            configuredDir = "./ccms-recordings-storage";
        }
        this.configuredLocalRoot = Path.of(configuredDir).toAbsolutePath().normalize();
    }

    private List<Path> candidateRoots() {
        Set<Path> unique = new LinkedHashSet<>();
        unique.add(configuredLocalRoot);
        unique.add(Path.of("/var/lib/ccms/recordings").toAbsolutePath().normalize());
        String userHome = System.getProperty("user.home");
        if (userHome != null && !userHome.isBlank()) {
            unique.add(Path.of(userHome, "ccms-recordings-storage").toAbsolutePath().normalize());
        }
        String tmpDir = System.getProperty("java.io.tmpdir");
        if (tmpDir != null && !tmpDir.isBlank()) {
            unique.add(Path.of(tmpDir, "ccms-recordings-storage").toAbsolutePath().normalize());
        }
        return new ArrayList<>(unique);
    }

    private Path ensureWritableLocalRoot() {
        Path existing = this.resolvedLocalRoot;
        if (existing != null && testDirectoryWritable(existing) == null) {
            return existing;
        }
        synchronized (localRootLock) {
            if (this.resolvedLocalRoot != null && testDirectoryWritable(this.resolvedLocalRoot) == null) {
                return this.resolvedLocalRoot;
            }
            String primaryFailure = null;
            StringBuilder failures = new StringBuilder();
            for (Path normalized : candidateRoots()) {
                String err = testDirectoryWritable(normalized);
                if (err == null) {
                    this.resolvedLocalRoot = normalized;
                    if (!normalized.equals(configuredLocalRoot) && primaryFailure != null) {
                        this.localFallbackNotice =
                            "Primary path '" + configuredLocalRoot + "' is not writable (" + primaryFailure +
                            "); automatically using writable path '" + normalized + "'.";
                    } else {
                        this.localFallbackNotice = null;
                    }
                    return normalized;
                }
                if (primaryFailure == null) {
                    primaryFailure = err;
                }
                if (failures.length() > 0) failures.append(" | ");
                failures.append(normalized).append(": ").append(err);
            }
            throw new IllegalStateException(
                "No writable local storage directory found (" + failures + "). Set CCMS_LOCAL_STORAGE_DIR or systemd ReadWritePaths."
            );
        }
    }

    private String testDirectoryWritable(Path dir) {
        try {
            Files.createDirectories(dir);
            Path probe = Files.createTempFile(dir, ".ccms-write-probe-", ".tmp");
            Files.deleteIfExists(probe);
            return null;
        } catch (Exception ex) {
            return ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
        }
    }

    @Override
    public SasUploadTicket generateWriteOnlyUploadSas(String deviceUuid, String recordingUuid) {
        ensureWritableLocalRoot();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String blobPath = String.format("%04d/%02d/%s/%s.enc",
            now.getYear(), now.getMonthValue(), deviceUuid, recordingUuid);

        long ttlMinutes = Math.max(5L, properties.getStorage().getSignedUploadTtlMinutes());
        long expiresAtUtc = now.plusMinutes(ttlMinutes).toInstant().toEpochMilli();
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
        Path target = resolveWritablePath(blobPath);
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

        Path target = resolveWritablePath(blobPath);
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

    @Override
    public DirectUploadResult storeChunk(
        String deviceUuid,
        String recordingUuid,
        int chunkIndex,
        int totalChunks,
        InputStream content
    ) {
        if (totalChunks < 1 || chunkIndex < 0 || chunkIndex >= totalChunks) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid chunk index or total chunk count");
        }
        String safeRecId = recordingUuid.replaceAll("[^A-Za-z0-9._-]", "");
        if (safeRecId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid recording identifier");
        }
        Path root = ensureWritableLocalRoot();
        Path partFile = root.resolve(".chunks").resolve(safeRecId + ".part").normalize();
        if (!partFile.startsWith(root)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid chunk path");
        }
        try {
            Files.createDirectories(partFile.getParent());
            if (chunkIndex == 0) {
                Files.deleteIfExists(partFile);
            } else if (!Files.exists(partFile)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Missing prior chunk for recording upload");
            }
            try (var out = Files.newOutputStream(
                partFile,
                StandardOpenOption.CREATE,
                chunkIndex == 0 ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND
            )) {
                byte[] buf = new byte[8192];
                int read;
                while ((read = content.read(buf)) != -1) {
                    out.write(buf, 0, read);
                }
            }
            if (chunkIndex < totalChunks - 1) {
                return null;
            }
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            String blobPath = String.format("%04d/%02d/%s/%s.enc",
                now.getYear(), now.getMonthValue(), deviceUuid, recordingUuid);
            Path target = resolveUnderRoot(root, blobPath);
            Files.createDirectories(target.getParent());
            Files.move(partFile, target, StandardCopyOption.REPLACE_EXISTING);

            BlobVerificationResult verification = verifyBlobAndComputeSha256(blobPath);
            return new DirectUploadResult(blobPath, verification.sizeBytes(), verification.actualSha256Hex());
        } catch (ResponseStatusException rse) {
            throw rse;
        } catch (Exception ex) {
            runCatchingDelete(partFile);
            throw new IllegalStateException("Failed to assemble chunked recording upload", ex);
        }
    }

    private void runCatchingDelete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (Exception ignored) {
        }
    }

    @Override
    public BlobVerificationResult verifyBlobAndComputeSha256(String blobPath) {
        Path target = findExistingLocalPath(blobPath);
        if (target == null || !Files.exists(target)) {
            return new BlobVerificationResult(false, 0L, null);
        }
        try (InputStream in = Files.newInputStream(target)) {
            long size = Files.size(target);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int read;
            while ((read = in.read(buf)) != -1) {
                md.update(buf, 0, read);
            }
            String hex = HexFormat.of().formatHex(md.digest());
            return new BlobVerificationResult(true, size, hex);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to verify local recording blob checksum", ex);
        }
    }

    @Override
    public boolean existsInStorage(String blobPath) {
        if (blobPath == null || blobPath.isBlank()) {
            return false;
        }
        Path target = findExistingLocalPath(blobPath);
        return target != null && Files.isRegularFile(target);
    }

    @Override
    public InputStream openBlobStream(String blobPath) {
        Path target = findExistingLocalPath(blobPath);
        if (target == null || !Files.exists(target)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recording audio file not found in local storage: " + blobPath);
        }
        try {
            return Files.newInputStream(target);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read recording blob from local storage", ex);
        }
    }

    @Override
    public StorageHealthReport inspectStorageHealth() {
        try {
            Path writableRoot = ensureWritableLocalRoot();
            String details = localFallbackNotice != null
                ? "Local disk storage ready (" + localFallbackNotice + ")"
                : "Local persistent disk storage is ready and writable";
            return new StorageHealthReport(
                "LOCAL_DISK",
                writableRoot.toString(),
                true,
                details
            );
        } catch (Exception ex) {
            return new StorageHealthReport(
                "LOCAL_DISK",
                configuredLocalRoot.toString(),
                false,
                ex.getMessage()
            );
        }
    }

    @Override
    public void deleteBlob(String blobPath) {
        if (blobPath == null || blobPath.isBlank()) return;
        for (Path root : allRootsWithResolved()) {
            try {
                Path candidate = resolveUnderRoot(root, blobPath);
                Files.deleteIfExists(candidate);
            } catch (Exception ignored) {
            }
        }
    }

    private Path resolveWritablePath(String blobPath) {
        return resolveUnderRoot(ensureWritableLocalRoot(), blobPath);
    }

    private List<Path> allRootsWithResolved() {
        Set<Path> roots = new LinkedHashSet<>();
        if (resolvedLocalRoot != null) {
            roots.add(resolvedLocalRoot);
        }
        roots.addAll(candidateRoots());
        return new ArrayList<>(roots);
    }

    private Path findExistingLocalPath(String blobPath) {
        if (blobPath == null || blobPath.isBlank()) {
            return null;
        }
        for (Path root : allRootsWithResolved()) {
            Path candidate = resolveUnderRoot(root, blobPath);
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private Path resolveUnderRoot(Path root, String blobPath) {
        if (blobPath == null || blobPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Blob path missing");
        }
        Path resolved = root.resolve(blobPath).normalize();
        if (!resolved.startsWith(root)) {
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
