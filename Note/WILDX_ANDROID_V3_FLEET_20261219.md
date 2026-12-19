# WILD-X V2/V3 on Android 0.1.10

Companion: [WILD-X Console 1.0.0.324](https://github.com/zifangzhao/WILDX_console/commit/78afad1fa5c9a8e01a78670b000cc7f1b0b47d0f).
The dashboard for Firebase project `wild-984fd` is [wild-984fd.web.app](https://wild-984fd.web.app/). The project has one Hosting site. This release did not create a second domain.

## Control the right port

Use **Devices → Connect → Control → Refresh status**. If the logger is starting, leave it powered while Android retries read-only discovery. The model is identified by the capabilities reply, not the name.

| BLE stream | V2 label | V3 rev1 label |
| --- | --- | --- |
| 1 | P1 | P2 |
| 2 | P2 | P1 |
| 3 | P3 | P3 |

- Profile masks 1, 3 and 7 select successive **streams**, not arbitrary sockets. On V3 a single BLE stream means printed P2. A scan showing a probe on P1 alone does not add a P1-only BLE profile.
- **Selected** is a profile. **Supported** is a board capability. **Detected** is a startup scan, not continuous probe detection. V3 USB idle discovery does not apply to BLE. Refresh after restarting hardware to check changes.
- Probe map and preview selections use printed sockets, while protocol requests and saved calibration remain in stream order. For dual NP2 SD Ripple detectors use stream 2 channels 0 and 1 (V2 P2, V3 P1) with the qualified three-stream 20 kHz profile. Preview is separate from SD capture. See [preview limits](WILDX_ANDROID_PREVIEW_20261106.md).
- **Signals & time** shows a motion snapshot and, when valid, BME temperature, humidity and pressure. A repeated environment sample cannot restart its freshness timer.
- **Device modes** only offers radio controls on identified supporting firmware. Stop the recorder, wait for finalization, pause preview and refresh. Give each logger a unique name. After saving a name wait at least 11 seconds, then reconnect in the same app session. Only a matching readback verifies the change. Do not repeat a save after a missing reply. Recheck counters after waking; sync the clock after V3 deep sleep. No firmware is flashed by these controls.

## Read the same device across stations

Sign in with the same WILD account on Android **Cloud**, PC **Advanced → Cloud fleet** and the dashboard. Enable PC status sharing and leave BLE status refresh enabled. On a small PC window scroll the Advanced tab. Use one BLE controller for a logger at a time. Other phones can observe advertisements or view the cloud without taking its connection.

The group key is the trimmed, case-insensitive display name. Use different names for different loggers. A USB-only fallback name and a BLE name need verified identity in the PC console before they can match. Each reporting station owns a separate document under `fleets/{owner}/devices`. Android keeps its existing document path so an upgrade does not leave a duplicate. The WILD-X deviceKey uses the console's normalized BLE hash. The hardware version identifies V3; `deviceDetails.neuropixels.version` remains 2. Published masks already use printed connector order. Do not swap them again.

- Compare the logger observation time with the upload time. A newer direct Complete, Ready or Fault can supersede an older Recording. Passive advertisements and disconnects do not establish that another station's recording stopped.
- Android withdraws a capture claim when the logger reading is over 30 seconds old at publication. The phone coalesces changes over 10 seconds, keeps five-minute connected and fifteen-minute passive heartbeats and listens for peer updates only on Cloud. A withdrawn link can retain its observed duration and size. These are not evidence of live capture or total card use.
- With no fresh report, a link ages out after 12 minutes. An observer older than 30 minutes is hidden alongside current stations. If all lapse, only last reports remain. The Android view expires rows at one hour; the web can retain a seven-day history index. Legacy CE hosts can report only the time of the last host transition, so their connected heartbeat remains authoritative.
- The cloud is for status, not commands, firmware or waveform samples. New Android WILD-X writes omit the raw UID and replace only the reporting phone's own WILD-X document. Existing historical documents are not bulk-modified.

## Verification and limits

On 2026-12-19, 196 Android tests passed without errors, skips or failures. Build with `gradlew.bat :app:testDebugUnitTest :app:assembleDebug`. The APK matched the preceding tester certificate. No physical phone was available through ADB. Radio behavior, sleep/wake, recording, preview and signed-in production interoperability still require a hardware check.

The hosted dashboard source is a separate checkout. In this Android checkout, run `node tools/test-wildx-fleet.mjs <dashboard-src-directory>` against its Firebase Hosting src folder. Android and web use the same 26-case fixture at `app/src/test/resources/wild-fleet.tsv`. The web checks each input order plus duration retention, timer expiry and legacy CE advertisements. All 13 dashboard detail tests also passed.

The 1.0.0.324 Windows binary passed 54 fleet checks using simulated HTTP with the no-scroll assertion separated. At 1044 × 690 and 96 DPI the Cloud fleet section was reachable by scrolling, not completely visible at once. A local Firestore emulator ran with the repository's rules, PC-generated documents, the Android serializer, two simulated phone stations and a dashboard listener. Android and the web agreed on nine snapshots including transition, disconnect, stale upload and expiry. A different simulated account could not read or write the fleet. Neither live Firestore data nor production rules were changed by the tests.

**Field check:** Compare the name, model, port, rate and last report on all three screens. With a test logger already capturing, disconnect only the reporting link. A disconnected station should become unknown; this does not stop SD recording. On reconnection refresh status and check the latest device report. To test a real Stop, use a spare recording and wait for finalization before removing power.
