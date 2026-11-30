# Customer candidate 1.9.79 / 115

Focused Settings and Groups rows enlarged beyond their full-width list bounds, clipping the outline and allowing it to extend under the details/guide panel. Removed focus scale animations from SettingsActivity, SimpleSettingsAdapter and CategoryAdapter. Rebinding cancels old animations and resets scale; category elevation is reset too. Settings and group rows retain their existing outline/focus actions and vertical gaps, with 4dp horizontal margins so the border stays inside its list.

Guide channel-logo size is also capped to its row height with 2dp clearance above and below, so a large-logo preference cannot clip the focus ring.

Shared-source change retains 1.9.78 playback controls and the 1.9.77 phone fullscreen correction. Validation targets the physical testing Shield 192.168.1.160, including repeated D-pad movement through Settings and scrolling Groups. Final build and device results are recorded separately.

Public publication remains pending from the earlier approval-review block; no public feed/page or app-store upload is claimed.
