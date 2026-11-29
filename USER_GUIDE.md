# NEXORA — User guide

Optional reference. You do not need to read this to use NEXORA.

## Getting started
Install the Consumer APK for testing, or NEXORA from Google Play when published. Enable NEXORA Island, accessibility overlay and notification access in Setup. A centered compatible camera cutout is required. Android 10+ is the minimum; device-specific compatibility varies. Notification access may need to be reconnected after an update. Open NEXORA to check the live service status. No root or Shizuku required for normal use.

## Everyday use
- Tap the camera to open the notification inbox when a violet dot indicates eligible active notifications. Tap a row to open the originating app. Scroll for more. Tap the trash icon to dismiss clearable notifications shown in the inbox; this does not delete messages in their apps. Ongoing system activity and non-clearable notifications are not intentionally removed.
- Music: expand for artwork, playback position and previous/play/pause/next when the media session supports them. The waveform is decorative, not a microphone or audio analyzer.
- Charging: the displayed wattage is estimated net battery input, not charger output. Android may return no supported measurement; in this case it is not invented. Live sampling is limited to the expanded card.
- Calls: incoming calls always use NEXORA when Android exposes the call notification. Automatic uses a conservative Pixel/Google Phone profile for ongoing calls. Select NEXORA or System under Live activities to override it. Android does not expose a universal native-chip visibility API. System mode leaves active calls to Android even if there is no native chip.
- Wi-Fi, Bluetooth, timers and progress depend on events and data provided by Android and other apps. Optional permissions may be needed for network/accessory names. No network permission is used by NEXORA itself.
- Swipe horizontally to switch activities, up to dismiss the temporary island, and down to open Android notifications if enabled. Focus mode pauses non-call activities.
- Appearance lets you calibrate width, height and position; Reduced motion is available in Motion.
- App exclusions, silent notifications and message previews can be configured under Notifications. The dot indicates active notifications, not a verified unread-message count. App-color extraction uses the available installed icon, with violet fallback for neutral/unavailable icons.

## Troubleshooting
If notifications do not appear, verify Island is enabled, both services are connected, the phone is awake and unlocked, Focus is off and the app is not excluded. Check Android DND and notification channels. Reopen NEXORA after an update; if needed toggle notification access off and on in Android settings. Some OEMs may require battery settings changes. A device without a supported centered cutout will not draw an island.
If a native call chip duplicates the island, choose System for active calls. Incoming calls remain NEXORA. If music progress or charging watts are unavailable, the source may not expose reliable data.
DEV is a separate testing app: simulated events and benchmark results are not physical measurements. Do not run both overlays at once. The experimental call-chip probe is DEV-only and not needed for Adaptive Call.
See [privacy policy](PRIVACY.md), [license](LICENSE) and [release checklist](RELEASE_CHECKLIST.md).
