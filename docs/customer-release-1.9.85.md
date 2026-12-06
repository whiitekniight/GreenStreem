# Published customer release 1.9.85 / 121

Published December 6, 2026. Pressing Android Home now saves VOD resume progress, stops live-pause buffering and playback, and closes the GreenStreem player task.

Validation:
- assembleBrandedSideloadRelease completed successfully.
- Signing certificate matches the established GreenStreem customer certificate: e2b654b0f189594c60e9e2f4abc24fb82e02d88a8b31243f53249dd550fc9470.
- Installed as an upgrade on the first testing Shield at 192.168.1.160; Android reports version 1.9.85 / 121. The Home-button behavior was not exercised with an active stream during this release.
- Public update feed and both customer download page hostnames advertise 1.9.85. The public APK and immutable GitHub APK both match the built package: 10,978,654 bytes, SHA-256 8F6B3BAA593A3A648D2465F30C5782EE388188C04D0AE78290A1129EE29A70A6.
- Verification details: output/customer-1.9.85-publish-verification.json.

The branded customer APK and in-app update feed are live. This is separate from Google Play; the Play Store version remains unchanged for now.
