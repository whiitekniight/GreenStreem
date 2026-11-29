# GreenStreem 1.9.75 / 111 candidate

Status: signed candidate installed on Samsung SM-X528U with existing data preserved. Public-release verification is recorded separately.

## Customer changes

- Live TV pause and rewind while watching inside GreenStreem, retaining up to 30 minutes of temporary video. Resume, rewind 30 seconds, or choose Go Live. Changing channels or ending the session clears the buffer. Device stays on and connected; low storage or unsupported source formats can reduce or disable buffering. Casting pause still depends on the receiving TV.
- Playback controls show no storage or bitrate figures. Storage help and current-channel measurements are available only in Playback Settings. A short first-pause explanation distinguishes temporary video from saved recordings/NAS recording.
- The active channel and airing program retain their playing highlight while the navigation outline moves. Recycled rows and channel changes update both independently.
- Series opened from Search recover through the playlist after HTTP, malformed-response, empty-episode or timed-out API failures. Unexpected optional metadata no longer prevents episode loading. A selectable retry replaces indefinite loading.
- Episode/movie playback errors show Retry and Episodes/Back. Prolonged VOD buffering is bounded instead of leaving an unexplained black screen.

## Implementation limits

The temporary archive lives in the app's private cache, with a 2 GiB cap, a 500 MiB free-space reserve and a 1,800-second retention window. TS bytes and multiplexed HLS segments retain the source codecs. Unsupported HLS rendition/protection structures fall back to direct playback. No new saved recording or NAS file is created. A foreground notification keeps capture active during an interruption and offers Clear buffer.

The local HTTP endpoint binds only to 127.0.0.1 and uses an unguessable per-session path. No buffer is exposed on the home network. Source credentials remain within the existing local configuration and request path.

## Verification

Synthetic provider checks on Samsung SM-X528U passed Search → series → episode, a deliberate HTTP 404 with successful playback after Retry, malformed optional metadata, HTTP/JSON/20-second timeout fallback, error/retry UI, playing-row recycling, native buffered playback, touchscreen controls, pause/resume/Go Live, raw TS playback, channel change cleanup, low-storage fallback and rolling retention. Xtream startup was checked for entering the selected channel's capture path. Log: output/latest-feedback-1.9.75-R5GL65VKQ4K-verified.txt.

The exact signed customer APK was installed on the physical tablet. Its saved US AMC (East) channel resumed through the foreground pause service, touchscreen Pause opened the first-use help and put the native media session into PAUSED; the media Play/Pause key returned it to PLAYING at normal speed. The controls contained no bitrate or storage figures.

Both release builds and vital lint passed; 45 unit tests passed. Branded, sideload and copied customer APK certificates were independently checked against the established signing identity. Customer APK SHA256: e6e80e68d4ae8e8a1ff79c74e7c1ffc076935d0ac47c367e55831fe2fdf80737.

Retention tests accelerate the window with the same eviction algorithm; this does not claim a full 30-minute wall-clock run. KrankyFrog's own provider and Samsung casting receiver have not been directly retested. Android TV emulator focused remote checks passed pause/resume via the native Play/Pause key, Go Live, raw TS, startup capture, channel cleanup, retention and low storage (output/latest-feedback-1.9.75-tv-remote-final.txt). Earlier full-suite TV checks also covered series recovery and guide recycling.

Google Play and the separately submitted Samsung/Tizen app are separate releases.
