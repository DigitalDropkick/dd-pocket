# RC3 field command center

**Live** opens first. **Radios** starts a bounded collector, **Map** shows receiver fixes, **History** compares and exports saved evidence, and **System** shows instrument health. The original dashboard, BLE archive, PCAP reports, Wi-Fi recovery and independent Termux commands remain available. [RC3 source](https://github.com/DigitalDropkick/dd-pocket/commit/b6a56c07fe5ad213906e920cb5157eece673a780) · [Owner acceptance and rollback](acceptance.md) · [Architecture and compatibility audit](architecture.md)

## Android 13 walkthrough

All images and the recording are from an isolated 1080 × 2400 API 33 emulator. The synthetic scenario uses invented identifiers and receiver coordinates. The debug build reads a fixture only from its own private directory and keeps its training journal separate. The release has a field journal and the permanent Internal package ID.

| Live | Radios | LoRa survey |
| --- | --- | --- |
| [![Signal scope](screens/live.png)](screens/live.png) | [![Collector control](screens/radios.png)](screens/radios.png) | [![USB survey](screens/lora.png)](screens/lora.png) |

| Map | History | System |
| --- | --- | --- |
| [![Receiver map](screens/map.png)](screens/map.png) | [![Saved evidence](screens/history.png)](screens/history.png) | [![Instrument health](screens/system.png)](screens/system.png) |

The scope plots relative received signal strength in dBm with stronger values toward the center. Its angular slots separate marks visually. LoRa circles, Wi-Fi squares and BLE triangles also have text equivalents in the activity list. A recent first observation in this journal has an amber ring. A white tick denotes a site-matched operator label or a local BLE bond. Tap a mark or a list row for its source, time, sample count, relationship evidence and measured units. Pause freezes the display while collectors continue their bounded runs. The sweep honors Android animation settings. [Selectable evidence](screens/signal-evidence.png) · [Landscape at 130% text](screens/landscape.png) · [Emulator recording](screens/scope.mp4)

A LoRa survey has a configured duration and antenna label. GPS starts unchecked. The dashboard separates Android USB consent, verified nonce, receiver identity, fresh RF and missing fields. Source age comes from the observation clock. A historical packet retains its delivery and receive times. The reception chart uses fresh RF samples with actual SNR. Screen-off Android BLE coverage is limited by the platform's unfiltered-scanning policy. [Survey configuration](screens/configure.png) · [BluetoothLeScanner](https://developer.android.com/reference/android/bluetooth/le/BluetoothLeScanner)

The map places GPS fixes in a local east/north projection with a scale bar and reported accuracy. RF correlation requires a fresh LoRa packet and a receiver fix within 15 seconds. An emitter's bearing or position cannot be derived from these marks. The local map supports small survey areas. Site-search, terrain and repeater models remain MeshDeck analyses. [Position detail](screens/position.png)

**Take snapshot** saves a five-minute window across the available sources, source states, row-weighted RSSI distributions, first-seen scoped identifiers, dwell coverage and site-scoped frozen-reference evidence. Including a fresh receiver fix is a separate choice each time. A snapshot comparison lists identifiers observed only in each window and the source states in both windows. Scope and coverage differences can explain a change. [Snapshot evidence](screens/snapshot.png) · [Snapshot comparison](screens/comparison.png)

## Measurement contracts and limits

| Source | Clock, value and coverage |
| --- | --- |
| LoRa | The radio supplies packet receive time, RSSI in dBm and optional SNR in dB. The backend records delivery time, nonce, session ID and USB segments. A fresh packet has supported LoRa transport, measured RSSI and a recent radio timestamp within the current segment. MQTT reports, local packets, undated packets and uncertain radio clocks remain distinct. Equal valid hop counters support direct reception. Decreased valid counters support a relayed path. |
| Native Wi-Fi | Each completed verified beacon dwell contributes AP/frequency rows, sample counts and mean/min/max dBm. Its clock is the completed dwell file's modification time. The report also carries failed tuning, empty observations and terminal recovery status. Native reception temporarily interrupts managed Wi-Fi. Existing locking, local consent, recovery and import rules remain in force. |
| Android Wi-Fi | Passive platform scan broadcasts. The measurement clock is Android's per-result elapsed time translated to wall time. The initial platform cache remains labeled. The app does not request new scans or set Wi-Fi state. |
| Bluetooth LE | Bounded low-power foreground scan of advertised metadata. Event time comes from the Android scan timestamp, RSSI is receiver dBm and bond status comes from the local adapter. Android suspends unfiltered BLE scanning with the screen off. Android scheduling and silence both affect sample counts. |
| Freshness | Live requires a verified local RF observation in the last 30 seconds from the matching source session and a current source receipt. A listening USB link can have zero fresh packets. Cached, historical, simulated, disconnected, insufficient and failed states are visible; a saved receipt cannot advance the measurement clock. |
| Display limits | The live journal query displays up to 1,000 recent rows. A Termux read exposes the latest 96 packet receipts, 64 receiver fixes and 128 AP rows per native channel. High rates or a closed dashboard can leave gaps in this projection. The LoRa SQLite journal and sealed JSONL retain the session's underlying rows. History shows the newest 25 snapshots and 32 Termux survey summaries. Snapshot coverage records projection limits. |
| Storage and power | The Android field DB is app-private. Termux keeps `~/.local/share/dd-pocket/lora-rc3/surveys.sqlite3`, its scoped field receipts and sealed survey exports locally. System shows phone battery and charging state, Android RF journal bytes, free space, and the last reported Termux USB journal bytes. USB radio current draw is unmeasured. |

The optional field foreground service owns a bounded partial CPU wake lock. It releases the lock when its final job ends. When a direct USB start is issued it looks for the matching Termux receipt, and releases its lease if that receipt is missing or stale. Pause, stop and deadlines keep the Termux journal. A manual CLI launch runs independently of that Android lease. Production power management on the OnePlus still needs acceptance.

## Reproduce the checks

Use a clean checkout of `b6a56c0`. The CI workflow supplies disposable Termux home and prefix directories, JDK 17, Gradle 8.9, Android platform 35 and Build Tools 34.0.0. Run `tests/*.sh` using Bash, `python3 tests/dashboard_backend.py`, and the SDK-backed synthetic worker test in a development virtual environment with `meshtastic==2.7.11`. The Python SDK test uses emulated libusb transfers and the actual Protobuf encoder and decoder. [Integration workflow](https://github.com/DigitalDropkick/dd-pocket/blob/b6a56c0/.github/workflows/integration.yml)

```bash
python tests/field_lora.py --sdk
gradle -p android --no-daemon --max-workers=2 :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
```

For the MeshDeck compatibility test, put the reviewed `cb42d3b` checkout's `src` directory on `PYTHONPATH` and run `python tests/meshdeck_station.py` in the development SDK environment. It runs the original importer against an in-memory SQLite store and checks station-scoped deduplication, hop evidence and receiver-only position handling.

For screenshots, install the debug APK on a disposable API 33 emulator and set `ANDROID_SERIAL` to its explicit `emulator-…` serial. Then run `python3 tests/rc3_emulator.py OUTPUT_DIRECTORY`. The runner refuses a physical device, checks the emulator property and uses the debug package's private fixture. The physical gates and the owner-signed procedure are recorded separately. [Acceptance matrix](acceptance.md)
