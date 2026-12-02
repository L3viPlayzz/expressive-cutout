# NEXORA release candidate checklist

## Automated gates
Consumer and DEV debug APKs, unit tests and Android lint. Consumer release AAB and release lint. Release AAB is not signed with an upload key in CI. Do not upload debug APKs or DEV to production.

## Manual acceptance
- Pixel with centered camera: expand/collapse, 60/120 Hz, rotation, screen off/on, gestures and pass-through touch, privacy on lock screen.
- Android 10–12 fallback and Android 13–17 fixed-host behavior: verify on real devices, including devices with incompatible/no cutout (floating fallback unless disabled).
- Notification access grant/revoke, app mute, multiple alerts, media controls, calls, timers, Wi-Fi/Bluetooth and charging wattage availability, disconnect and full battery; test with missing optional permissions.
- Reduced motion (system animator disabled and app switch), battery use and long-running stability. Benchmark is synthetic, not a hardware FPS certificate.
- Verify consumer release manifest, dependencies, permissions, 16 KB compatibility if native libraries are packaged, and install a signed test build.
- Confirm accessibility prominent disclosure and affirmative consent, permission declarations, privacy policy and Data safety responses match actual release.
- Configure publisher account, Play App Signing and a securely held upload key; sign Consumer AAB. Never commit secrets.
- For eligible new personal accounts, run required closed test (12 opted-in testers for 14 continuous days) and apply for production access.
- Preserve GPL notices, license and corresponding source. Store approval is not guaranteed. Do not publish until required checks are complete.

## RC6 design acceptance
- App-icon palette, dot idle/active placement, notification color reveal, inbox scroll and safe clear.
- Pixel call profile and manual System/NEXORA overrides; incoming call priority.
- Charging trace and bounded live sampling; album morph and progress controls.
- Confirm consumer merged manifest and remaining shared dependencies; complete wider runtime regression and device matrix in RC7.

## RC7 adaptive performance acceptance
- Android 10/11 low-RAM physical device including J5 custom ROM; floating fallback, disable switch, notification touch, screen-off, portrait rotation and status-bar clearance.
- Centered camera on Pixel: preserve fixed-host motion; check Lite/Balanced/Ultra through DEV override; power saver and thermal/memory caps; no idle polling.
- Off-center/wide cutouts use safe floating placement. Verify status bar and small displays manually. No claim of support for every custom ROM.
- Compare actual draw cadence and memory under controlled workloads; target effect Hz is not GPU FPS.

## RC8 optimization acceptance
- Rebind notification listener during call, timer, progress and music. Verify live state restores without replaying old message previews.
- Dismiss notification while its card is queued or expanded; verify dot, inbox and queue reconcile. Revoke listener access and verify no stale message content.
- DEV real test notification with listener enabled must enter the actual Android listener pipeline once, and be clearable from inbox. Without the listener, only the separate Motion Lab simulation is available.
- Confirm app exclusion, Focus mode, ranking updates, album-art fallback and reduced-motion playback progress.
- Verify memory and CPU with screen-off/idle and active playback, compare Lite/Balanced/Ultra under repeatable conditions. Benchmark cadence is relative to requested effect cadence, not physical GPU FPS.
- Test real devices, especially Android 10 low-RAM/custom ROM, status bar touch clearance and Pixel fixed-host regression before release.

## RC9 brand identity acceptance
- Adaptive launcher icons: Consumer violet, DEV cyan with distinct monochrome detail; test round, squircle and themed launchers.
- Native launch window on Android 10–11 and Android 12+; no extra splash screen or deliberate delay. Check cold/warm starts and reduced motion.
- Home header, edition identity, pause/focus status, touch feedback, small displays and font scaling.
- Keep the overlay renderer, profile policy, services and edition permissions unchanged from RC8.
- Continue planned music, communication, setup/localization and performance validation in RC10–RC13 before final release decision.

## RC10 music acceptance
- Spotify, local media player and YouTube Music: tap/drag seek on supported tracks; confirm actual player position, pause/resume, previous/next and correct session opening.
- Unsupported seek/live stream, no duration, zero/finished track, player switch, cancellation, multi-touch and screen-off mid-drag. No seek after card/track changes.
- Rapid artwork updates and media-session disconnect during asynchronous decode. Check low-RAM Android 10; Lite has no album crossfade.
- DEV simulated seek must never issue a real media command. Check fixed-host motion and notification dot unchanged.

