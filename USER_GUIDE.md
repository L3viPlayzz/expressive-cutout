# NEXORA — User guide

Optional reference. You do not need to read this to use NEXORA.

## Getting started
Install the Consumer APK for testing, or NEXORA from Google Play when published. Enable NEXORA Island, accessibility overlay and notification access in Setup. Android 10 is the minimum and Android 17 is the target; device-specific compatibility varies. A compatible centered cutout uses the camera island. Other devices use the optional floating fallback below the status bar by default. Notification access may need to be reconnected after an update. Open NEXORA to check the live service status. No root or Shizuku required for normal use.

## Everyday use
- Tap the camera or floating indicator to open the notification inbox when a violet dot indicates eligible active notifications. Tap a row to open the originating app. Scroll for more. Tap the trash icon to dismiss clearable notifications shown in the inbox; this does not delete messages in their apps. Ongoing system activity and non-clearable notifications are not intentionally removed.
- Music: expand for artwork, playback position and previous/play/pause/next when the media session supports them. The waveform is decorative, not a microphone or audio analyzer.
- Charging: the displayed wattage is estimated net battery input, not charger output. Android may return no supported measurement; in this case it is not invented. Live sampling is limited to the expanded card.
- Calls: incoming calls always use NEXORA when Android exposes the call notification. Automatic uses a conservative Pixel/Google Phone profile for ongoing calls. Select NEXORA or System under Live activities to override it. Android does not expose a universal native-chip visibility API. System mode leaves active calls to Android even if there is no native chip.
- Wi-Fi, Bluetooth, timers and progress depend on events and data provided by Android and other apps. Optional permissions may be needed for network/accessory names. No network permission is used by NEXORA itself.
- Swipe horizontally to switch activities, up to dismiss the temporary island, and down to open Android notifications if enabled. Focus mode pauses non-call activities.
- Appearance lets you calibrate width, height and position; Reduced motion is available in Motion.
- App exclusions, silent notifications and message previews can be configured under Notifications. The dot indicates active notifications, not a verified unread-message count. App-color extraction uses the available installed icon, with violet fallback for neutral/unavailable icons.

## Troubleshooting
If notifications do not appear, verify Island is enabled, both services are connected, the phone is awake and unlocked, Focus is off and the app is not excluded. Check Android DND and notification channels. Reopen NEXORA after an update; if needed toggle notification access off and on in Android settings. Some OEMs may require battery settings changes. A device without a supported centered cutout uses the floating fallback unless it is disabled in Appearance.
If a native call chip duplicates the island, choose System for active calls. Incoming calls remain NEXORA. If music progress or charging watts are unavailable, the source may not expose reliable data.
DEV is a separate testing app: simulated events and benchmark results are not physical measurements. Do not run both overlays at once. The experimental call-chip probe is DEV-only and not needed for Adaptive Call.
See [privacy policy](PRIVACY.md), [license](LICENSE) and [release checklist](RELEASE_CHECKLIST.md).

## Adaptive performance
NEXORA chooses Lite, Balanced or Ultra using RAM, CPU core count, Android version and runtime memory, power and thermal conditions. SoC information is available in DEV when Android exposes it; model names are not benchmark scores. Decorative animation cadence is adjusted to the profile and display, while geometry motion stays vsync-driven. No continuous monitoring while idle. Memory-pressure caps are temporary; mild thermal pressure also limits decorative effects. DEV can override the starting profile; thermal and memory safety caps still apply. The report shows a target effect cadence, not measured display FPS.

## Music controls
In the expanded music card, tap or drag the progress rail to choose a position. NEXORA sends the seek request only when you lift your finger, and only if the active media session publishes seek support and a known duration. The displayed preview is temporary until the player reports its position. Live streams and unsupported players remain read-only. Previous, play/pause and next are separate touch targets. The DEV music demo allows local seeking without changing any actual media session.

## Quick Reply
Tap Reply on an expanded message or an eligible inbox row. A compact NEXORA composer opens with your Android keyboard; check the recipient and tap Send explicitly. Only currently active notifications with one supported free-form Android RemoteInput action qualify. A changed or removed notification, locked screen, Focus mode, revoked access, hidden message previews or incoming call prevents dispatch. The draft stays in memory and is discarded when the composer closes. The selected keyboard can process your typing under its own privacy policy. NEXORA does not confirm delivery; the originating app handles that. Sending does not explicitly clear any Android notifications. Disable Quick Reply in Notifications if you prefer opening the original app.

## Language and setup (RC12)
The first launch offers System language or English, Dutch, German, French, Spanish, Italian, Portuguese, Turkish, Polish and Indonesian. Change the choice from the home screen under Language. The core navigation, setup disclosures, key controls and selected live labels are localized offline; untranslated advanced text and DEV diagnostics fall back to English. This is NEXORA's internal language picker, separate from the legacy Android app-language entries. No notification text, track names or app content is machine translated. Additional languages require translation review.
Smart Setup fills missing geometry settings, uses the compatible centered camera when available, otherwise the existing floating fallback, and preserves custom preferences. Recommended settings explicitly resets geometry only. Smart Recovery requests notification listener rebind only when Android already grants access and the service is disconnected, at most once per 30 seconds when the app is opened or the user requests it. It cannot grant permissions or guarantee recovery of a killed accessibility service.
