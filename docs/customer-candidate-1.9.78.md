# Customer candidate 1.9.78 / 114

Playback actions now fit into balanced rows without sideways scrolling. On Shield the ten live-TV actions use two rows with 12dp gaps between their outlined buttons. Phone controls use a shorter title/progress area, 11sp labels, 8dp button gaps, and a compact row layout that adapts to portrait/landscape. The outlines and action handlers remain in place. Main Settings rows also gain 12dp separation so adjacent outlines do not touch.

Physical testing Shield 192.168.1.160 and Galaxy SM-S938U1 isolated fixture checks passed: every button is within the playback panel/window, Playback remains visible, outline gaps measure at least 8dp, phone landscape panel is at most 120dp high, all Shield actions are reachable with the D-pad including movement between rows, and fullscreen video still fills its window through phone rotations. Fixtures use a local HTTP video server and never replace production account settings.

Evidence: output/playback-controls-shield.txt, output/playback-controls-phone.txt, output/playback-controls-shield-fixture.png, output/playback-controls-phone-fixture.png.

Final signed-build and installation results will be recorded separately. Public publication is not claimed; the previous publication attempt remains blocked by automatic approval review.