## RC11 communication acceptance
- DEV real test notification, WhatsApp and other supported messaging apps: expanded Reply and inbox row Reply; native keyboard, cancel, explicit Send and actual receiver confirmation.
- Unsupported/immutable/authentication-required or multiple-input action: no Reply; no silent direct action dispatch. Test changed/reposted notification, removed key, user lock, permission revoke, muted app, disabled message previews, Focus mode, incoming call and screen rotation.
- No draft restoration, clipboard use, auto-send, new permission or NEXORA server transfer. Verify composer dimming, keyboard fit on Android 10 low-RAM and recent Pixel, and secure screenshot behavior. Verify notification clear only affects explicitly shown clearable entries.
- Preserve geometry, call priority, music seek and adaptive profiles. All automatic tests and lint required in both editions.

## RC12 intelligent system acceptance
- Fresh install and upgrade: language picker, system default, all ten offered languages, persisted choice, rotate/back, switch language and retain custom settings. Verify consent translations, text clipping and English fallback. This is partial localization; advanced untranslated strings and DEV diagnostics remain English. Review translations before release.
- Centered camera and floating fallback, preserve previously set offsets/height/width; only explicit recommended reset replaces geometry. No automatic permission grants.
- Notification service granted but disconnected: bounded rebind on app resume or manual retry; revoked access stays revoked. Accessibility service recovery remains Android-managed.

## RC13 / RC14 final acceptance
- RC13 targets API 37 while retaining minSdk 29. Both edition CI jobs passed for commit `5affbcae672a1ab9abdb144ebf4c69cf0858d4db`.
- On physical Android 10 and 17 devices, validate permissions, overlay lifecycle, background transitions, rotation, lock/unlock, quick reply and media controls. Confirm recovery after memory pressure and thermal throttling.
- Verify Consumer merged manifest disables backup, test receivers and Shizuku provider; verify DEV retains its distinct package and diagnostics. Do not treat successful CI as device certification.
- Verify final version metadata and signing before distribution; retain the release candidate label until manual acceptance is complete.

## RC14 audit / RC15 final polish
- RC14 rejects invalid music gesture geometry and invalid seek confirmations; avoids allocating a control list for each hit test. Stale reply tokens cannot consume a newer offer. DEV benchmark resets all request state.
- Keep core live activities and configurable notch gestures. Legacy QuickControl references require a complete branch-wide reference check before deletion; no speculative feature removal.
- RC15 remains the final polish candidate. Manual device testing, translations, Play policy declarations, signed AAB and publisher approval remain release gates.

## RC15 final candidate
- All existing NEXORA TSV keys have ten nonblank language columns; CI rejects duplicate keys, incomplete rows and empty translations. Human linguistic review and screen clipping checks remain required.
- Retain current release shrinker configuration pending a separate signed-device validation of R8/reflection-sensitive code. No new permissions or dependencies.
- Final candidate version 1.3.0-rc15, versionCode 25. Promote only after CI, device acceptance and Play publisher checks.

## Final security and cleanup follow-up
- Verify screen-off, unplug, card dismissal, rotation and service stop discard old charge samples and cancel measurement. Verify next session starts without stale wattage.
- Quick Reply rejects fully and partially obscured Send touches; verify keyboard, legitimate accessibility interactions and Android 10/17 devices.
- Dependabot configuration requests weekly Gradle and Actions dependency checks; confirm repository settings, alerts and generated PRs before release. This is not a completed vulnerability scan.

## Notification final polish
- Verify ordinary notifications expand for three seconds then morph directly away; ongoing live activities may remain visible.
- Verify notch standby draws only the indicator, and horizontal inbox swipes hide only the selected notification revision in the overlay. Android retains notifications; process restart restores the overlay snapshot.
- Test silent notifications, DND, notification access, per-app exclusions, multiple simultaneous posts and reply actions (only supported Android RemoteInput actions).

