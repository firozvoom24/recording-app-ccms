# Recording V2 pilot

The main branch remains V1. This test branch adds device-local, opt-in post-capture PCM gain with clipping protection using Android's built-in codecs. It does not change capture sources, permissions, consent, policy, encryption, upload API, or signing. No VoIP or paid SDK.

## Test with consent

1. Build/install this branch with the same application ID and existing signing setup.
2. Open the agent screen. The V2 audio enhancement switch is OFF by default. With V1, make a short consented test call and check the existing recording/upload.
3. Enable V2 and make an equivalent 20–60 second consented call on the same device. Compare the recording in the existing admin playback. Repeat on each device/OS and input route used in production.
4. The on-device "Last V2 attempt" reports applied, skipped, failed or V1 fallback. V2 operates only on completed, valid recordings at most 120 seconds long; the conversion has a four-second processing budget. Longer calls, incompatible codecs, a bad output or a failed enhanced-file encryption fall back to the original V1 audio. The original is retained until enhanced-file encryption succeeds.
5. Turn the switch OFF to return to V1 on the next call. No app reinstall or database change is necessary to switch the mode.

## Limitations

This is gain enhancement, not speaker separation, a native dialer integration or a new capture engine. It cannot reconstruct speech that the OS never made available, and a non-silent mono recording does not establish that both participants are audible. The separate native-dialer file-import pilot and third-party capture engines are not included. Do not disable OS privacy restrictions or use the app without appropriate notice and consent of call participants. The Android codec path must be validated on real devices before production use.

Build/test with the existing Android Studio/Gradle setup, SDK 36.1, and project signing files. Run `./gradlew :app:testDebugUnitTest :app:assembleDebug` (or the equivalent Windows Gradle wrapper) where configured.
