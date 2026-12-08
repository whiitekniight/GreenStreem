# GreenStreem customer update 1.9.88 / 124

Published December 7, 2026.

## Changes

- Improved duration discovery and seeking for long MPEG-TS recordings in local, NAS, USB, and GreenStreem Server playback. Added 10-second back and 30-second forward controls to local replay.
- Recording casts now have a stable per-recording identity, report the media type from the saved file, and retry Google Cast route selection when a TV does not connect on the first attempt.
- Updated the customer download page and in-app update feed.

## Release verification

- `:app:assembleBrandedSideloadRelease` and `:app:assembleSideloadRelease` completed successfully, including release vital lint.
- Both APKs verify with the existing customer signing certificate SHA-256 `e2b654b0f189594c60e9e2f4abc24fb82e02d88a8b31243f53249dd550fc9470`.
- Branded APK package/version: `com.example.greenstreem`, 1.9.88 / 124.
- Customer APK SHA-256: `531232A6DCB1895F9109F0D46BD180FE1E22F87A9D56D833A9E735E9C5EFD974`.
- The Samsung tablet was not connected during this release, so hands-on seek and TV-format checks remain unverified. Recording casts are not transcoded; TVs can still reject media codecs they do not support.

This is the branded customer download release. Google Play is unchanged.
