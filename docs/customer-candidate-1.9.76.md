# Customer 1.9.76 / 112 candidate

Fixes missing next-episode Start Now after reopening a series episode on Android TV/Shield. The video URL and position survived startup, but the in-memory episode queue did not; hasNextSeriesEpisode returned false. Freshly selected playback crossed the final-ten-second threshold correctly.

The player now stores the queue privately per provider/account, restores it by matching the resumed episode key and source URL, and recovers existing 1.9.75 sessions from their cached episode catalogs. Movies and other accounts do not inherit another series queue. VOD progress checks restart on activity resume, and seeking immediately reevaluates the next-episode prompt. The existing ten-second threshold remains unchanged.

Before-fix reproduction on physical testing Shield 192.168.1.160: final-ten-second seek passed in fresh playback; reopened playback failed with Reopened episode lost the next-episode queue. Log: output/next-episode-shield-before.txt.

The fixed integration suite passed on the physical testing Shield, including a fresh episode, reopening without playback extras, seeking from 20 seconds remaining through the ten-second threshold, Start Now launching episode two, 1.9.75 catalog migration, and rejecting another account's saved queue. Log: output/next-episode-1.9.76-shield.txt. Existing sessions without either a saved queue or episode catalog need one selection from the episode list after updating; subsequent restarts retain the queue.

Final build, device and publication results are recorded in customer-release-1.9.76.md after verification. No Google Play or Samsung/Tizen upload is included.
