# Customer release 1.9.75 / 111

Published November 29, 2026 (America/Chicago).

Customer page: https://greenstreemlabs.com/

Adds temporary live pause and rewind up to 30 minutes, Resume, Go Live, rewind 30 seconds, touchscreen controls and remote Play/Pause. The first-pause explanation is shown once per device, with help retained in Playback Settings. No bitrate or storage figures appear in viewing controls. Changing channels or ending the viewing session clears temporary video; available storage and stream compatibility can shorten or disable buffering. Casting pause remains receiver-dependent.

Also fixes playing-channel highlighting during guide navigation and series loading/playback error recovery.

## Verification

- Both signed release flavors and vital lint passed. All 45 unit tests passed.
- Physical Samsung SM-X528U: full feedback suite passed. Exact signed customer APK installed preserving data; real saved-channel startup, touch pause and native media-key resume verified.
- Android TV emulator: final focused remote pause/resume, Go Live, raw TS, startup capture, channel cleanup, rolling retention and low-storage checks passed. Prior complete suite covered series recovery and guide recycling.
- Retention was tested with an accelerated window using the same eviction code, not a full 30-minute wall-clock run. KrankyFrog's own provider and casting receiver were not directly retested.
- Branded, sideload and copied customer APK certificates independently match e2b654b0f189594c60e9e2f4abc24fb82e02d88a8b31243f53249dd550fc9470.
- Anonymous public APK and immutable GitHub artifact downloads match the exact tablet-installed APK: SHA256 e6e80e68d4ae8e8a1ff79c74e7c1ffc076935d0ac47c367e55831fe2fdf80737 (10,962,209 bytes).
- Public updater feed reports 111 / 1.9.75. Apex and www pages show the current version and immutable artifact link.

Artifact commit: 662783c0d2d4c48a5f06e9d54d5b435deafcb972.
Cloudflare version: 507c862f-ab79-4ee6-822f-87b6d683dc5e.
Verification: output/customer-1.9.75-publish-verification.json.
Build: output/latest-feedback-1.9.75-publish-build.txt.
Device suites: output/latest-feedback-1.9.75-R5GL65VKQ4K-verified.txt and output/latest-feedback-1.9.75-tv-remote-final.txt.

Recorder preview 0.2.1 remains current. Google Play and submitted Samsung/Tizen builds were not changed. No Discord message was sent.
