# Customer validation 1.9.79 / 115

Installed the exact signed candidate on physical testing Shield 192.168.1.160, preserving existing settings and account data. Installed package reports 1.9.79 / 115. Other devices were not changed directly for this candidate.

Verified with actual D-pad navigation: scrolled five steps through Groups and five steps through Settings, and opened Playback Settings and moved focus through its rows. Focus rings remain at their normal row size and inside their panels. Groups list bounds [0,0][360,1080] contain the focused row [8,534][352,630]; Settings list [40,292][632,1040] contains focused row [48,621][624,734]. Screenshots show complete side borders, spacing and no overlap into the adjacent details panel.

The focused A&E guide logo visibly shows its complete outline, including top and bottom, within the guide row. Logo dimensions are constrained to the fixed row height minus 4dp; large-logo preferences cannot exceed the row and clip the border.

Branded/sideload release builds, vital lint and all 45 unit tests passed. Each branded, sideload and copied customer-candidate APK certificate independently matches e2b654b0f189594c60e9e2f4abc24fb82e02d88a8b31243f53249dd550fc9470.

Installed/customer candidate SHA256: 40b350b3e56440c88d121f70b7d1772d1aa22c6cca4141ab36e09c40445fa2a8. Candidate saved at output/customer-1.9.79.apk.

Evidence: output/customer-1.9.79-release-build.txt; output/shield-guide-1.9.79.png; output/shield-groups-1.9.79.png and .xml; output/shield-settings-1.9.79.png and .xml; output/shield-subsettings-1.9.79.png.

Public publication remains pending after the previous approval-review block. Public feed/page and app-store uploads were not changed for this candidate; no public artifact is claimed.
