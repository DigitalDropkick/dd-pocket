# Guided Home identification test

## Starting evidence

The reviewed checkpoint is `555be5234ecf7d29c304b8c166818d596a2b0c3b`. RC4.25 already records BLE advertisements, local Bluetooth events, Android Wi-Fi, protected Classic inquiry and optional receiver GPS. Its cycle scheduler gives Classic a separate end slot and links source sessions to their owning run. Guided enrollment already compares three 30-second windows for a single owned device. Its window ends when the operator leaves that screen. Historical surveys and operator notes preserve earlier evidence.

The requested experiment needs six separately confirmed, durable stages, alert delivery between stages, per-stage session ownership, a comparison against the complete journal and a private analysis export. Reuse the field service, receiver scheduler, GPS-only receiver and registry review. Store experiment state separately from the frozen Home reference. Keep only synthetic identities in tests and release documentation.

The six stages total 40 minutes of collection. Time spent waiting for the operator or paused is excluded. Read the instructions before changing a device. Only the operator confirms that a physical change happened. Keep the OnePlus on Home Wi-Fi independent of the iPhone hotspot. A Bluetooth connection in use can prevent Classic inquiry. Record this as limited coverage.

## On the OnePlus

Open **Home → Guided Home test → Start baseline**. Enter priority addresses if desired. Tap **Prepare** to save a waiting experiment. Keep the phone on Home Wi-Fi and leave its Wi-Fi association and Tailscale connection independent of the iPhone. **Confirm and start stage → States confirmed** is required at every stage.

| Step | Recording time | Confirmed state or action |
| --- | ---: | --- |
| Home-Baseline | 10 min | Normal starting state. Hotspot and both Apple Bluetooth radios on, Beats off. |
| iPhone-Hotspot-Off | 5 min | Disable only the iPhone hotspot. |
| iPhone-BT-Off | 5 min | Disable iPhone Bluetooth in Settings. Keep the hotspot off. |
| iPad-BT-Off | 5 min | Disable iPad Bluetooth in Settings. Keep the earlier changes. |
| Beats-On | 5 min | Power on the headphones. Both Apple Bluetooth radios and hotspot stay off. |
| Everything-Restored | 10 min | Restore both Bluetooth radios, hotspot, and the Beats to their original states. |

Keep the handset and owned equipment stationary. A notification opens the stage screen when a change is due. Its dedicated notification channel requests sound and vibration. Android notification permission, alert volume, channel settings and Do Not Disturb govern delivery. Pausing seals a segment. Confirming resume starts a new session for the remaining time. A lost service or boot pauses the experiment and retains recorded evidence. Abort saves the existing segments and leaves restoration of the other equipment with the operator.

Android Wi-Fi runs alongside BLE. At the end of each stage, the established cycle scheduler reserves up to 30 seconds for supported Classic inquiry. A connected PAN, another Bluetooth profile or busy adapter can withhold inquiry. GPS requests use the existing receiver service in GPS-only mode. An independent radio owner retains its receiver. Native Wi-Fi and LoRa have separate controls. Android controls scan delivery and may supply cached scans, and Classic inquiry only observes responding devices. [Android Wi-Fi scans](https://developer.android.com/develop/connectivity/wifi/wifi-scan) · [Bluetooth Classic discovery](https://developer.android.com/develop/connectivity/bluetooth/find-bluetooth-devices)

## Reading and exporting evidence

Open **Stage comparisons and candidates**. Each stage shows distinct addresses and radio roles, recording windows, callback counts, signal statistics and coverage. New and returning describe exact identities within this experiment. A quiet or interrupted source restricts the interpretation of a disappearance. OnePlus Android 13 does not report BLE address type in the existing collector. A single address may rotate; different addresses retain separate histories.

Priority history queries the original indexed observation journal, registry roles and explicit Home survey assignments preceding the experiment. Archived aggregates, cached rows, native journal rows and indexed legacy summaries have separate provenance. A candidate requires comparable source coverage on both sides of a confirmed action. The final restored state changes several devices at once and gives limited corroboration. Accept, reject or defer a suggestion in the experiment. For independent verification use the existing radar detail action **Compare with my device**.

**Export private test ZIP** saves an owner-selected local file with the trial, action markers, raw linked rows, receiver events, per-stage comparisons, registry context, candidate decisions, checksummed manifest and summary counts. Cached and out-of-window records remain available for inspection. The copy is reopened and verified after writing. Private identifiers and GPS belong in the local export.

## Validation

Run the JVM suite with `:app:testDebugUnitTest`. On a disposable Android 13 emulator use `tests/e2e/guided_home.py` with the debug APK. Its regular gate opens the operator workflow, records, pauses, force-stops the idle app, resumes, aborts, inspects raw session membership and verifies the exported ZIP. The optional `--full-time` path runs the entire 40-minute sequence at full duration. A synthetic operator advances the emulator. Physical operator responses, radio measurements, sound and vibration require separate OnePlus acceptance.

The separate `tests/e2e/guided_home_comparison.py` gate starts from a clean disposable debug installation. It seeds six time-bounded synthetic sessions with independent expected totals, repeated advertisements, equal address bytes in different protocols, cached and out-of-window rows, receiver fixes, a historical Home link and one verified fixture. It uses the actual review controls and local file picker. The exported raw row IDs, per-source counts, medians, extrema, rates, return patterns, candidate decisions and checksums are independently read back. Accepting an experimental candidate preserved the original registry membership.

On the Acer, run `python3 tests/e2e/verify_guided_home.py /path/to/DD-Pocket-Home-TEST.zip` from the product checkout. It reads a local private export and prints aggregate counts. It verifies member hashes, source-session membership, raw totals and confirmed durations. For stages recorded in one uninterrupted window it independently derives source counts, exact identities, comparable changes and RSSI statistics. A resumed stage in export schema v1 has one flat recorder list across its separate segments. The verifier explicitly limits that stage to the available raw and manifest checks.

During a separate emulator fault test, dropping managed Wi-Fi sealed the active segment with its elapsed time and the reason. Restoring Wi-Fi left the experiment paused until operator confirmation. Android also registered the stage channel at high importance with the system notification sound and vibration enabled. Actual sound, vibration and handset behavior remain physical acceptance items.

The full wall-clock rehearsal completed six separately confirmed windows of 600, 300, 300, 300, 300 and 600 seconds. The first continued while the activity was in the background. On the final product build the same trial reopened and exported 58 raw observation rows and 848 receiver events. The 58 comprised 40 in-window emulator Wi-Fi observations, 12 local Bluetooth records and six older cached Wi-Fi results outside the accepted intervals. Each cached row remained in the private raw export. Independent readback reproduced all six in-window source totals, signal summaries and exact address changes. The separate fixture provided BLE, Classic and multiple-identity comparison coverage. These are emulator measurements and synthetic operator confirmations.

For the physical test, first verify the installed code, managed Home Wi-Fi and available phone battery. Open **Home → Guided Home test → Start baseline**, enter the owner-supplied priority addresses and choose **Prepare**. The owner confirms the starting state before the first ten-minute window. Check a stage-change notification on the handset for visible, audible and haptic delivery. For each step, record the actual action time and any missed or refused receiver. After the restored window, independently verify the exported ZIP and compare the three nominated addresses against the complete current handset journal. Keep the resulting raw data on the owner's devices.
