# Android Final private RC — scope and acceptance

Accepted unchanged baseline: GitHub run 49384254744 (7/7); recovery 49390113470; provider/host and loopback TURN rehearsal 49390993781. iOS deferred; its source is retained.

This overlay adds the screen-on budget range and current-time fictional routine preview to Android, reads only screen-state transitions after explicit Usage Access, off the UI thread, and discards results on pause, revoke, clear or day change. No app identities, usage storage, background collection, or network upload. The routine preview does not restrict actual third-party applications or websites. The test admin remains limited to the synthetic target in an adult-owned disposable managed profile. No changes to those restrictions.

## Twelve gates
1. Screen time: integrate local goal UI, validate input, bounds and coverage; physical-device test and actual enforcement not approved.
2. Apps/games: existing fictional rules, locally evaluated current-time schedule preview. External app restriction not implemented in this scope.
3. Sites: same simulated browser preview. No external filtering.
4. Schedules: live-time advisory preview, boundaries and overnight tests; no device-wide enforcement or background alarm.
5. Performance: move explicit usage query off main thread; cancel/discard on lifecycle events, cap read size. Battery and device benchmarking pending.
6. FCM: existing validation-only contracts; external sandbox and visible adult-owned device receipt pending.
7. Stripe: offline contract and read-only test subscription lifecycle; provider account and sandbox checkout pending.
8. TURN: loopback relay synthetic audio passed earlier; private real cross-network relay still pending.
9. Location: existing consented area-only share test; physical GPS and permission-denial test on owned device pending.
10. APK/AAB: Android-only CI compiles debug APK, instrumentation, lint, unsigned AAB; checks actual APK permission allowlist and AAB integrity before publishing private artifacts. Not a signed store build.
11. Hosting: prior private Compose configuration and recovery passed; actual VPS access, TLS, monitoring and controlled staging pending.
12. Google Play: app is a private lab, not a Play-ready release. Requires signing by account owner, independent review of actual functionality/privacy/age/consent, and store acceptance. No keys in Git. No public deployment.

Manual physical acceptance on an owned Android device: install accepted debug build; confirm displayed version and test label; choose language; verify no Usage Access by default, then explicitly grant in Settings, calculate local estimate, revoke and refresh; clear and leave the screen; verify no continued reading or upload. Validate goal, routine and overnight behavior. Check permission denial and cancellation for area sharing in private web staging. Record results without real family records or device identifiers. Test performance and battery using local profiler, no sensitive logs. No adb permission grants, device-owner provisioning, hidden monitoring, or production credentials.

Never publish private lab APK/AAB or use it with actual families. The release guard remains closed. Existing successful baseline is not overwritten.