## Sound Flow lock-screen continuity
- Start playback, lock the device, wake without authentication: compact album art and wave should appear on a fully awake lock screen. Check Pixel and One UI devices with secure lock and notification access.
- Unlock while playing: keep music without an intervening unlock signature. Respect foreground-player hiding after unlock.
- Pause or end playback, enable Focus, mute the player, or disable Music on lock screen: the lock card disappears. No overlay on AOD or dark display; lock-screen media stays passive and no notification contents appear.
- Verify calls and temporary power events retain priority; reduced motion and adaptive performance remain active. Lock-screen effect cadence is capped at 15 Hz.

## Stability freeze
- Exercise media track changes while a temporary notification is expanded; do not interrupt its three-second dwell. Incoming calls retain priority.
- Change a notification during a touch; stale controls must not fire. Locking, disabling the Island or entering Focus must prevent notification actions. Verify clear-all removes queued revisions only from NEXORA, not Android.
- Release only after Consumer/DEV builds, lint, unit tests and real-device interaction, battery and permission tests pass. No new features in this freeze.

## Notification delivery regression
- With only one edition's accessibility overlay active, grant notification access to that edition; test real messages and DEV local Android test notifications. Verify fresh inbox additions recover missing events once, without replaying old snapshots at bind, without duplicate pops, and with actual supported actions.
- Verify priority-mode allowed notifications, silent notifications, Focus, lock screen and DND suppression; test notification bursts and ensure a displayed message has its full dwell before another queued event.

## Stability round — build 131
- Verify failed or empty notification-action taps do not cancel the 3-second deadline; successful opens and explicit collapse reset it.
- Toggle silent notifications, progress and excluded apps while cards wait; check that newly disallowed cards do not appear. Dismissed progress stays hidden for that revision.
- No new features; both product flavors use the same renderer. Device verification and CI required.

## Stability round — build 132 (media)
- Verify play/pause, skip and seeking while switching between two players or tracks; gestures must not activate a replacement session. Unknown action masks retain compatibility fallback.
- Check new tracks clear stale cached cover art, delayed show events are still current, and lock-screen playback stays passive. Tests added for media-session identity.
- CI and physical device verification remain release gates.

## Stability round — build 133 (charging)
- Check unplug, paused charging, status unknown and a charger switch while measurements are pending; no previous-session wattage may survive.
- Charging detection accepts nonzero Android plug types and clamps malformed battery percentages. Device current remains a net battery estimate, not adapter power.

## Stability round — build 134 (lock screen)
- Test screen wake without authentication, secure unlock, swipe-only keyguard, and active music. An unlock animation requires an observed lock and both Android lock gates clear; do not interrupt a current message or charge animation.

## Stability round — build 135 (gestures)
- Cancel stale or interrupted input on a new touch, lock, pause or multiple pointers; reject invalid geometry and out-of-range inbox rows.

## Stability round — build 136 (adaptive performance)
- Unknown or obsolete manual profiles resolve to auto; reject invalid frame intervals and advance the cadence ceiling rather than a temporary pressure tier. Test recovery from temporary heat or memory pressure.

## Stability round — build 137 (binding recovery)
- Clear the reconnect cooldown after a healthy notification binding, cancel obsolete behavior collectors on disconnect, and recheck consent at the actual rebind entrypoint. Test separate grants for both editions.

## Stability round — build 138 (reply security)
- An obscured touch cancels the complete Send gesture, even if later touch events are clean; sending also requires a resumed reply activity. Verify partial overlays, interruption, lock and stale offers on hardware.

## Stability round — build 139 (settings and locale)
- Recover unsupported stored language selection after upgrade and keep app search translated; ignore individual invalid launcher metadata and do not attach results to a destroyed Activity. Human translation review still required.

## Stability round — build 140 (packaged release checks)
- CI now checks the actual packaged debug APK manifest for edition identity, network permissions, Consumer-only restrictions and private reply activity. A failing gate must be investigated rather than bypassed.
- Build labels are development milestones, not evidence that every workflow or hardware test passed. Verify the final commit's actual artifacts and test reports before release.

## Stability round — build 141 (notification revisions)
- Ignore late removal callbacks for replaced notifications and isolate malformed rows when recounting; one app's notification cannot stop the remaining inbox from updating.

