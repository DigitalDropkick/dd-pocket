# RC4.1 field handoff

DD Pocket Internal 0.6.0-rc4.1 uses version code 5 and package `com.digitaldropkick.pocket.internal`. The owner signs the update with the existing DD Pocket identity. The product commit is `3cfd5456c5b19e83dc3ae7700f9525fe1c755f7f`. The reproducible unsigned SHA-256 is `09b217c5c39e69d74d86664ec99e3a6a6d3c46159700752e32967111cf97106c`.

## Operation

- **Home → Start passive monitoring** opens Live Awareness. The display uses an in-memory SQLite database and discards its measurements when the Activity stops. Nearby Devices and precise location permissions enable the relevant Android APIs. The mode does not request GPS. Names, company IDs and service assignments are clues. Tap a plotted symbol or **Select a radar point** to follow one exact identity. The locator refreshes once per second, shows last seen, raw dBm and a five-sample median. The trend compares two groups of five fresh samples with a 4 dB threshold. Optional strengthening feedback uses the handset's haptic settings. Movement, reflections, body position and antenna orientation can all change RSSI.
- **Radio technology**, **Minimum received strength** and **Registry** filter the scope. The frequency of reports and the strength of their signals are independent. Markers fade over five minutes. “Fresh” covers the last 30 seconds. Radius represents received signal strength. The center saturates at −40 dBm and the edge at −120 dBm. Angle is a stable layout choice. Each BLE advertising identity keeps a separate point, including unnamed observations. A five-minute view can contain stale identities. Count labels describe advertising identities, not a census of physical devices.
- Android 13 opportunistic BLE receives advertisements when another Android scanner is already active. Ambient BLE can therefore remain quiet. Wi-Fi consumes successful system scan broadcasts and checks each BSSID's original measurement time. The app issues no Wi-Fi scan requests in this mode. Wi-Fi coverage consists of visible APs. Third-party clients, network membership and hostnames require separate evidence. The owned, Android-authorized DDM1 can supply fresh incoming RSSI through the existing single-owner USB receiver. Its temporary listener uses a local configuration handshake, skips GPS and durable survey/export writes, and releases the transport on exit. If a formal receiver survey is running it keeps ownership and its normal recording policy. [Android BLE scan modes](https://developer.android.com/reference/android/bluetooth/le/ScanSettings#SCAN_MODE_OPPORTUNISTIC) · [Android Wi-Fi scan broadcasts](https://developer.android.com/develop/connectivity/wifi/wifi-scan)
- **Home → Known equipment → Guided power-cycle enrollment** takes three operator-started 30-second windows. Hold the handset in place. Capture an on baseline, power down the owned equipment and capture the off window, then restore power, wait for startup and capture the final on window. A quiet scan provides weak evidence. Review source callback counts, same-protocol identities present across all three windows, address changes and coverage limitations. Select each assignment separately. Leaving during an active window requires repeating that window.
- **Add an exact identity** attaches a Bluetooth address, Wi-Fi MAC or mesh node ID to a new or existing owned asset. Record a friendly name, optional independently known Wi-Fi hostname, and supporting evidence. A clean on/off/on pattern with coverage can support a probable association. Verified status requires an explicit owner decision with an independent reason. A device label, an owned management screen or a separately authorized infrastructure record can supply that reason. Matching manufacturer/service fields never merge addresses. Bluetooth address type is unverified on the target API. Wi-Fi's local bit is a randomization clue. Only an exact confirmed address carries the asset label.
- The registry screen supports multiple identities, renaming, and confidence reviews with evidence history. Reviewing a claim as **unclassified** withdraws its friendly equipment label from the radar. Local JSON import previews the number of assets and requires confirmation. Identical reimports preserve the existing records. A conflicting claim cancels the entire import. Exports use the local document picker and read back the bytes for verification. An exported registry can contain private MAC addresses, hostnames and evidence.

### Emulator walkthrough

These captures show Android's disposable test environment and synthetic records. The Bluetooth beacons, Wi-Fi inventory and registry examples in them belong to the emulator.

| Screen | What to check |
| --- | --- |
| [Live radar](awareness/live-radar.png) | The Canvas count and source filter appear alongside the signal-strength rings. |
| [Live Awareness](awareness/live-awareness.png) | Temporary monitoring shows actual platform callbacks on the emulator. |
| [Signal locator](awareness/signal-locator.png) | The selected exact identity, measured RSSI, sample age and trend are visible together. |
| [Personal registry](awareness/personal-registry.png) | Review equipment, add another exact identity, or use a local file. |
| [Controlled enrollment](awareness/enrollment.png) | Each timed window begins with an explicit operator action. |

## Why RC4 showed an empty scope

The owner reported 1,388 advertisements in 30 seconds, 27 unique advertising addresses, 14 connectable identities, valid RSSI, no reported TX power and a completed, untruncated v2 report. The operator confirmed the **Bluetooth → Start observation** route. The bounded Activity kept its live observations in a private aggregation map and wrote the report archive on completion. It never inserted those callbacks into the command center journal. The separate survey service did insert its callbacks. The previous OnePlus acceptance verified the BLE Inventory, and the observer had left the separate Live source preference on LoRa.

