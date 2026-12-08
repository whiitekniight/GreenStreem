# GreenStreem Customer Release 1.9.86

## Release contents

- Android customer APK: version 1.9.86, versionCode 122, package `com.example.greenstreem`.
- Windows and Linux recorder preview: version 0.3.0.
- Recording management screen supports editing and cancelling schedules, one-time/weekly/weekdays/daily repeats, and 0–30 minute start/end padding.
- Recorded playback supports casting and seeking; live playback recovery was updated.

## Artifact verification

- APK SHA-256: `7B07180668686A5E546BE335CBD8CBB96727AB050106ED98896424439C20202F`
- APK signer SHA-256: `e2b654b0f189594c60e9e2f4abc24fb82e02d88a8b31243f53249dd550fc9470`
- Windows recorder ZIP SHA-256: `3344EA89BA36DB46A0DA392141FB881EAF16F7B809F1832FF558AF6482AE4333`
- Linux recorder archive SHA-256: `9E065447A7FEA3BDBE3B2401B8C082F4D3FB5E6A715A042FA61F01870C27CF73`
- Branded and unbranded customer APKs built successfully and share the established customer signing certificate.
- The branded sideload unit-test task failed because its Gradle test executor exited unexpectedly; the release APK assembly completed successfully.

## Customer delivery

- APK: `https://greenstreemlabs.com/downloads/greenstreem-customer.apk`
- Windows Recorder: `https://greenstreemlabs.com/downloads/greenstreem-recorder-windows.zip`
- Linux Recorder: `https://greenstreemlabs.com/downloads/greenstreem-recorder-linux.tar.gz`
- Update feed: `https://raw.githubusercontent.com/whiitekniight/GreenStreem/main/updates/update.json`
