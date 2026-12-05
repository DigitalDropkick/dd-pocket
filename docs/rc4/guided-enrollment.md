# Guided Bluetooth enrollment

DD Pocket Internal `0.6.0-rc4.2` (code 6) runs on the OnePlus independently of Termux and MeshDeck. The operator picks one owned asset before the first timed window. The resulting evidence applies to each exact advertising identity individually.

## Enroll a device

1. Open **Home → Known equipment → Enroll a Bluetooth device**. Select an existing item or choose **Create a new asset** and enter its friendly name. From an existing asset's detail view, **Enroll Bluetooth identities** opens the same workflow.
2. Keep the handset stationary and the owned device on. Tap **Capture baseline** and leave this screen open for 30 seconds. Each window shows its countdown and number of measured identities.
3. Switch off the selected device, allow it to finish shutting down, then tap **Capture powered-off window**. After that window finishes, turn the device on and wait for startup before tapping **Capture powered-on window**. An interrupted window can be repeated.
4. Open **Review changes**. The top candidates disappeared in the off window and reappeared in the final on window. Open an address to see per-window sample counts, independent same-radio controls, manufacturer and service data where advertised, and coverage limitations.
5. Tap **Assign to owned asset** only when the evidence supports the assignment. Each **Save assignment** applies to one address. Return to **Review changes** to confirm another address for the same asset. Verified confidence requires independent supporting evidence, such as an exact address on an owned device or in its authorized inventory. Until its first assignment is saved, a newly named asset is a draft.

A candidate is coverage-limited if a window reached the identity cap, no other identity of the same radio type was observed in all three windows, or the candidate lacked repeated readings at least three seconds apart in either on window. Independent evidence is required to save a limited candidate. A different address after restart stays separate. A quiet or missed advertiser can mimic a power cycle. For a held-out check, repeat the experiment later and inspect the same address and witnesses.

Android 13 guided enrollment listens to BLE results that the platform is already collecting. Some intervals can contain zero callbacks. The guide shows that outcome. Moving away from the screen interrupts the current window. This foreground workflow uses temporary memory and saves only explicitly confirmed assignments and their supporting evidence. Daily recording remains available through **Surveys**. [Android opportunistic scanning](https://developer.android.com/reference/android/bluetooth/le/ScanSettings#SCAN_MODE_OPPORTUNISTIC)

## Import a personal registry

Use **Home → Known equipment → Import registry JSON**, choose a local document, review the preview and tap **Import**. The preview includes asset names, identity counts and the number marked verified in the file. **Export registry JSON** writes a local `dd-pocket-personal-registry-v1` document and reads it back to verify the write.

An external inventory can use `dd-pocket-device-list-v1`. Give the inventory a stable `source`, a UTC Unix `confirmed_at_ms` timestamp in milliseconds, and each asset a stable local `id` and friendly `name`. Include individual `bluetooth`, `wifi` or `lora` address records with a written `evidence` string. Confidence defaults to `probable` and accepts `verified`, `probable` or `unclassified`. An optional Wi-Fi `hostname` must come from an authorized record. A repeated, identical import is safe. A conflicting assignment or incompatible change aborts the entire import and preserves existing records. A source key and device ID identify the asset across imports. Exported JSON contains private equipment data. [Synthetic example](../../tests/fixtures/rc42/external-registry.json)

**Home → Start passive monitoring**, **Live** and the bounded **Bluetooth → Start observation** radar all use exact registry matches. Verified and probable records have separate filters. The plot places friendly captions beside up to six non-overlapping matched points. Select a point or use the accessible list for a full name, freshness, RSSI history and advertisement metadata. Manufacturer IDs and service UUIDs describe advertised clues. The rings represent received strength in dBm and the angles are layout positions.

The saved emulator view shows the synthetic Bench Beacon name drawn beside its BLE marker. Virtual signal levels reflect the emulator setup. [Registered signal screenshot](guided/registered-signal.png)

## Build, sign and recover

Product `4467e06d12e85c13e259f3accbad145df513e11d` incorporates the reviewed queue fix in `deccdcd`. The unsigned SHA-256 is `4eb9462438328c1d417120d63f38ddf2b2ed8790ce585e524addc2e3fe758e81`. The optional Termux backend fingerprint is `9bcfe86d5736b6ed9e495bb73859626e8cf7f3c2be3946e01874aea4d5520cbf`.

In a private Acer terminal run

```bash
bash "$HOME/Desktop/DD-Pocket-RC4.2-Owner-Kit/sign-rc4.2.sh"
```

Enter your existing keystore path, alias `dd-pocket`, and password privately. The wrapper pins the reviewed unsigned digest. It checks the signed APK against the installed public certificate and the original ZIP contents. After active surveys have saved, the authorized in-place update uses `adb -s "$ONEPLUS_SERIAL" install -r DD-Pocket-0.6.0-rc4.2-signed.apk` from the kit directory. The installer can update the original code 4 package directly. Code 4 to code 6 adds the schema-5 registry tables. Code 5 to code 6 uses the same schema. Retain the prior kit and local exports. A post-upgrade software rollback requires a forward repair signed by the owner at a higher version code that supports schema 5. Uninstalling erases private app storage.

The build uses JDK 17, Gradle 8.9, Android platform 35 and Build Tools 34.0.0. From the reviewed tree run

```bash
gradle -p android --offline --no-daemon --max-workers=2 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
python3 tests/radar_window.py
python3 tests/dashboard_backend.py
bash release/verify-apk.sh unsigned android/app/build/outputs/apk/release/app-release-unsigned.apk 4eb9462438328c1d417120d63f38ddf2b2ed8790ce585e524addc2e3fe758e81 6
```

The debug GUI tests require an explicitly selected disposable API 33 emulator. `tests/asset_registry_emulator.py` exercises the asset-first windows, local document operations and conflict rollback. `tests/portable_registry_emulator.py` checks an external registry against isolated virtual Wi-Fi and Bluetooth, reads a friendly label from the actual radar pixels, and opens that identity's locator. `tests/export_wakeup_emulator.py` checks 65 queued jobs and verifies each ZIP and its protected source. `tests/rc4_emulator.py` covers offline collection, simultaneous completion and low-battery shutdown. The physical record is in [DEVICE.md](../../DEVICE.md).

For a controlled positive enrollment test, run one disposable Android 13 emulator with netsim's `--test-beacons`, its local HCI port, and an existing debug database. The test adds two virtual nonconnectable advertisers with known fixture addresses. A separate bounded Android survey provides scan opportunities for the passive listener. The GUI test observes three 30-second windows. It checks that the unconfirmed draft has zero claims, then checks each independent manual assignment and the evidence retained for each address. All traffic for these synthetic advertisers stays in the local emulator.

```bash
python3 -m venv /tmp/dd-pocket-enrollment-test
/tmp/dd-pocket-enrollment-test/bin/pip install bumble==0.0.236 uiautomator2==3.9.0 Pillow==13.0.0
ANDROID_SERIAL=emulator-5584 /tmp/dd-pocket-enrollment-test/bin/python tests/guided_beacon_emulator.py android/app/build/outputs/apk/debug/app-debug.apk
```

Both synthetic addresses produced 120 / 0 / 120 samples. Two independent virtual identities advertised in all three windows. The test confirmed each address individually to the one named asset. [Asset before baseline](guided/owned-device-before-baseline.png) · [Candidate review](guided/controlled-candidates.png)
