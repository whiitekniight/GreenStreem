# Customer candidate 1.9.77 / 113

Fix phone fullscreen video shifted down/right, clipped, or surrounded by asymmetric dark borders. MainActivity previously applied system-bar and camera-cutout padding to its whole content window, including MATCH_PARENT video. The video now fills the window, with safe margins applied separately to guide and interactive playback overlays. Guide dimensions use constraints so margins reduce its available space correctly. Other activities retain safe content padding; TV video behavior is unchanged.

Physical Galaxy SM-S938U1 isolated instrumentation passed landscape, portrait, reverse landscape, zero video-root padding, window/video bounds equality, and repeated combined system-bar/cutout insets without accumulating margins. Production app data was untouched by fixtures.

Evidence: output/phone-fullscreen-before.png, output/phone-fullscreen-before.xml, output/phone-fullscreen-instrumentation.txt, output/phone-fullscreen-debug-build.txt.
