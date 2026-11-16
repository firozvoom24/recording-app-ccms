# CCMS Environment Assessment, Implemented Deliverables & Blocker Register

## 1. Environment Assessment
- **Execution Workspace**: Cloud Android Applet Container (`compileSdk = 36`, `minSdk = 24`, `targetSdk = 36`, Gradle + Kotlin 2.2.10 + Jetpack Compose).
- **Unavailable Infrastructure in Container**:
  - No physical Android handset or ADB/Android Emulator access.
  - No OEM platform signing certificate or `/system/priv-app` system image.
  - No live MySQL 8.0 instance, Azure Blob Storage account/SAS credentials, or hosted Spring Boot / Laravel backend server.
  - Note: Prompt Section 3B specifies PHP 8.3 / Laravel 12 while Sections 6, 10, and 15 specify Java / Spring Boot; requires clarification from project owner before backend service deployment.

## 2. Implemented & Verified Components (Android Application — `CCMS Agent`)
- **Identity & Compliance**: Explicit employee consent ledger (`DPDP-CCMS-2026.1`), `allowBackup="false"`, HTTPS-enforced `network_security_config.xml`, transparent foreground service notification.
- **Phase 1 Recording Feasibility Engine**: Real `DeviceCompatibilityInspector` exposing `SUPPORTED`, `UNSUPPORTED`, `PERMISSION_REQUIRED`, `OEM_INTEGRATION_REQUIRED`, `TESTING_REQUIRED`, `RECORDING_FAILED`, plus shareable Markdown report. Refuses to fabricate two-way cellular recording via `MIC`.
- **Call Detection**: Deterministic `CallStateMachine`, `CcmsCallScreeningService`, `PhoneStateReceiver` (`PHONE_STATE`, `BOOT_COMPLETED`), and API 31+ `CallMonitorService` (`TelephonyCallback`), separating ring duration from connected duration.
- **Local Room Persistence**: `CcmsDatabase` (v2 with `MIGRATION_1_2`) containing `DeviceEntity`, `CallEntity`, `RecordingEntity`, `SyncQueueEntity`, `ConfigurationEntity`, `AuditEntity`, indexes, foreign keys, and `@Transaction` atomic persistence.
- **Encrypted Audio Storage**: `AndroidKeystoreCryptoProvider` + `EncryptedAudioStorage` storing AES-256-GCM encrypted files under `files/recordings/YYYY/MM/{recording_uuid}.enc`, computing SHA-256 checksums, verifying GCM integrity, and enforcing the 4-condition purge guard.
- **Networking & WorkManager Sync**: Retrofit + OkHttp + Moshi client for `/devices/enroll`, `/auth/refresh`, `/devices/heartbeat`, `/devices/config`, `/calls`, `/recordings/initiate`, `/upload-authorize`, `/complete`, plus `AzureBlobUploader`, `SyncWorker`, `HeartbeatWorker`, and `RetentionCleanupWorker`.

## 3. Explicitly BLOCKED Items (Per Absolute Development Rules)
1. **Two-Way Cellular Audio Recording on Standard Devices (`BLOCKED — OEM_INTEGRATION_REQUIRED`)**:
   - *Reason*: Android 10+ restricts `VOICE_CALL` to `CAPTURE_AUDIO_OUTPUT` (`signature|privileged`). Device Owner does not grant this permission.
   - *Required to Unblock*: OEM platform signing certificate / `/system/priv-app` provisioning + physical handset testing.
2. **Physical Hardware Cellular Call E2E Verification (`BLOCKED`)**:
   - *Reason*: No ADB or physical cellular SIM hardware in container.
   - *Required to Unblock*: Install debug/release APK on target company Android phone with active SIM.
3. **Live Backend Runtime, MySQL 8 Server, Azure Blob Storage & React Admin Deployment (`BLOCKED` in Android-only container)**:
   - *Reason*: Container builds/verifies the Android Gradle `:app` target only; no database server, Azure storage credentials, or backend/React server process is provisioned here. OpenAPI (`docs/openapi-ccms-v1.yaml`) and MySQL DDL (`docs/V1__ccms_schema.sql`) contracts are provided ready for server deployment, and the Android app accepts any live HTTPS endpoint during enrollment.
