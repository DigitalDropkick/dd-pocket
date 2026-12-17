# Pocket Sweep recovery and one-pass collection

Feature `field.pocket-sweep` · Pocket Internal RC4.34 (49) · Sweep 0.2.1 (4) · December 17, 2026

## Operator workflow

Open **Pocket Sweep → Start collection**. When root Wi-Fi is selected, review the schedule and tap **Start authorized collection**. By default one complete pass saves automatically. Choose **Settings → Repeat until stopped** to run successive cycles in one survey. **Stop and save** ends either mode early.

- BLE and ordinary Android Wi-Fi can start together. Optional receiver GPS and an approved, attached USB LoRa receiver use the existing receiver service. If USB permission fails, **Continue without LoRa** leaves other receivers available for this pass. An independent receiver keeps its existing session.
- Native Wi-Fi shares the adapter with Android. It needs the matched Termux backend, permission to run commands, existing root approval, a known managed starting state, radio lock and recovery watchdog. Managed discovery pauses during that slot and restoration. A missing or unrelated receipt leaves Wi-Fi deferred. The other receivers can continue. Inspect **Advanced Wi-Fi → Refresh session** for an unresolved recovery. An independent recording must finish before starting a new cycle.
- Classic inquiry uses the last 30 seconds if selected and safe. BLE yields that window. Bluetooth connections, PAN and an existing discovery can prevent Classic inquiry. The saved twelve-channel plan at 180 seconds per channel reserves 43 minutes including setup, recovery and scheduling. Receiver leases longer than an hour renew within the cycle.
- Nearby devices and precise location are required by the Android recorders. Link the reports folder in Pocket Integration to include native originals. Pocket owns the journal throughout. **Saved → Survey → Coverage and integrity** shows counts and gaps. **Export complete ZIP** makes a second copy at a destination you select. Missing receivers, interrupted collection or an unavailable native journal can produce **saved with gaps**.

## Defect and repair

A December 11 low-battery stop left the Android scheduler waiting for a Wi-Fi recovery receipt. The native session still said `stop_requested`, its independent recovery file verified restoration, and the backend's session lookup returned `interrupted` with verified recovery. The two locks were free, driver mode was 0 and the guard was absent. The stored boot count was 81 and the phone was on boot 86. The newer successful survey belonged to a different session. On code 47, Start Collection displayed a stop-and-restore instruction before opening a new survey.

Pocket now reconciles cached evidence and asks for the exact prior session through its existing permission-protected bridge. A verified receipt for that session or a verified operator restore since that session began releases the reservation. A boot, elapsed time, another session's success and general readiness do not qualify. A pending prior session never becomes a new survey's child. Stop on the new survey leaves that earlier owner alone. The normal preflight remains mandatory for every new native slot. The Termux radio tools, database schema and Sweep package are unchanged.

## Validation

Product commit `be6805cbc152bb0ab9e921b2ac15eb8a3c9a89de`. JDK 17, Gradle 8.9 and Android SDK 35. Run the Gradle command from android and the remaining commands from the repository root. Use a disposable Android 13 emulator with both debug APKs and no Termux for the GUI checks.

```sh
gradle --offline --max-workers=3 :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug :sweep:assembleDebug :sweep:lintDebug
python3 tests/e2e/catalog.py
python3 -m unittest discover -s tests/e2e -p 'test_sweep_backend.py' -v
python3 tests/advanced_wifi.py
ANDROID_SERIAL=emulator-5576 python3 tests/e2e/sweep_recovery_gui.py
ANDROID_SERIAL=emulator-5576 python3 tests/e2e/sweep_gui.py
```

- The feature catalog validated 106 workflows. 146 JVM tests, two synthetic backend cases and nine advanced Wi-Fi cases passed. Lint reported zero errors, 302 Pocket warnings and 16 companion warnings.
- Reproduced the block on the earlier debug build with a matching verified receipt and no running cycle. Upgraded in place. Verified the unrelated receipt stayed blocked for Wi-Fi while BLE started, the prior session was neither stopped nor attached to the new survey, a matching interrupted receipt cleared, and both repeat and one-pass schedules reserved 43 minutes. Both were ended early and both archives verified. The existing GUI test also verified the signature gate, 45 expected fixture readings, ZIP readback, document export and reopening after a cold start.
- A separate development build on Android 13 ran the default dual-band schedule through its full ten-minute deadline. The fixture supplied a stale native ID with verified recovery before Start. BLE and Android Wi-Fi started together. BLE yielded for Classic, which received the last 27 seconds. The run finished in 600,023 ms. Automatic export saved 13 emulator observations, six receiver events and three field runs. All member checksums and the outer ZIP digest passed. The test emulator lacked Termux, so Pocket marked the archive as saved with gaps. This exercise covered scheduling and saving before the final USB fallback and long-lease changes. The 43-minute schedule on the release code was checked with early stops.
- Recovery rehearsal on the disposable emulator replaced 49 with code 50 built from the previous logic. Three survey ZIP hashes, schema 13, observation, event and run counts matched. SQLite quick check passed.
- On the physical LE2115, reproduced the block using the original launcher, backed up the database and prior surveys on-device, and verified the prior app against its signed artifact. Verified the owner's signature and all signed APK entries before installing via USB with `adb -d install -r`. Package SHA-256, original install date, Termux grant and Sweep version matched expectations. Start reached authorization. Pocket's bridge received the exact interrupted session and verified recovery, then removed its pending ID. Canceled before recording. Handset inspection reported ready. Compared all 1,550,293 prior rows across 26 application tables by row ID and every column. Zero differences. Both earlier survey ZIP hashes matched. No physical multi-radio collection, screen-off run, USB refusal or hour-long receiver renewal was attempted.

## Release and rollback

The local owner kit is `~/Desktop/DD-Pocket-Sweep-RC4.34`. The clean archive build used the product commit above in `DD_POCKET_PRODUCT_COMMIT`. Its unsigned APK matched the worktree build byte for byte.

| Artifact | SHA-256 |
| --- | --- |
| Unsigned 49 | `39b5a1a1e9ea4c46a5b9ce9a3dd2abbe52e1fb22a719130bb61f4026c8f3f639` |
| Owner-signed and installed 49 | `acf4434e92c70dd57c73aab41f2e340ed173632c2919bb8f96d574a34b2590c0` |
| Unsigned recovery 50 | `5c3ba4d786895d43046131b23573726e9df36b6791adb451ab2f4f3e54c027dd` |

If required, verify the private backup in the Termux owner backups folder, finish any live recording and run `./sign.sh recovery` privately in the owner kit. Verify the signed recovery package and install it as an update. This returns to RC4.33 behavior with the earlier Sweep limitation. Keep existing data. A future update after rollback must exceed code 50.
