# CCMS Phase 1: Device Compatibility & Call Recording Feasibility Report

## 1. Executive Technical Finding

On standard unprivileged Android 10+ (API 29–36) devices, **automatic two-way cellular call recording is RESTRICTED by the Android OS security model**.

Specifically:
- `MediaRecorder.AudioSource.VOICE_CALL` (4), `VOICE_UPLINK` (2), and `VOICE_DOWNLINK` (3) require `android.permission.CAPTURE_AUDIO_OUTPUT`.
- `CAPTURE_AUDIO_OUTPUT` has protection level `signature|privileged` — it **cannot** be granted via runtime permission dialogs, `adb shell pm grant`, or **Android Enterprise Device Owner** (`DevicePolicyManager`) provisioning.
- Using `MediaRecorder.AudioSource.MIC` captures only local microphone audio (and often fails or receives silenced/echo-cancelled downlink during cellular calls). Per CCMS Absolute Development Rules, microphone-only audio **must never** be misrepresented as two-way cellular call recording.

## 2. Capability State Machine (`RecordingCapabilityState`)

The Android `DeviceCompatibilityInspector` evaluates hardware, runtime permissions, and privileged OS grants to expose one of six explicit states:

| State | Trigger Condition | App Behavior |
|---|---|---|
| `UNSUPPORTED` | `PackageManager.FEATURE_TELEPHONY == false` | Recording disabled; reason logged |
| `PERMISSION_REQUIRED` | Missing `READ_PHONE_STATE` or `RECORD_AUDIO` | Prompts user via Compose `RequestMultiplePermissions` |
| `OEM_INTEGRATION_REQUIRED` | Telephony & runtime permissions present, `CAPTURE_AUDIO_OUTPUT` denied | **BLOCKED**: Logs call metadata; persists `NOT_AVAILABLE` recording status with explicit blocker reason |
| `TESTING_REQUIRED` | `CAPTURE_AUDIO_OUTPUT` granted (system-signed/priv-app), live 2-way test unverified | Requires incoming & outgoing cellular verification |
| `SUPPORTED` | `CAPTURE_AUDIO_OUTPUT` granted AND 2-way hardware audio verified | Enables `VOICE_CALL` AAC/MPEG-4 recording + AES-256-GCM encryption |
| `RECORDING_FAILED` | `MediaRecorder` / container / duration integrity failure | Persists `FAILED` status & diagnostic error |

## 3. Exact Dependencies Required to Unblock Two-Way Cellular Recording

To transition `OEM_INTEGRATION_REQUIRED` -> `SUPPORTED` on company-owned Android devices:

1. **Selected Target Hardware**: Specify target OEM & model (e.g., Samsung Knox enterprise device, Zebra, Motorola, or AOSP custom ROM).
2. **Privileged System Deployment (Path A — Recommended)**:
   - Install APK in `/system/priv-app/CcmsAgent/` signed with the OEM's platform certificate, **AND**
   - Whitelist `android.permission.CAPTURE_AUDIO_OUTPUT` in `/etc/permissions/privapp-permissions-ccms.xml`.
3. **OEM Enterprise SDK / Carrier IMS (Path B)**:
   - Integrate vendor-authorized call recording SDK (where supported by OEM enterprise partnership) or carrier-side SIPREC/IMS recording linked by Call UUID.
4. **Physical Hardware Verification**:
   - Execute incoming and outgoing cellular calls on target SIM/network and inspect both uplink and downlink channels in the decrypted `.m4a` artifact.