The old scope polled a global projection of at most 1,000 rows every 2.5 seconds. At the reported rate the newest 1,000 advertisements span about 22 seconds. A quieter identity or different protocol could be displaced even inside the five-minute window. Rendering ran on the main thread. TX power, calibration, GPS and bearings were never prerequisites in the old plot.

Both survey routes now use the same BLE event projection and protected journal. The foreground Bluetooth Activity has an inline radar that stays visible while the v2 collector runs. Its retained metadata excludes raw proprietary payloads. The service retains its existing detailed records. Android boot-relative nanoseconds are converted once to Unix milliseconds and old batches keep their original measurement time. In-process invalidation coalesces inserts for the main thread. Expiry also runs when the scanner is quiet. A persisted source filter is visible with a **Show all sources** action.

For the five-minute window, **Received** counts journal rows before filtering, **Filtered** counts rows excluded by the active filters, and **Eligible** counts distinct identities with a qualifying latest measured RSSI. Repeated samples can raise Received without raising Eligible. **Rendered** comes from Canvas after drawing its hit targets. **Last UI update** is the time that frame was drawn. Dashboard density can limit rendered points. Its lower historical charts retain their labeled 1,000-row sample limit.

## Signing and recovery

On the Acer, run the following command in a private local terminal.

```bash
bash "$HOME/Desktop/DD-Pocket-RC4.1-Owner-Kit/sign-rc4.1.sh"
```

Use alias `dd-pocket`. The kit pins the public certificate independently verified on the installed code 4 APK. It verifies package, version, reviewed unsigned digest, modern signature and signed payload contents. The public and private artifacts stay separate. For the authorized OnePlus use `adb -s "$ONEPLUS_SERIAL" install -r DD-Pocket-0.6.0-rc4.1-signed.apk` after saving active work. Select the known physical serial explicitly. The operator can also install the verified file from the phone's package installer as an update.

The protected RF database advances from version 4 to 5 by adding asset and exact-identity tables and one index. Existing records, archives, signing identity and installed previews are preserved. The earlier RC4 APK expects schema 4. For recovery, retain local exports and issue an owner-signed forward repair with a higher version code and schema-5 support. The separate preview and Termux installations remain available. Preserve the previous RC4 kit, original app data and frozen baselines.

## Test boundaries

The Acer unit tests cover RSSI-only events, callback clock conversion, smoothing, expiry, independent coverage controls, probable/verified evidence rules, rotation and duplicate assignments. The real SQLite radar query is exercised with a synthetic 1,388-row burst, a quieter earlier identity, same-millisecond rows, invalid RSSI, filter ordering, density, withdrawn classifications and exact matching. The disposable API 33 emulator supplies virtual radios and isolated storage. Its observations and screenshots support software and GUI verification only. The OnePlus acceptance record is maintained in DEVICE.md.

Production code omits a network permission. MeshDeck and its deployment were outside this release. The separate export-wakeup branch remains available for a later integration review.


### Reproduction on the Acer

The Android build uses JDK 17, Gradle 8.9, platform 35 and Android Build Tools 34.0.0. Run the following from the product checkout with the existing SDK environment.

```bash
gradle -p android --offline --no-daemon --max-workers=2 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
python3 tests/radar_window.py
bash release/verify-apk.sh unsigned android/app/build/outputs/apk/release/app-release-unsigned.apk 09b217c5c39e69d74d86664ec99e3a6a6d3c46159700752e32967111cf97106c 5
ANDROID_SERIAL=emulator-5582 python3 tests/live_radar_emulator.py android/app/build/outputs/apk/debug/app-debug.apk
ANDROID_SERIAL=emulator-5582 python3 tests/asset_registry_emulator.py android/app/build/outputs/apk/debug/app-debug.apk
```

The GUI tests require the disposable API 33 emulator with virtual Bluetooth beacons. The radar test uses Pillow and local Tesseract for pre-completion frame readback. The SQLite window test uses Python's standard library. The fresh clean rebuild and the downloaded CI artifact matched the unsigned digest above. The existing controller, PCAP and dashboard backend suites passed with synthetic inputs, as did the receiver wire fixtures using Meshtastic SDK 2.7.11. [Pinned CI build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47543182961)


### Preserved data and export timing

A fresh API 33 emulator accepted a real in-place update from the original code 4 debug APK to code 5. The schema migration preserved a pre-existing survey row, RSSI, operator identity note and a protected report file verified by SHA-256. The new registry started empty. Run `tests/registry_upgrade_emulator.py` with both debug APKs and a fresh emulator serial.

The existing survey acceptance suite saved BLE (246 observations, including 29 screen-off), managed Wi-Fi and offline GPS. All three ordinary exports completed. One of two simultaneous low-battery session completions remained pending beyond the suite's 75-second expectation. Both original sessions were saved before that timeout. Choosing **Evidence → Retry pending** recovered the final export, verified by reading its SHA-256. The separate queue fix is `2b04743f339dde59384b0bb87c5447baeab80c30` and is outside the immutable code 5 signing candidate.


The registry GUI additionally rejected a conflicting two-asset import after encountering a previously assigned identity or name. The transaction rolled back the earlier new asset and preserved the original owner record. All test device names and documents in this check were synthetic.
