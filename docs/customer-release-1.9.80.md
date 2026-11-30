# Published customer release 1.9.80 / 116

Published November 30, 2026 (America/Chicago). Improves progressive DLNA movie casting with a protected LAN relay, provider headers/redirect handling, HEAD fallback, seeking and sender connection handoff. The sender must stay connected to Wi-Fi. See customer-candidate-1.9.80.md for scope and hardware limitations.

Validation completed:

- 47 unit tests passed, zero failures/errors/skips. Both brandedSideloadRelease and sideloadRelease built successfully, including release vital lint. Log: `output/customer-1.9.80-release-build.txt`.
- The real controller/service integration scenario passed on the physical Samsung tablet and testing Shield: direct 500/716 reproduction, protected redirect movie decoding, starting at saved position, seeking, movie replacement, old capability URL rejection, Stop and failed-cast local playback recovery. Logs: `output/cast-vod-tablet.txt`, `output/cast-vod-shield.txt`.
- Branded, sideload and copied customer APK signatures were independently verified against the established certificate SHA256 `e2b654b0f189594c60e9e2f4abc24fb82e02d88a8b31243f53249dd550fc9470`.
- The signed branded release upgraded the testing Shield successfully; package reports version 1.9.80 / 116 and reopened into fullscreen playback. Screenshot: `output/customer-1.9.80-shield.png`.
- Anonymous Linux checks verified the public updater feed, apex/www page version and immutable APK link, and both public site and immutable GitHub APK bytes. Evidence: `output/customer-1.9.80-publish-verification.json`, verified 2026-11-30T23:33:41Z.

Public customer APK: 10,978,642 bytes; SHA256 `9fb595c24926bbba5bcbd9a6a4443eef1e01fe0935840541b15a5c28a278d34d`.

Artifact commit: `f3f926546f38b0f84f7691d9ca556533b8d5e3d5`.
Source/metadata publication commit: `d796461`.
Cloudflare deployment version: `6856f668-e9d2-469a-83c4-c01954f26370`.
Deployment log: `output/customer-1.9.80-cloudflare-deploy.txt`.

Available through the customer download page and in-app updater. KrankyFrog's actual OLED TV still needs a retry; its codec compatibility was not established by local tests. No Google Play/Samsung upload or Discord message was performed. Recorder preview remains 0.2.1. Unrelated IDE and signing-configuration work was preserved.
