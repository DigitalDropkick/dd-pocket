# Receiver coverage and recovery

## Reading the status

Open **Receiver coverage** in Live. Tap a source to inspect it. Refresh reads an updated snapshot on a worker. Android feature declarations, permission grants and requested settings describe different conditions. The view never starts a collector, changes the native guard or requests permission. A saved recorder must match both the current session and a recent receipt before the view reports its latest save as current. The source card lists up to six recent intervals.

The native monitor distinguishes backend frequency, latest saved beacon, per-channel reported dwell and known capture drops. Unknown hardware or over-air losses remain unknown. For twelve channels at 60 seconds in four groups of three, the minimum plan time is **15 min 58 s**. This includes 720 seconds of requested dwell, three 60-second managed gaps, a 10-second initial eligibility delay, 6 seconds per mode entry and 2 seconds per tune. The scheduling budget of **28 min 10 s** substitutes the existing per-group deadlines and safety reserves for dwell and setup. Preflights, retries, holds and actual restoration can extend the pass. Group rotation can cross a recording boundary.

USB LoRa is an external receiver. Its own packet counts stay separate from normalized rows and the station. A USB heartbeat does not establish a current GNSS fix. The view shows fix time, accuracy and any mock marker without coordinates. The optional **Read cached cell counts once** action requires existing precise-location access and Location enabled. On the supported Android targets [TelephonyManager returns cached infrastructure data](https://developer.android.com/reference/android/telephony/TelephonyManager#getAllCellInfo()) without a refresh request. Only registration counts and [modem cache age](https://developer.android.com/reference/android/telephony/CellInfo#getTimestampMillis()) are shown. No cell identifiers are displayed, saved or exported. NFC, Wi-Fi discovery and UWB checks report system features only.

## What the recorder measures

Pocket keeps one small receipt per source at `capture/v1/<source>` in the existing receipt table. A closed Android run also carries a `capture_summary` session event. The nested `capture` object uses version 1. No schema migration or change to historical rows is required. Existing records without these counters retain unknown timing.

| Evidence | Interpretation |
| --- | --- |
| `started_ms`, `updated_ms`, `state`, `detail`, `mode`, `filter_status`, `next_ms` | Wall-clock milliseconds, last observed condition, requested settings and next scheduled check where known. The display treats receipts older than 15 seconds or from the future as historical. |
| `intervals`, `active_ms` | Each interval contains start and end in wall milliseconds and duration on the boot clock. An open end is null. Registration or owned inquiry time includes quiet periods and possible Android suspension. RF airtime is unknown. Up to 64 closed intervals plus the current one are shown. Totals include older intervals counted by `omitted_intervals`. |
| `callbacks`, `filtered_callbacks`, `last_callback_ms` | Android BLE results by registration, managed scan completion broadcasts or owned Classic responses. Completion can contain zero fresh readings. |
| `accepted`, `inserted`, `cached`, `duplicates`, `rejected`, `failed` | Fresh candidates, fresh inserts after commit, separate cache candidates, detected repeats, excluded callbacks and failed fresh writes. Phone adapter records stay separate. Existing `write_health` includes all submitted journal rows. |
| `last_measured_ms`, `committed_measurement_ms`, `last_commit_ms` | Newest accepted and committed measurement times, then wall time after the SQLite transaction returned. |
| `last_commit_lag_ms`, `max_commit_lag_ms`, `commit_lag_total_ms`, `commit_lag_count` | Monotonic callback-to-commit delays for inserted fresh observations. A missing delay is −1. Divide total by count only if count is positive. |
| `queue_peak`, `rf_loss`, `interrupted` | Peak queued batches, unknown upstream packet loss and interruption flag. The writer closes reception at eight queued batches and drains accepted rows. After a service restart, new counters cover only the resumed interval. |

Android [documents suspension of unfiltered BLE scans](https://developer.android.com/reference/android/bluetooth/le/BluetoothLeScanner) with the display off. The second Android 13 registration requests AD types 01, 02, 03, 06, 07, 08, 09, 16, 20, 21 and FF. That list omits 04, 05, 19, 2A and 2B. Another field can still trigger delivery of a combined record. The list stays unchanged pending matched known-broadcaster trials. A request alone cannot establish controller acceptance. Errors appear separately.

[ScanResult measurement time](https://developer.android.com/reference/android/bluetooth/le/ScanResult#getTimestampNanos()) gates each scanner generation. A delayed result from either registration can arrive after a display change. The last 2,048 decoded address and nanosecond tick pairs suppress exact repeats before listener and journal delivery. The existing per-session journal key still protects older repeats. A wall-clock jump of at least two seconds is flagged in the observation. Screen state refers to callback time. Samples from expired generations cannot enter a later run.

### Checking the BLE clock

In the next build after RC4.41, field callbacks use one pair of clock readings.
The recorder subtracts the elapsed delay in whole milliseconds from the
callback wall clock to obtain measurement time. In a saved advertisement
`at` should equal `callback_ms - callback_delay_ms`. The delay must be
nonnegative. Check the same values against the journal time when reading a
private export. Submillisecond precision remains in the original boot
timestamp used for the observation key.

Older recordings can have small differences because the two calculations
used separate clock reads. Keep those records unchanged. Use their recorded
measurement times and flag uncertain boundary cases. A missing callback
field means this check is unavailable. The comparison cannot calibrate the
phone's wall clock or establish when a transmitter sent a packet.

## Guard and pause behavior

### Two BLE deliveries for one probable reception

Exact tick equality can miss deliveries with slightly different measurement times on the two registrations. RC4.39 also checks the same address, complete bytes, RSSI, PHYs, legacy and connectable flags, SID, power and periodic interval. A match needs opposite delivery paths, a single compatible prior entry, measurement times at most 5 ms apart and callbacks at most 250 ms apart. Each entry can match once. The in-memory window holds at most 128 entries. Missing or ambiguous evidence keeps the reading. This check is conservative but cannot prove RF uniqueness. It can miss a late mirror or combine two indistinguishable transmissions within the window.

The receipt stores `ble_overlap_version` 1, `ble_overlap_callbacks` and `ble_overlap_max_skew_ns`. Exact repeats still use `duplicates`. Raw samples already saved under earlier builds stay in the journal. Mixed delivery receipts without this check are flagged in Saved, the offline reader and MeshDeck. Offline `ble_receipts` counts final reports by delivery quality, including unverified counters. A period may contain a final report without its earlier samples, or samples without a final report. These totals never change the sample count. Shared exports omit original receipt details.

Bluetooth Classic is active discovery. New Sweep settings and each guided segment require explicit selection. Previously saved choices remain in effect. Inquiry still requires the existing connection and PAN guards. BLE pauses and resumptions receive separate interval records. Failed interval writes retain a stable receipt ID for retry after one second, at closing and on service startup. The outbox holds up to 64 pending state changes and never stores radio observations. An overflow uses a direct journal attempt and records a gap on failure. A crash before asynchronous preference storage or a persistent storage failure can still lose an event.

Managed Wi-Fi reads pause while a native recovery reservation is held. Readings measured before resumption are cache evidence. A matching terminal session and verified recovery, or a newer verified operator restoration, releases the reservation. A prior run can only be checked. A late receipt from the current run follows the same guarded group rules as a timely reply. A new power or temperature hold during an owned native start requests a guarded stop. The existing backend deadline and recovery proof still apply.

For a custom group, a complete or quiet terminal result must also report each selected frequency once, its correct requested duration, completed channel state and at least the requested listening time before the group advances. Listening time cannot prove useful reception. Presets retain their existing bounded capture timeouts. Partial, cancelled and interrupted receipts release a verified reservation without advancing the group. Grouped runs reserve 60 seconds for managed Wi-Fi after resumption. The next native preflight defers an overlapping managed request. Android can delay or decline a scan, so the reserved minute alone cannot establish a fresh measurement.

When Sweep stops during a native capture, the reservation retains the original owner. Pocket queues its matching terminal receipt for the existing ledger and includes it in `native-receipts.jsonl`. A verified manual restoration alone cannot supply capture timing. The save job waits up to the existing two-minute grace period for the final receipt. Missing or short timing appears in the archive limitations. A later receipt can be included by repacking. Saved archives are never silently rewritten. A crash before asynchronous storage completes or a persistent storage error can still leave a gap.

For Sweep and continuous receiver renewals, Android accepting a service start leaves the request pending. The USB / GPS worker acknowledges the matching run and request with its actual deadline. Superseded requests are ignored. After three unanswered attempts spaced at least 12 seconds apart, a gap is marked and the next recording cycle can retry. An independent owner keeps its session. A lease confirms recorder ownership only. Check packet and GPS times separately.

A peer-mode Bluetooth recovery hold is bound to the actual in-process request and its survey ID. Only a matching terminal start, session or stop response with verified recovery can release that request automatically. A later hold, local handset operation or unrelated peer is independent. The existing operator release and deadline still apply.

## Repeatable checks

Run the focused suites from `android` with the established offline Gradle environment.

```sh
gradle --offline :app:testDebugUnitTest \
  --tests '*CaptureReliabilityTest' --tests '*ReceiverCoverageTest' \
  --tests '*NearbyCycleTest' --tests '*RotationTest' \
  --tests '*ManagedWifiTest' --tests '*SweepTimingTest' \
  --tests '*SweepRecoveryTest'
```

These seven suites passed 50 tests in isolated JUnit 4.13.2 on JDK 17 with SDK 35 and the existing debug dependencies. They cover time gates, duplicate handling, bounded counters, cache separation, stale status, interrupted intervals, late receipts, measured channel timing, receiver renewal tickets and scheduling. These checks use synthetic inputs. They do not exercise the handset or prove service or radio behavior.

On a disposable API 33 emulator with both debug apps and no Termux, run `ANDROID_SERIAL=emulator-<port> python3 tests/e2e/sweep_recovery_gui.py` using the existing uiautomator2 environment. It checks default and whole-pass group settings, stale and interrupted recovery, one saved summary per BLE lease, a synthetic missing pause followed by a duplicate retry, and ZIP member hashes. This fixture force-stops only the debug apps and seeds synthetic preferences.

For physical validation use one stationary receiver and known reference broadcasters. Keep Classic off. Compare equal BLE intervals with the display on and off, then the existing authorized mixed schedule. Record filter errors, actual listener time, callbacks, committed rows, largest gaps and charging or thermal state. Repeat in reverse order if results differ. Neither a quiet interval nor one mixed run diagnoses interference.

## Repeat duration

**Sweep → Settings → Repeat until stopped → Repeating recording cycle** offers 20, 40 and
60 minutes. These choices set recording boundaries only. The default for newly started
repeated Sweeps is 20 minutes. Previous radio choices and one-pass durations are unchanged.
Each full channel dwell still needs a separately verified recovery path. A larger lease uses
the next safe option or the minimum safe duration for an unusually long single group. Check
the effective cycle shown in settings and confirmation. The archive records both requested
and effective minutes. Every enabled Classic inquiry still pauses BLE and requires Bluetooth
to be free. The two-minute interval remains optional.

## Powered BLE comparison

In a BLE recording or Sweep settings, **Request balanced BLE on powered starts** is
optional and off initially. Sweep remembers the operator's choice. At each registration
Pocket requests balanced scanning only on external power with a valid battery reading above
20%, Android thermal status none or light and no retry in progress. Missing health data,
hotter states or a retry select low power. Disconnecting power during a working registration
does not force a restart. Existing battery, temperature and recovery protections still apply.

A closed receipt records `ble_balanced_requests` and `ble_low_power_requests`. They count
requests, including attempts that may fail. Android decides which scan windows reach
the controller. Compare occupied measurement seconds and the longest silence, including
the interval edges, on the same stationary known reference. Separate screen state at
callback, scheduled Classic pauses, listener time and unknown reception loss. For one
matched comparison keep the same USB power source, receiver position and broadcaster,
alternating screen order. Report write counters and latency separately. Do not infer a
missed packet count from a quiet window or expand the filter list on that basis alone.

On the signed Android 13 handset the powered balanced request improved the number
of seconds with a saved reading during a short screen-off comparison. The improvement
persisted on the bonded reference after excluding the first and last ten seconds.
This was one pair of trials at different times. The setting remains opt-in. For an
externally powered stationary survey, compare both modes before choosing. Track
battery and thermal status during the longer run. A larger total alone is inconclusive
when a receiver supplies bursts or both Android scan registrations deliver a result.

`interval_modes` aligns with `intervals` and records the request for each retained
registration. `ble_scan_gaps` counts primary failures, coalesced until a new accepted
reading. A recovered gap marks coverage partial. A transient start failure can retry
twice at 31-second intervals if the same permitted BLE slot still has time. Retries
use low power for the remainder of the lease. A denied permission, invalid argument,
unsupported feature or duplicate start closes the attempt. A filter-only rejection
is shown separately from failure of the primary scanner.

### Private channel reports

The optional private relay reads sealed `NNNN.dwell.json` files beside the existing
native inventory. It checks the digest, numeric filename and channel, duration,
outcome, and a small allowlist of timer fields. A mutable listening receipt waits
for the next refresh. Packet files and console logs stay out of this path.
A final channel report may accompany zero beacons. Transfer and publication at an
unchanged journal cursor are supported. Elapsed listening starts at capture tool
readiness, independently of the recorded frame timestamps. Preserve any timing
discrepancy without moving observations to fit a timer.
