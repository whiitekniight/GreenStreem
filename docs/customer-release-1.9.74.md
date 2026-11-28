# Customer release 1.9.74 / Recorder preview 0.2.1

Published November 28, 2026 (America/Chicago).

Android versionCode 110 / versionName 1.9.74. Windows and Linux recorders preview 0.2.1.

Customer page: https://greenstreemlabs.com/

Updates recording replay, live casting recovery, compact recordings, navigation-safe movie actions, and mobile rotation. Recorder 0.2.1 continues writing to writable network storage if free-space metadata is unavailable, while preserving real write failures and low-space protection. Website setup instructions now use Recordings → Options → Computer recorder.

## Verified public artifacts

| File | SHA256 |
| --- | --- |
| [greenstreem-customer.apk](https://greenstreemlabs.com/downloads/greenstreem-customer.apk) | `9ae1e312f95911db188bdc6d2b8a0a77c8aa860f17546e165e0e9206f142fd15` |
| [greenstreem-recorder-windows.zip](https://greenstreemlabs.com/downloads/greenstreem-recorder-windows.zip) | `f0452bb57c9ee7d012022c7d3f79b40f643079b800d0035e7e808a34e5c2822b` |
| [greenstreem-recorder-linux.tar.gz](https://greenstreemlabs.com/downloads/greenstreem-recorder-linux.tar.gz) | `d6996c08d7e74144c403625490eb77a1e0a71d20962bebebc1f06f98da102b00` |

All three full public downloads returned HTTP 200 and matched the tested packages. Both apex and www pages advertise the correct versions. The normal public GitHub updater feed advertises 110 / 1.9.74 and uses immutable artifact commit `2d1813552a7666d072e5dd792615947757ed111b`; that APK also matched the tested hash.

Cloudflare greenstreem-downloads version: `bd5fb40b-d0d0-4426-a653-562db88e400c`.

Public APK certificate SHA256: `e2b654b0f189594c60e9e2f4abc24fb82e02d88a8b31243f53249dd550fc9470`. Branded, sideload and customer signing were independently verified.

Release checks: 45 Android unit tests, branded and sideload release builds and vital lint passed. The published APK is the exact signed candidate already installed and tested on Samsung tablet SM-X528U, with existing data preserved. Prior candidate validation includes physical tablet → testing Shield 192.168.1.160 native casting, repeated redirect/EOF recovery, recording replay, rotation/insets and TV emulator regressions. See customer-candidate-1.9.74.md for detailed coverage and limitations.

Windows recorder tests: 16 passed / one platform-inapplicable skip. Linux: all 17 passed, plus desktop/API smoke. Public Windows ZIP and Linux TAR validated before publication.

No Google Play submission or Discord message was performed for this customer-download release.

Machine-readable verification: output/customer-1.9.74-publish-verification.json. Build log: output/customer-1.9.74-release-build.txt. Deployment log: output/customer-1.9.74-cloudflare-deploy.txt.
