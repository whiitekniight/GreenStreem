# Customer validation 1.9.77 / 113

Built and installed on the physical Galaxy SM-S938U1 on November 29, 2026. Existing customer data was preserved.

The old live-TV player bounds were [96,90][2196,1080] in a 2340x1080 window. The new player container, PlayerView and content frame all measure [0,0][2340,1080]. The live-channel screenshot confirms the top and side offsets are removed. The guide remains inset around the cutout and system buttons, and its preview continues playing.

An isolated physical-phone test passed landscape, portrait and reverse-landscape video/window bounds equality and repeated combined cutout/system-bar insets without accumulating margins. All 45 unit tests, both customer release builds and vital lint passed.

Branded, sideload and copied customer APK certificates were independently verified against e2b654b0f189594c60e9e2f4abc24fb82e02d88a8b31243f53249dd550fc9470.

Installed branded/customer artifact SHA256: 5e7588aa1bce8bfabd61ee3582a1588e91e26cff9b0dc1813899f51d43423962.

Evidence: output/phone-fullscreen-before.png, output/phone-fullscreen-after.png, output/phone-fullscreen-after.xml, output/phone-fullscreen-guide.png, output/phone-fullscreen-instrumentation.txt, output/customer-1.9.77-release-build.txt.

Public release is pending. Automatic approval review rejected both the combined publication command and a local preparation command for the updater/download-page metadata with "blocked by policy" and no further reason. The live updater remains 1.9.76. No public publication was verified or claimed.
