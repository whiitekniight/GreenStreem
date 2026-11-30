# Customer casting fix 1.9.80 / 116

KrankyFrog's November 29 Discord report showed the `65" OLED` renderer rejecting movie loading with `SetAVTransportURI (500/716)`. The report did not establish a codec problem or the TV's brand. The remote television is unavailable for direct testing here.

Progressive DLNA movies now use a temporary, capability-protected LAN relay. GreenStreem preserves the provider's request headers, follows HTTP/HTTPS redirects, handles providers that reject HEAD, and forwards byte ranges for seeking. It streams the original movie without downloading the entire file or transcoding. The sending device must remain connected to Wi-Fi. Existing HLS/DASH, Google Cast, live-stream and recording paths retain their existing behavior.

The local movie player releases its provider connection before the TV handoff. Replacing a movie closes the old relay's upstream requests; the previous capability URL is revoked. A failed cast restores local playback. DLNA resource/metadata rejection gets one retry with empty metadata before Play, using the same resource URI. LAN routing runs off the Android main thread.

Validation: the isolated Android instrumentation fixture reproduces direct movie access rejection with HTTP 500 / UPnP 716, then uses the real controller and foreground relay service with a strict simulated renderer and a real ExoPlayer decoder. On the physical Samsung tablet it passed protected headers, redirect and HEAD fallback, playback from 30 seconds, seeking, replacing a movie, rejecting the stale URL, Stop, and recovery to local playback after a failed source. The fixture clears preferences only in its separate `.feedbackcheck` application. Production preferences are preserved. Evidence: `output/cast-vod-tablet.txt`.

The same full instrumentation scenario also passed on the physical testing Shield (`192.168.1.160`); evidence: `output/cast-vod-shield.txt`.

These tests establish the sender/relay behavior; KrankyFrog must retry the update on his actual OLED television. The fix does not expand a television's supported codecs.