## Stability round — build 142 (service lifecycle)
- Retain references before startup so a partially initialized service can be cleaned up; teardown attempts all monitors independently. Stopped overlays ignore late render/broadcast callbacks.

## Stability round — build 143 (call actions)
- Keep real call action lists in the live state, refresh on every notification update, and re-resolve the exact notification revision before dispatching a call action. Reject changed call state during a gesture and preserve isolated DEV simulation.

## Stability round — build 144 (timers)
- Bind the timer control and open intent to the current live notification and reject a timer changed during a gesture. Do not retain the old call launch intent after a real call revision loses its content intent.

## Stability round — build 145 (battery readings)
- Unknown battery level stays unknown rather than reporting 100% or 0%; validate raw readings without overflow. AC plug type no longer claims fast charging before current measurements.

## Stability round — build 146 (artwork)
- Keep externally supplied media artwork on content/resource URIs, retain bounded decoding and do not log raw icon or URI details. Use the existing album-art size limit for local media artwork rather than the smaller badge limit.

## Stability round — build 147 (DEV notification tests)
- Actual Android pipeline tests no longer inject synthetic notifications when the listener is disconnected. Require connected services, enabled Island, and posting permission/channel; animation-only demos remain separate. Verify both real messages and test posts.

## Stability round — build 148 (DEV benchmark)
- Do not score a delayed preview against a different expected benchmark step; reject invalid cadence targets and disabled system animations. Benchmark remains synthetic, not a real-world app reliability percentage.

## Stability round — build 149 (integration checks)
- Move obscured gesture tracking into the security filtering path so Android cannot discard an obscured event before the gesture is invalidated. Validate unsigned AAB archive shape and record branch/commit in CI summaries. Verify the final run and do not treat cancelled runs as successful.

## Build 150 — provisional release candidate
- Source freeze: no new product features. Consumer release candidate is version `1.3.0-beta.150`, Android version code 150. DEV has the `.dev` package and `-dev` version suffix; Fusion is separate and not included.
- Build labels 131–150 identify source milestones; cancelled CI runs are not passes. Only use artifacts from the exact final commit after both editions, tests, lint, manifest and AAB gates succeed.
- Acceptance matrix: record PASS/FAIL/NOT RUN for every case below on the actual device and edition. Require every essential case to pass, at least 90% of all executed cases to pass, and all planned cases to be executed before promoting to public production. This measures test coverage/pass rate, not percentage of bugs removed.

| Scenario | Essential | Result |
| --- | --- | --- |
| Clean Consumer install and consent | Yes | Not run |
| Upgrade previous Consumer preserving preferences | Yes | Not run |
| Separate DEV installation and grants | Yes | Not run |
| Real notification opens expanded for three seconds | Yes | Not run |
| Notification burst, no missing or duplicate cards | Yes | Not run |
| Silent notification, Focus and DND | Yes | Not run |
| Inbox local swipe and clear, Android notifications preserved | Yes | Not run |
| Quick Reply and stale/obscured touch rejection | Yes | Not run |
| Media controls and seek across player changes | Yes | Not run |
| Incoming and ongoing call controls | Yes | Not run |
| Timer updates and actions | Yes | Not run |
| Lock-screen privacy and playback | Yes | Not run |
| Charger plug/unplug and status changes | Yes | Not run |
| Disable Island, service disconnect and recovery | Yes | Not run |
| Android 10 low-RAM / floating fallback | Yes | Not run |
| Pixel portrait geometry and touch pass-through | Yes | Not run |
| Reduced motion and animation transitions | No | Not run |
| Ten offline language choices and restart | No | Not run |
| Thermal, power-saver and memory-pressure adaptation | Yes | Not run |
| 48-hour daily-use battery and crash observation | Yes | Not run |

Signing, Play policy, GPL corresponding source, privacy disclosures and required closed testing remain publication prerequisites. No release or upload has been authorized by this source milestone.

## Build 150 — lint hotfix
- Both original debug APKs compiled and unit tests and packaged-manifest checks passed, but both lint jobs rejected the custom platform Button subclass (`AppCompatCustomView`). Keep native Button and move full-gesture obscuration filtering to the Activity dispatch boundary, before child filtering. No lint suppression, dependency changes or version bump. Rebuild both editions and the unsigned release AAB; physical reply gesture tests still required.
