package com.ccms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestBlobStorageConfig.class)
class CcmsBackendIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestBlobStorageConfig.InMemoryTestBlobStorage testBlobStorage;

    @Test
    void fullEndToEndEnrollmentCallRecordingSyncRbacAndLockout() throws Exception {
        // 1. Login as bootstrapped SUPER_ADMIN
        MvcResult loginRes = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "superadmin@test.ccms.local",
                    "password", "TestAdminPassword#2026"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.access_token").isNotEmpty())
            .andExpect(jsonPath("$.refresh_token").isNotEmpty())
            .andReturn();

        JsonNode loginJson = objectMapper.readTree(loginRes.getResponse().getContentAsString());
        String adminAccess = loginJson.get("access_token").asText();
        String adminRefresh = loginJson.get("refresh_token").asText();

        // 2. Refresh token rotation invalidates old refresh token
        MvcResult refreshRes = mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("refresh_token", adminRefresh))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.access_token").isNotEmpty())
            .andReturn();
        adminAccess = objectMapper.readTree(refreshRes.getResponse().getContentAsString())
            .get("access_token").asText();

        mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("refresh_token", adminRefresh))))
            .andExpect(status().isUnauthorized());

        // 3. Create an employee
        MvcResult empRes = mockMvc.perform(post("/api/v1/employees")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "employee_code", "EMP-001",
                    "full_name", "Alex Rivera",
                    "department", "Support"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String employeeId = objectMapper.readTree(empRes.getResponse().getContentAsString())
            .get("id").asText();

        // 4. Issue single-use enrollment token for Android device
        MvcResult tokenRes = mockMvc.perform(post("/api/v1/devices/enrollment-tokens")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "device_code", "DEV-ALPHA-01",
                    "assigned_employee_id", employeeId,
                    "expires_in_minutes", 30
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.enrollment_token").isNotEmpty())
            .andReturn();
        String oneTimeToken = objectMapper.readTree(tokenRes.getResponse().getContentAsString())
            .get("enrollment_token").asText();

        // 5. Enroll Android device using one-time token + explicit consent
        String deviceUuid = UUID.randomUUID().toString();
        Map<String, Object> enrollBody = Map.of(
            "enrollment_token", oneTimeToken,
            "device_uuid", deviceUuid,
            "device_code", "DEV-ALPHA-01",
            "manufacturer", "Google",
            "model", "Pixel 8",
            "android_version", "15",
            "api_level", 35,
            "app_version", "1.0.0",
            "consent_accepted", true,
            "consent_policy_version", "2026.1"
        );
        MvcResult enrollRes = mockMvc.perform(post("/api/v1/devices/enroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(enrollBody)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.access_token").isNotEmpty())
            .andExpect(jsonPath("$.assigned_employee_name").value("Alex Rivera"))
            .andReturn();
        String deviceJwt = objectMapper.readTree(enrollRes.getResponse().getContentAsString())
            .get("access_token").asText();

        // Single-use token replay must fail
        mockMvc.perform(post("/api/v1/devices/enroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(enrollBody)))
            .andExpect(status().isUnauthorized());

        // 6. RBAC enforcement: DEVICE token cannot access admin endpoints
        mockMvc.perform(get("/api/v1/admin/dashboard")
                .header("Authorization", "Bearer " + deviceJwt))
            .andExpect(status().isForbidden());

        // 7. Device sends heartbeat and fetches config
        mockMvc.perform(post("/api/v1/devices/heartbeat")
                .header("Authorization", "Bearer " + deviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "device_uuid", deviceUuid,
                    "battery_level", 88,
                    "network_type", "WIFI",
                    "available_storage_bytes", 12_000_000_000L,
                    "app_version", "1.0.0",
                    "android_version", "15",
                    "recording_capability", "UNAVAILABLE_RESTRICTED_OS",
                    "pending_upload_count", 0,
                    "timestamp_utc", System.currentTimeMillis()
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("OK"));

        mockMvc.perform(get("/api/v1/devices/config")
                .header("Authorization", "Bearer " + deviceJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sync_interval_minutes").value(15));

        // 8. Device posts call + initiates recording + authorizes upload + verifies SHA-256
        String callUuid = UUID.randomUUID().toString();
        String recUuid = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();

        mockMvc.perform(post("/api/v1/calls")
                .header("Authorization", "Bearer " + deviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.ofEntries(
                    Map.entry("call_uuid", callUuid),
                    Map.entry("device_uuid", deviceUuid),
                    Map.entry("phone_number", "+15550109988"),
                    Map.entry("caller_number", "+15550109988"),
                    Map.entry("receiver_number", "+15550100001"),
                    Map.entry("caller_name", "Jordan Client"),
                    Map.entry("direction", "INCOMING"),
                    Map.entry("call_state", "COMPLETED"),
                    Map.entry("call_start_utc", now - 60_000),
                    Map.entry("call_answer_utc", now - 55_000),
                    Map.entry("call_end_utc", now),
                    Map.entry("ring_duration_ms", 5_000),
                    Map.entry("connected_duration_ms", 55_000),
                    Map.entry("recording_status", "UPLOAD_PENDING"),
                    Map.entry("recording_uuid", recUuid)
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PERSISTED"));

        byte[] payload = "encrypted-audio-ciphertext-bytes-12345".getBytes(StandardCharsets.UTF_8);
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));

        mockMvc.perform(post("/api/v1/recordings/initiate")
                .header("Authorization", "Bearer " + deviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.ofEntries(
                    Map.entry("recording_uuid", recUuid),
                    Map.entry("call_uuid", callUuid),
                    Map.entry("device_uuid", deviceUuid),
                    Map.entry("mime_type", "audio/mp4"),
                    Map.entry("audio_source_used", "SYSTEM_PRIVILEGED"),
                    Map.entry("capability_state", "SUPPORTED_PRIVILEGED"),
                    Map.entry("duration_ms", 55_000),
                    Map.entry("file_size_bytes", payload.length),
                    Map.entry("sha256_checksum", sha256),
                    Map.entry("encryption_algorithm", "AES/GCM/NoPadding"),
                    Map.entry("status", "UPLOAD_PENDING")
                ))))
            .andExpect(status().isOk());

        MvcResult authUpRes = mockMvc.perform(post("/api/v1/recordings/" + recUuid + "/upload-authorize")
                .header("Authorization", "Bearer " + deviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "file_size_bytes", payload.length,
                    "sha256_checksum", sha256,
                    "content_type", "application/octet-stream"
                ))))
            .andExpect(status().isOk())
            .andReturn();
        String blobPath = objectMapper.readTree(authUpRes.getResponse().getContentAsString())
            .get("blob_path").asText();

        mockMvc.perform(get("/api/v1/recordings")
                .param("employeeId", employeeId)
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].status").value("UPLOADING"))
            .andExpect(jsonPath("$.content[0].has_audio_blob").value(false));

        mockMvc.perform(get("/api/v1/recordings/" + recUuid + "/play")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isNotFound());

        testBlobStorage.putBlobBytes(blobPath, payload);

        // Wrong checksum must fail verification
        mockMvc.perform(post("/api/v1/recordings/" + recUuid + "/complete")
                .header("Authorization", "Bearer " + deviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sha256_checksum", "0000000000000000000000000000000000000000000000000000000000000000",
                    "file_size_bytes", payload.length,
                    "blob_path", blobPath
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.checksum_verified").value(false))
            .andExpect(jsonPath("$.status").value("FAILED"));

        // Matching checksum verifies and updates status
        mockMvc.perform(post("/api/v1/recordings/" + recUuid + "/complete")
                .header("Authorization", "Bearer " + deviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sha256_checksum", sha256,
                    "file_size_bytes", payload.length,
                    "blob_path", blobPath
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.checksum_verified").value(true))
            .andExpect(jsonPath("$.status").value("VERIFIED"));

        // 9. Admin streams recording playback & sees real SQL dashboard counts + audit logs
        MvcResult playRes = mockMvc.perform(get("/api/v1/recordings/" + recUuid + "/play")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andReturn();
        assertThat(playRes.getResponse().getContentAsByteArray()).isEqualTo(payload);

        mockMvc.perform(get("/api/v1/admin/dashboard")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total_devices").value(1))
            .andExpect(jsonPath("$.active_devices").value(1))
            .andExpect(jsonPath("$.total_calls").value(1))
            .andExpect(jsonPath("$.successful_recordings").value(1));

        mockMvc.perform(get("/api/v1/audit-logs")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").isNumber());

        // 10. Verify filtered recording listing returns enriched employee/call details
        mockMvc.perform(get("/api/v1/recordings")
                .param("employeeId", employeeId)
                .param("direction", "INCOMING")
                .param("status", "VERIFIED")
                .param("phoneNumber", "0100001")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].employee_name").value("Alex Rivera"))
            .andExpect(jsonPath("$.content[0].phone_number").value("+15550109988"))
            .andExpect(jsonPath("$.content[0].caller_number").value("+15550109988"))
            .andExpect(jsonPath("$.content[0].receiver_number").value("+15550100001"))
            .andExpect(jsonPath("$.content[0].caller_name").value("Jordan Client"))
            .andExpect(jsonPath("$.content[0].receiver_name").value("Alex Rivera"))
            .andExpect(jsonPath("$.content[0].has_audio_blob").value(true));

        // 11. Create ADMIN and MANAGER users with full employee details
        MvcResult mgrRes = mockMvc.perform(post("/api/v1/users")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "manager@test.ccms.local",
                    "password", "ManagerPass#2026",
                    "full_name", "Dana Manager",
                    "roles", java.util.List.of("MANAGER"),
                    "employee_code", "EMP-MGR-01",
                    "department", "Support",
                    "phone_extension", "101"
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.employee_code").value("EMP-MGR-01"))
            .andReturn();
        String managerEmpId = objectMapper.readTree(mgrRes.getResponse().getContentAsString())
            .get("employee_id").asText();

        // Assign Alex Rivera (employeeId) under Dana Manager so manager scoping includes Alex
        mockMvc.perform(put("/api/v1/employees/" + employeeId)
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "employee_code", "EMP-001",
                    "full_name", "Alex Rivera",
                    "department", "Support",
                    "manager_id", managerEmpId
                ))))
            .andExpect(status().isOk());

        // Login as MANAGER and verify team recording visibility + playback + denied admin user creation
        MvcResult mgrLogin = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "manager@test.ccms.local",
                    "password", "ManagerPass#2026"
                ))))
            .andExpect(status().isOk())
            .andReturn();
        String mgrAccess = objectMapper.readTree(mgrLogin.getResponse().getContentAsString())
            .get("access_token").asText();

        mockMvc.perform(get("/api/v1/recordings")
                .header("Authorization", "Bearer " + mgrAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].recording_uuid").value(recUuid));

        mockMvc.perform(get("/api/v1/recordings/" + recUuid + "/play")
                .header("Authorization", "Bearer " + mgrAccess))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/users")
                .header("Authorization", "Bearer " + mgrAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "blocked@test.ccms.local",
                    "password", "Blocked#2026",
                    "full_name", "Blocked"
                ))))
            .andExpect(status().isForbidden());

        // 12. Create an EMPLOYEE user and verify lockout after 5 bad logins + RBAC denial
        mockMvc.perform(post("/api/v1/users")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "worker@test.ccms.local",
                    "password", "WorkerPass#2026",
                    "full_name", "Worker User",
                    "roles", java.util.List.of("EMPLOYEE"),
                    "employee_code", "EMP-WRK-01",
                    "department", "Support"
                ))))
            .andExpect(status().isCreated());

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of(
                        "email", "worker@test.ccms.local",
                        "password", "WrongPassword!"
                    ))))
                .andExpect(status().isUnauthorized());
        }

        // 6th attempt must be rate-limited / locked (429)
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "worker@test.ccms.local",
                    "password", "WorkerPass#2026"
                ))))
            .andExpect(status().isTooManyRequests());

        // 13. Reassign device & reissue enrollment token for another user, then delete worker user cleanly
        MvcResult workerCreateRes = mockMvc.perform(get("/api/v1/users")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andReturn();
        String workerUserId = null;
        String workerEmpId = null;
        for (JsonNode u : objectMapper.readTree(workerCreateRes.getResponse().getContentAsString())) {
            if ("worker@test.ccms.local".equals(u.get("email").asText())) {
                workerUserId = u.get("id").asText();
                workerEmpId = u.get("employee_id").asText();
            }
        }
        assertThat(workerUserId).isNotBlank();

        // Reassign device directly to workerEmpId
        mockMvc.perform(patch("/api/v1/devices/" + deviceUuid + "/assign")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("assigned_employee_id", workerEmpId))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.assignedEmployeeId").value(workerEmpId));

        // Re-issue enrollment token for existing device_code & enroll a replacement device UUID
        MvcResult reissueRes = mockMvc.perform(post("/api/v1/devices/" + deviceUuid + "/reissue-token")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "assigned_employee_id", workerEmpId,
                    "expires_in_minutes", 30
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.device_code").value("DEV-ALPHA-01"))
            .andReturn();
        String reissuedToken = objectMapper.readTree(reissueRes.getResponse().getContentAsString())
            .get("enrollment_token").asText();

        String reissuedDeviceUuid = UUID.randomUUID().toString();
        MvcResult reEnrollRes = mockMvc.perform(post("/api/v1/devices/enroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "enrollment_token", reissuedToken,
                    "device_uuid", reissuedDeviceUuid,
                    "device_code", "DEV-ALPHA-01",
                    "manufacturer", "Samsung",
                    "model", "Galaxy A54",
                    "android_version", "14",
                    "api_level", 34,
                    "app_version", "1.0.0",
                    "consent_accepted", true,
                    "consent_policy_version", "2026.1"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.assigned_employee_name").value("Worker User"))
            .andReturn();
        String reissuedDeviceJwt = objectMapper.readTree(reEnrollRes.getResponse().getContentAsString())
            .get("access_token").asText();

        // Admin deletes worker user and can re-register the same email afterward.
        mockMvc.perform(delete("/api/v1/users/" + workerUserId)
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isNoContent());

        // Unassigned device (its assigned worker was just deleted) must get recording_eligible=false and 403 on call/recording save
        mockMvc.perform(post("/api/v1/devices/heartbeat")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "device_uuid", reissuedDeviceUuid,
                    "battery_level", 90,
                    "network_type", "WIFI",
                    "available_storage_bytes", 12_000_000_000L,
                    "app_version", "1.0.0",
                    "android_version", "14",
                    "recording_capability", "ACCESSIBILITY_ASSISTED",
                    "pending_upload_count", 0,
                    "timestamp_utc", System.currentTimeMillis()
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.recording_eligible").value(false));

        mockMvc.perform(post("/api/v1/calls")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.ofEntries(
                    Map.entry("call_uuid", UUID.randomUUID().toString()),
                    Map.entry("device_uuid", reissuedDeviceUuid),
                    Map.entry("phone_number", "+919999999999"),
                    Map.entry("direction", "OUTGOING"),
                    Map.entry("call_state", "COMPLETED"),
                    Map.entry("call_start_utc", now - 5_000),
                    Map.entry("ring_duration_ms", 1_000),
                    Map.entry("connected_duration_ms", 4_000),
                    Map.entry("recording_status", "UPLOAD_PENDING")
                ))))
            .andExpect(status().isForbidden());

        MvcResult rebornRes = mockMvc.perform(post("/api/v1/users")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "worker@test.ccms.local",
                    "password", "WorkerPass#2026",
                    "full_name", "Worker Reborn"
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.employee_id").isNotEmpty())
            .andReturn();
        String rebornUserId = objectMapper.readTree(rebornRes.getResponse().getContentAsString())
            .get("id").asText();
        String rebornEmpId = objectMapper.readTree(rebornRes.getResponse().getContentAsString())
            .get("employee_id").asText();

        // Reassign reissuedDeviceUuid to active rebornEmpId so subsequent upload tests succeed
        mockMvc.perform(patch("/api/v1/devices/" + reissuedDeviceUuid + "/assign")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("assigned_employee_id", rebornEmpId))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.assignedEmployeeId").value(rebornEmpId));

        // 14. Missing/expired bearer token on protected routes must return 401 (not 403)
        // so Android OkHttp Authenticator & Admin Panel auto-refresh fire cleanly.
        mockMvc.perform(post("/api/v1/calls")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isUnauthorized());

        // 15. Authenticated single-request /direct-upload completes and verifies recording atomically
        String directCallUuid = UUID.randomUUID().toString();
        String directRecUuid = UUID.randomUUID().toString();
        byte[] directPayload = "direct-upload-audio-bytes-998877".getBytes(StandardCharsets.UTF_8);
        String directSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(directPayload));

        mockMvc.perform(post("/api/v1/calls")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.ofEntries(
                    Map.entry("call_uuid", directCallUuid),
                    Map.entry("device_uuid", reissuedDeviceUuid),
                    Map.entry("phone_number", "+919876543210"),
                    Map.entry("direction", "OUTGOING"),
                    Map.entry("call_state", "COMPLETED"),
                    Map.entry("call_start_utc", now - 20_000),
                    Map.entry("call_answer_utc", now - 15_000),
                    Map.entry("call_end_utc", now),
                    Map.entry("ring_duration_ms", 5_000),
                    Map.entry("connected_duration_ms", 15_000),
                    Map.entry("recording_status", "UPLOAD_PENDING"),
                    Map.entry("recording_uuid", directRecUuid)
                ))))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/recordings/initiate")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.ofEntries(
                    Map.entry("recording_uuid", directRecUuid),
                    Map.entry("call_uuid", directCallUuid),
                    Map.entry("device_uuid", reissuedDeviceUuid),
                    Map.entry("mime_type", "audio/mp4"),
                    Map.entry("audio_source_used", "ACCESSIBILITY_VOICE_RECOGNITION"),
                    Map.entry("capability_state", "ACCESSIBILITY_ASSISTED"),
                    Map.entry("duration_ms", 15_000),
                    Map.entry("file_size_bytes", directPayload.length),
                    Map.entry("sha256_checksum", directSha),
                    Map.entry("encryption_algorithm", "TLS_IN_TRANSIT"),
                    Map.entry("status", "UPLOAD_PENDING")
                ))))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/recordings/" + directRecUuid + "/direct-upload")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .header("X-Content-Sha256", directSha)
                .header("X-File-Size-Bytes", directPayload.length)
                .contentType(MediaType.parseMediaType("audio/mp4"))
                .content(directPayload))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.checksum_verified").value(true))
            .andExpect(jsonPath("$.status").value("VERIFIED"));

        MvcResult directPlay = mockMvc.perform(get("/api/v1/recordings/" + directRecUuid + "/play")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andReturn();
        assertThat(directPlay.getResponse().getContentAsByteArray()).isEqualTo(directPayload);

        mockMvc.perform(get("/api/v1/admin/storage-diagnostics")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ready").value(true))
            .andExpect(jsonPath("$.direct_upload_supported").value(true));

        mockMvc.perform(get("/api/v1/recordings/upload-health")
                .header("Authorization", "Bearer " + reissuedDeviceJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ready").value(true))
            .andExpect(jsonPath("$.direct_upload_supported").value(true));

        // 16. Authenticated chunked upload (/chunk-upload) assembles and verifies large audio safely
        String chunkCallUuid = UUID.randomUUID().toString();
        String chunkRecUuid = UUID.randomUUID().toString();
        byte[] chunk0 = "chunked-audio-head-001122".getBytes(StandardCharsets.UTF_8);
        byte[] chunk1 = "-chunked-audio-tail-334455".getBytes(StandardCharsets.UTF_8);
        byte[] chunkFull = "chunked-audio-head-001122-chunked-audio-tail-334455".getBytes(StandardCharsets.UTF_8);
        String chunkSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(chunkFull));

        mockMvc.perform(post("/api/v1/calls")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.ofEntries(
                    Map.entry("call_uuid", chunkCallUuid),
                    Map.entry("device_uuid", reissuedDeviceUuid),
                    Map.entry("phone_number", "+919876543211"),
                    Map.entry("direction", "INCOMING"),
                    Map.entry("call_state", "COMPLETED"),
                    Map.entry("call_start_utc", now - 10_000),
                    Map.entry("call_answer_utc", now - 8_000),
                    Map.entry("call_end_utc", now),
                    Map.entry("ring_duration_ms", 2_000),
                    Map.entry("connected_duration_ms", 8_000),
                    Map.entry("recording_status", "UPLOAD_PENDING"),
                    Map.entry("recording_uuid", chunkRecUuid)
                ))))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/recordings/initiate")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.ofEntries(
                    Map.entry("recording_uuid", chunkRecUuid),
                    Map.entry("call_uuid", chunkCallUuid),
                    Map.entry("device_uuid", reissuedDeviceUuid),
                    Map.entry("mime_type", "audio/mp4"),
                    Map.entry("audio_source_used", "ACCESSIBILITY_VOICE_RECOGNITION"),
                    Map.entry("capability_state", "ACCESSIBILITY_ASSISTED"),
                    Map.entry("duration_ms", 8_000),
                    Map.entry("file_size_bytes", chunkFull.length),
                    Map.entry("sha256_checksum", chunkSha),
                    Map.entry("encryption_algorithm", "TLS_IN_TRANSIT"),
                    Map.entry("status", "UPLOAD_PENDING")
                ))))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/recordings/" + chunkRecUuid + "/chunk-upload")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .header("X-Chunk-Index", 0)
                .header("X-Total-Chunks", 2)
                .header("X-Content-Sha256", chunkSha)
                .header("X-File-Size-Bytes", chunkFull.length)
                .contentType(MediaType.parseMediaType("audio/mp4"))
                .content(chunk0))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UPLOADING"))
            .andExpect(jsonPath("$.checksum_verified").value(false));

        mockMvc.perform(post("/api/v1/recordings/" + chunkRecUuid + "/chunk-upload")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .header("X-Chunk-Index", 1)
                .header("X-Total-Chunks", 2)
                .header("X-Content-Sha256", chunkSha)
                .header("X-File-Size-Bytes", chunkFull.length)
                .contentType(MediaType.parseMediaType("audio/mp4"))
                .content(chunk1))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("VERIFIED"))
            .andExpect(jsonPath("$.checksum_verified").value(true));

        MvcResult chunkPlay = mockMvc.perform(get("/api/v1/recordings/" + chunkRecUuid + "/play")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andReturn();
        assertThat(chunkPlay.getResponse().getContentAsByteArray()).isEqualTo(chunkFull);

        // 17. Bulk delete recordings: MANAGER forbidden, ADMIN/SUPER_ADMIN deletes selected & prevents playback
        mockMvc.perform(post("/api/v1/recordings/bulk-delete")
                .header("Authorization", "Bearer " + mgrAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "recording_uuids", java.util.List.of(directRecUuid, chunkRecUuid)
                ))))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/recordings/bulk-delete")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "recording_uuids", java.util.List.of(directRecUuid, chunkRecUuid, "missing-rec-id")
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.deleted_count").value(2))
            .andExpect(jsonPath("$.skipped_legal_hold.length()").value(0))
            .andExpect(jsonPath("$.failed_ids[0]").value("missing-rec-id"));

        mockMvc.perform(get("/api/v1/recordings/" + directRecUuid + "/play")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isNotFound());

        // 18. Deactivating a user hides their recordings from list & blocks new uploads from their device
        mockMvc.perform(put("/api/v1/users/" + rebornUserId)
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("active", false))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(post("/api/v1/calls")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.ofEntries(
                    Map.entry("call_uuid", UUID.randomUUID().toString()),
                    Map.entry("device_uuid", reissuedDeviceUuid),
                    Map.entry("phone_number", "+919888888888"),
                    Map.entry("direction", "OUTGOING"),
                    Map.entry("call_state", "COMPLETED"),
                    Map.entry("call_start_utc", now - 3_000),
                    Map.entry("ring_duration_ms", 1_000),
                    Map.entry("connected_duration_ms", 2_000),
                    Map.entry("recording_status", "UPLOAD_PENDING")
                ))))
            .andExpect(status().isForbidden());

        // 19. Delete All recordings: MANAGER forbidden, ADMIN deletes remaining non-legal-hold recordings
        mockMvc.perform(post("/api/v1/recordings/delete-all")
                .header("Authorization", "Bearer " + mgrAccess))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/recordings/delete-all")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.deleted_count").value(1));

        mockMvc.perform(get("/api/v1/recordings")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(0));

        // 20. Enrollment tokens list/delete/delete-all and device delete/bulk-delete
        MvcResult spareTokenRes = mockMvc.perform(post("/api/v1/devices/enrollment-tokens")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "device_code", "DEV-TEMP-99",
                    "expires_in_minutes", 30
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String spareToken = objectMapper.readTree(spareTokenRes.getResponse().getContentAsString())
            .get("enrollment_token").asText();

        MvcResult tokensListRes = mockMvc.perform(get("/api/v1/devices/enrollment-tokens")
                .header("Authorization", "Bearer " + mgrAccess))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode tokensJson = objectMapper.readTree(tokensListRes.getResponse().getContentAsString());
        String spareTokenId = null;
        for (JsonNode t : tokensJson) {
            if ("DEV-TEMP-99".equals(t.get("device_code").asText())) {
                spareTokenId = t.get("id").asText();
                assertThat(t.get("status").asText()).isEqualTo("ACTIVE");
            }
        }
        assertThat(spareTokenId).isNotBlank();

        // MANAGER cannot delete tokens or devices
        mockMvc.perform(delete("/api/v1/devices/enrollment-tokens/" + spareTokenId)
                .header("Authorization", "Bearer " + mgrAccess))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/devices/enrollment-tokens/delete-all")
                .header("Authorization", "Bearer " + mgrAccess))
            .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/devices/" + reissuedDeviceUuid)
                .header("Authorization", "Bearer " + mgrAccess))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/devices/bulk-delete")
                .header("Authorization", "Bearer " + mgrAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "device_uuids", java.util.List.of(reissuedDeviceUuid)
                ))))
            .andExpect(status().isForbidden());

        // ADMIN deletes the unused token and enrollment with it fails
        mockMvc.perform(delete("/api/v1/devices/enrollment-tokens/" + spareTokenId)
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/devices/enroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "enrollment_token", spareToken,
                    "device_uuid", UUID.randomUUID().toString(),
                    "device_code", "DEV-TEMP-99",
                    "manufacturer", "Google",
                    "model", "Pixel 9",
                    "android_version", "15",
                    "api_level", 35,
                    "app_version", "1.0.0",
                    "consent_accepted", true,
                    "consent_policy_version", "2026.1"
                ))))
            .andExpect(status().isUnauthorized());

        // Enroll a second spare device to exercise bulk-delete separately from single delete
        MvcResult bulkTokenRes = mockMvc.perform(post("/api/v1/devices/enrollment-tokens")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "device_code", "DEV-BULK-02",
                    "expires_in_minutes", 30
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String bulkToken = objectMapper.readTree(bulkTokenRes.getResponse().getContentAsString())
            .get("enrollment_token").asText();
        String bulkDeviceUuid = UUID.randomUUID().toString();
        mockMvc.perform(post("/api/v1/devices/enroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "enrollment_token", bulkToken,
                    "device_uuid", bulkDeviceUuid,
                    "device_code", "DEV-BULK-02",
                    "manufacturer", "Google",
                    "model", "Pixel 8",
                    "android_version", "15",
                    "api_level", 35,
                    "app_version", "1.0.0",
                    "consent_accepted", true,
                    "consent_policy_version", "2026.1"
                ))))
            .andExpect(status().isOk());

        // Single delete device revokes access and hides device
        mockMvc.perform(delete("/api/v1/devices/" + reissuedDeviceUuid)
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/devices/" + reissuedDeviceUuid)
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/devices/heartbeat")
                .header("Authorization", "Bearer " + reissuedDeviceJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "device_uuid", reissuedDeviceUuid,
                    "battery_level", 85,
                    "network_type", "WIFI",
                    "available_storage_bytes", 12_000_000_000L,
                    "app_version", "1.0.0",
                    "android_version", "15",
                    "recording_capability", "MIC_FALLBACK",
                    "pending_upload_count", 0,
                    "timestamp_utc", System.currentTimeMillis()
                ))))
            .andExpect(status().isNotFound());

        // Bulk delete remaining device
        mockMvc.perform(post("/api/v1/devices/bulk-delete")
                .header("Authorization", "Bearer " + adminAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "device_uuids", java.util.List.of(bulkDeviceUuid, "nonexistent-device-id")
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.deleted_count").value(1));

        mockMvc.perform(get("/api/v1/devices")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(0));

        // Delete all remaining enrollment tokens
        mockMvc.perform(post("/api/v1/devices/enrollment-tokens/delete-all")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.deleted_count").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        mockMvc.perform(get("/api/v1/devices/enrollment-tokens")
                .header("Authorization", "Bearer " + adminAccess))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
    }
}

