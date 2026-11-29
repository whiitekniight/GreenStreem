# Customer release 1.9.76 / 112

Published November 29, 2026 (America/Chicago).

Fixes missing Start Now after reopening a series episode. Startup restored the video but discarded the next-episode queue, so crossing the final-ten-second threshold could never show the prompt. The private queue is now retained per provider/account and restored by matching episode key and source URL. Existing 1.9.75 cached catalogs are recovered. Seeking reevaluates the prompt and activity resume restarts its progress checks. The ten-second threshold is unchanged.

If an older session has neither a queue nor a cached catalog, select the episode once from its series list after updating. Subsequent restarts retain its queue.

## Verification

- Physical testing Shield 192.168.1.160: reproduced the old failure (fresh playback showed the prompt; reopening lost the queue). The fixed suite passed fresh/reopened playback, a seek from 20 seconds remaining through the ten-second threshold, Start Now playing the following episode, migration from the prior cached catalog, and isolation from another provider/account.
- Exact signed customer APK installed on the testing Shield preserving existing data; MainActivity resumed with 1.9.76 / 112. Front-room Shield was not changed directly.
- Branded and sideload release builds, vital lint and all 45 unit tests passed.
- Branded, sideload and customer APK certificates independently match e2b654b0f189594c60e9e2f4abc24fb82e02d88a8b31243f53249dd550fc9470.
- Anonymous public APK and immutable GitHub artifact downloads match the exact Shield-installed APK: SHA256 4a0026a81a6b28957c496a84b2b2059ad9d69b643f5316a7c4ec409faeb7fe51 (10,962,203 bytes).
- Public updater feed reports 112 / 1.9.76. Apex and www pages show 1.9.76 with the same immutable artifact URL.

Artifact commit: 20df10d9a1626de9e3ee57c446eae4e824233cd7.
Cloudflare version: 0110671c-9081-4a92-90f7-9db82dec8536.
Build log: output/customer-1.9.76-release-build.txt.
Before/after device logs: output/next-episode-shield-before.txt and output/next-episode-1.9.76-shield.txt.
Public verification: output/customer-1.9.76-publish-verification.json.

Recorder preview 0.2.1 remains current. No Google Play or Samsung/Tizen upload, or new Discord post, was performed.
