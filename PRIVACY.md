# NEXORA privacy policy

Last updated: 29 November 2026.

NEXORA is an offline Android app that displays live activities around a supported camera cutout. Its package does not request INTERNET permission. No accounts, advertising or analytics service are provided.

## Information used
- Accessibility: draws the overlay and receives foreground application package names. The service is configured not to retrieve window content.
- Notification access: reads notification contents (including potentially sensitive messages), app identity, available notification actions, and media-session details for the island and inbox. These are processed on-device. Actions are performed when the user requests them.
- Optional phone state, Bluetooth and location permissions: improve call-state detection and connection names when Android makes these available. NEXORA does not request background location or track location.
- Local settings are stored on-device. Consumer backup is disabled. Local diagnostics and explicitly initiated Shizuku experiments are for DEV.

NEXORA does not upload information to its developer, sell it, or use it for advertising. External links open in your browser and are subject to the destination's privacy policy. Information already retained by Android or the originating apps is governed by those services.

You can disable the overlay, revoke each permission in Android Settings, or uninstall NEXORA / clear its app data to remove local preferences. DEV diagnostic reports can be copied at your request. Do not share sensitive information in public reports.

Privacy questions: contact the maintainer via the repository at https://github.com/L3viPlayzz/expressive-cutout/issues (do not post private notification contents).

Before a Play listing is published, the publisher must verify this policy against the final signed bundle and provide a suitable public privacy/contact URL.

### Quick Reply
If enabled, a user can explicitly send a reply using the original notification's Android RemoteInput action. The composer does not save drafts, permit screenshots, or send messages automatically; a current-notification check is performed before dispatch. The chosen keyboard and receiving app handle the text under their own privacy policies. NEXORA does not transmit the text to a NEXORA server. Replies are disabled while locked or when message previews are disabled.
