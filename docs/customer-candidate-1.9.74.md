# GreenStreem 1.9.74 (110) candidate — November 28, 2026

Status: signed candidate installed over the existing customer app on Samsung SM-X528U (R5GL65VKQ4K), app data preserved. MainActivity confirmed resumed. Published to customer downloads and the in-app update feed on November 28, 2026. See customer-release-1.9.74.md for public verification. Discord and Play Store unchanged.

## Fixes

- Computer recording action menus keep Play visible when a recording has an error/detail message. Details are a separate action. Completed weekly recordings can replay without cancelling future repeats.
- Recorder 0.2.1 treats a failed free-space metadata query as optional, while preserving real write failures and low-space protection. Previously saved partial files remain replayable.
- Live casting reconnects to the original provider address after EOF/network failure, renewing redirect links. Output timestamps, rolling segments and discontinuities continue across reconnects. Sequential live input does not perform finite-file duration seeks. Audio stalls and missing progress are bounded; failed/ended casts clear state and return local playback. Relay cleanup runs off the UI thread.
- Recordings reserves most of the screen for the library; storage, shared recordings, computer setup and help are under Options. Refresh preserves scroll position.
- Movie actions opened through Search/details stay above system navigation and scroll horizontally on narrow displays. Phone/tablet activities follow device rotation; TV devices remain landscape. Main and recording playback screens retain their instances across rotation; poster columns resize.

## Verification

- 45 Android unit tests: zero failures/errors. Signed release build and vital lint passed.
- Samsung tablet: authenticated computer-file replay from an entry with an error detail; Play/details chooser; local/remote weekly schedules; scroll preservation; portrait/landscape list occupies at least half the content; navigation-safe movie actions; guide header/cursor; DLNA retune/rapid selection and Stop clears casting state; VOD skip and subtitle controls.
- Samsung tablet to testing Shield 192.168.1.160: native Cast PLAYING channels 1 → 2 → 4 in the same session; repeated selection preserves the media session. Front-room Shield untouched.
- Synthetic finite TS/redirect source: repeated original-URL renewal, new TS segments, forward segment sequence and discontinuity publication on the tablet. This caught and corrected finite-length duration-seek stalling.
- TV emulator: guide, retune/Stop, VOD seeking/subtitle navigation, short Back and held Back to Home passed.
- Recorder: Windows 17 tests (16 passed, one platform-inapplicable skip); Linux all 17 passed; Linux desktop/API smoke passed. Windows bundled application rebuilt.
- Phone emulator: insufficient storage; temporary storage threshold allowed installation, but instrumentation did not complete. Test packages removed and original threshold restored. No physical phone connected.

KrankyFrog's own provider, NAS and TV have not been directly retested. Cast source recovery was reproduced with synthetic media, and native playback checked on the named Shield.

## Local artifacts

Original tested candidates in output/five-fixes/; identical packages are now published on customer downloads:

- greenstreem-customer-1.9.74.apk — SHA256 9ae1e312f95911db188bdc6d2b8a0a77c8aa860f17546e165e0e9206f142fd15
- greenstreem-recorder-windows-0.2.1.zip — SHA256 f0452bb57c9ee7d012022c7d3f79b40f643079b800d0035e7e808a34e5c2822b
- greenstreem-recorder-linux-0.2.1.tar.gz — SHA256 d6996c08d7e74144c403625490eb77a1e0a71d20962bebebc1f06f98da102b00

APK signer SHA256: e2b654b0f189594c60e9e2f4abc24fb82e02d88a8b31243f53249dd550fc9470.

Detailed results: output/five-fixes/verification.json and adjacent tablet screenshots; output/five-fixes-*-verified.txt, output/five-fixes-tablet-recovery-final.txt, output/five-fixes-tablet-shield-native.txt, output/five-fixes-signed-candidate-build.txt.
