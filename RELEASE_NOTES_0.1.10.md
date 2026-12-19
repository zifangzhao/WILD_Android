# WILD control panel 0.1.10 — WILD-X V2/V3 and cloud status

Tester prerelease for Android 6 or newer. Package `com.wild.android`, version code 11, minimum API 23, target API 35. Install the APK over 0.1.9; the signing certificate matches.

- WILD-X V3 uses protocol 2. Android now shows printed ports in recording, IMRO, closed-loop and preview. A single-probe V3 BLE profile uses **P2**; V2 still uses P1.
- **Control → Device modes**: supported radios can rename, report power counters and request standby. Deep sleep is V3 only. Reconnect manually after a rename to verify it. Sync time after deep sleep.
- **Cloud** groups devices by name and shows separate PC and phone reports. Newer direct observations win. An advertising phone cannot cancel a live PC report, and an old duration cannot restart a recording.
- Cloud sharing stays opt-in and status-only. WILD-X firmware installation remains a PC/USB operation.

Validation: 196 Android tests, 13 dashboard tests, 26 shared scenarios in both dashboard input orders, 54 PC fleet checks with simulated HTTP, and 9 Firestore emulator snapshots read by Android and the dashboard. The PC no-scroll layout check was separated: the panel was visible but scrolled at 1044 × 690. No physical phone/logger or signed-in production sync test.

APK: `WILD-control-panel-0.1.10.apk` (28,640,935 bytes, v1/v2 signed).

SHA-256: `1dded92430655eb3e0bdf759fe00b6a3337eb8fd9e7e546447608f828061af5a`.

[Dashboard](https://wild-984fd.web.app/) · [Operation and validation guide](Note/WILDX_ANDROID_V3_FLEET_20261219.md)
