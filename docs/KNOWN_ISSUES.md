# Known issues and validation limits

## Beacon field and hardware coverage

Earlier text-only sweeps can retain an SSID, frequency and signal while lacking the original product or security elements. RC4.31 saved the receiver header and full beacon bytes in the tested OnePlus sweep and targeted hold. The inspector interprets the measured signal, noise, receiver frequency and other fields. The sampled antenna index and vendor namespace are available in the raw receiver header and have no separate on-screen labels yet. The selected AP advertised security and radio capabilities and supplied no WPS product string in its 40 sweep beacons. Sustained storage growth and recovery under long-duration load remain unverified. Manufacturer prefix registration and product claims require separate ownership evidence. [Evidence limits](validation/passive-bssid-evidence.md)

## OnePlus USB enumeration before LoRa permission

With the owner-confirmed radio attached, RC4.29 had two physical checks where the OnePlus reported host mode and no external USB descriptor. The same phone’s retained history contained four attachments of the validated DDM1 model. RC4.30 makes this situation observable and keeps the survey pending until permission or timeout. The phone, cable and radio data path still needs a successful enumeration. Current-build USB prompt, handshake, fresh reception and same-radio reconnection remain open physical tests. [Diagnosis](validation/lora-survey-start.md)

## Sweep acceptance

The companion requires Pocket RC4.29 or later with matching owner signature and Termux tools. If the existing read-only DD-Pocket-Reports grant is missing, native records remain on the phone; the companion labels the gap and supports rebuilding after relinking. A privately staged folder ZIP is a local export. The OnePlus may throttle managed scans or skip Classic discovery on a busy Bluetooth link. Native long custom passes, mixed-receiver screen-off stamina and cross-app enrollment on the owner-signed packages still need field verification. [Workflow](validation/pocket-sweep.md)

## Guarded root Wi-Fi listening

Code 39 requires a second interface even for a Home beacon sweep. The owner reproduced the block with a saved Bluetooth tether lacking an address. Code 40 gives an operator holding the phone a local watchdog path. Its signed quick sweep completed and recovered on the OnePlus. Code 41 custom timing has host and emulator coverage. Physical cancellation, battery use, screen-off duration and restoration after a long sweep still need measurements. Android can choose a different saved AP or DHCP address on reconnection. If the phone or all of Termux shuts down, local inspection may be needed. [Home procedure](rc4/advanced-wifi.md)

Code 39 still needs a signed OnePlus run to establish actual RF listening and reconnection times for the longer profiles. The reported plan is a listening-time budget across selected channels. A delayed tune, alternate peer loss or the five-minute stop deadline can leave only part of the requested coverage. Each saved channel and the final recovery receipt can be inspected. [Field acceptance](../PLANS.md)

## Wi-Fi transmitter coverage

Single-channel primary-only listening can miss clients using bonded channels. A probe search has no proven AP association. A household AP station table was unavailable during this release test. [Field measurements and remaining checks](validation/wifi-roles.md)

## RC4.24 acceptance and coverage

The iPhone can be paired and its hotspot enabled while the OnePlus lacks an IPv4 address on the Bluetooth link. This occurred on the signed hardware. Use **Live → Coverage cycle → Connect my saved recovery link** to check the separately routed peer. Pocket needs that reply before scheduling a disruptive native survey. A site range or permission change does not address an unavailable link. [Paired hotspot steps](validation/nearby-rounds.md)

A fresh indoor GPS fix can still overlap a boundary. The native scheduler now retries within its permitted start window and reports the limiting condition. If all checks fail, the native coverage count can legitimately be zero. A supervised owner-signed capture and its recovery receipt remain outstanding. The retained cycle status covers eight intervals. Original measurements and backend receipts follow their existing retention.

The new Find gauge has physical receipts for a quiet enrolled BLE interface and one measured Android Wi-Fi sample. Its trend engine also has emulator and archived field-data coverage. Its detection delay, wrong-way indication rate, loss recovery and power use during a controlled physical walk remain unmeasured. Private room plans and saved points use application preferences outside the SQLite analysis export. An existing registry assignment may have no advertised comparison profile until an operator reviews it. A public BLE advertisement format can be shared by many unrelated devices. [Operator guide](validation/device-finder.md)

The signed code 30 handset now shows Home and Car. Independent readback and pending field checks are recorded in [the device ledger](../DEVICE.md).

## Signal-history field acceptance

RC4.23 needs a controlled approach/departure and measured battery comparison on the signed OnePlus. Incomplete time bins, sparse receiver coverage and receiver movement limit inference. The interface identifies these gaps. [Acceptance protocol](validation/signal-history.md)

## GPS and historical site grouping

A 15 m receiver footprint can be smaller than indoor location uncertainty. An operator-confirmed Home recording can be assigned explicitly. Automatic whole-survey GPS contribution holds out recordings with an uncovered interval, overlapping boundary, or missing provider evidence. Consolidating two labels attaches their measurement histories. The original reference memberships stay separately reviewable and retain their original authority. An existing Home site with multiple saved references appears once in the site picker and expands to its reference list.

## Cumulative location evidence

An existing site association can resolve to a valid survey from a different receiver. The inspected Car link refers only to LoRa rows. Its original records stay in the LoRa history. A newly opened Home can show zero contributions while its historical picker contains many items.

Older aggregate BLE archives may predate an explicit recording relationship. Capture timestamps on legacy native reports can have survey-level precision. A FieldKit scan with unknown cache age is reviewable but cannot establish fresh presence. A report location, an SSID or one mobile advertisement does not verify a receiver position. Backend-only captures first need to be opened under Saved results. Initial calculation on large histories runs on a background worker and shows progress. [Historical accounting](validation/cumulative-locations.md)

## Private station and mobile field view

The live handset panel requires active durable recordings and a reachable phone. The station keeps its last verified state during a phone outage. Completed phone archives arrive on the next successful five-minute check. The local Android export badge changes only through its own trusted acknowledgement mechanism. Direct physical-touch acceptance of the new web screen and a new controlled mesh transfer are outstanding. [Field evidence and workarounds](validation/pocket-station.md)

## Identity evidence and physical coverage

RC4.21 and earlier host tools applied Ethernet's group bit to Bluetooth records and undercounted authorized historical site sightings. The corrected host collector and reconciliation have a typed-address regression. Code 25 can read the corrected evidence-only local preview. The old selection dialog shows entries that are already saved and can open with no rows on an evidence-only import. Code 26 reports the counts explicitly and filters exact assignments before review. On the signed code 25 handset a site without matching prior data counted 12 readings as new. Code 26 checks for saved evidence of the same radio role and identifies missing comparison coverage explicitly.

Existing host pairings can be historical. The authenticated desktop with a declined login, two unresolved asset or radio-role conflicts, missing AP station lists, unverified accessory slot numbers and privacy-preserving rotating identifiers limit positive attribution. Passive observation cannot promise a complete inventory of all transmitters in a room. A managed Wi-Fi scan supplies intermittent observations. Native monitor mode remains blocked until the alternate link passes its independent peer check.

## RC4.21 identity coverage

Some existing Bluetooth pairings disclose an address with no transport. Endpoints remembered by Windows can be historical. A known host address can have zero exact advertising matches in the supplied journal. The app retains source roles, host verification, observed times and operator confirmation separately. Review flagged AP/client or asset-name conflicts before applying changes. DHCP/ARP tables, operating-system caches, private MACs and partial scanner coverage each limit attribution. A signed handset slot experiment, independent owner/employer permissions for conditional devices and an authorized AP station-list snapshot remain open. [Acceptance procedure](validation/asset-discovery.md)

| ID | Reproduction and consequence | Status and next verification |
| --- | --- | --- |
| VAL-001 | RC4.16 labeled a sealed receiver session “closed” even when low battery produced a partial receipt. In Saved results the operator lost the reason the sweep ended. | Corrected in `980e8a2`. The emulator opened the partial entry and original critical-battery reason twice, including after process restart. RC4.17 contains this fix. |
| VAL-002 | The previous CI built the APK and tested the backend and JVM. It missed real navigation, saved-result labels and local file-picker failures. | The API 33 workflow rehearses the schema upgrade and exercises eleven operator workflows, including reopening a pinned signal, verifying a synchronization receipt and editing an owner-created site. The engineering log records local and hosted results separately. |
| VAL-003 | The private full archive and redacted shareable archive offered no durable, verified incremental cursor. | `ab74d65` adds complete, incremental and diagnostic analysis ZIPs with privacy-specific cursors. All modes passed independent file readback on API 33. The RC4.17 handset opened all three modes. A handset ZIP readback remains open. |
| VAL-004 | On RC4.17 a warm Home opened Live. Managed Wi-Fi reported fresh framework measurements, while the radar stayed empty. Synchronous state replay attached a Wi-Fi callback before the new activity generation was established. | `763d6b1` establishes the generation first. Two successive visits on API 33 rendered Wi-Fi and produced zero additional durable rows. The fix is installed on the owner-signed RC4.19 handset and awaits the same two-visit check there. |
| VAL-005 | The offline verification script accepted a deliberately corrupted synthetic checksum under optimized Python, which removed its assertions. | `1cb8e30` uses unconditional integrity checks, including per-source totals. The offline test rejects bad checksums and wrong counts under standard and optimized Python. APK behavior was independent. |
| HW-001 | DDM1 delivered two locally originated packets on RC4.16. Its incoming RF graph and receiver-position marker need a controlled physical transmission. | Connect DDM1, approve USB, wait for listening, and send once from another owned radio. Record receiving-link RSSI/SNR, classification and receiver-fix age. |
| HW-002 | Rooted Wi-Fi received in both bands in earlier field work. A field recovery once reached managed driver mode without association or a global IP. | Repeat live ingestion and restoration on the candidate at an authorized site with verified independent management, bounded capture and the documented emergency path. |
| HW-003 | Moving GPS, calibrated signals, antenna comparison and sustained mixed-receiver behavior have build- and setup-specific evidence. | Follow the grouped physical checklist. Permission failures, local SQLite page exhaustion and debug writer faults have separate scopes. |
| VAL-006 | The Home page can reflow when its first recorder receipt arrives. Fixed coordinates or immediate reads can miss a control even though it appears a moment later. | GUI tests wait for the destination or receipt and re-find the Home control only while still on Home. Review the behavior at large text on the handset. |
| VAL-007 | A recomputed, checksummed archive could include an extra JSON scalar in a context table. The verifier skipped it while counting records. | Fixed in `86e988b`. The host regression requires every JSONL line to contain an object and rejects the fixture with both ordinary and optimized Python. |
| VAL-008 | In RC4.18, **Baseline Manager → Create site** saved a site, but its name and reference name were disabled when opened from Overview. The two local creation routes used different stored origin values. | RC4.19 handles both existing origin values. A GUI regression verified renaming, immediate Overview refresh, private note persistence and read-only names on native reference imports. Physical acceptance is open. |

| VAL-009 | RC4.19 exported a full archive or a cursor range. Its first-sighting marker only described the current viewing window. | RC4.20 adds time-window ZIPs and an explicit history-aware first-sighting list. Temporary-only sightings, address rotation and undated originals limit the claims. Verify the physical destination and exact-identity review on the signed OnePlus. |
| VAL-010 | An API 33 upgrade rehearsal crashed during concurrent helper startup on schema 12. One helper had created the schema 13 export index while another attempted the same migration. | `0555021` rechecks the schema inside the SQLite migration transaction. The in-place upgrade preserved both journals, the synthetic asset and one stable export installation ID across two cold starts. |
| VAL-011 | Hosted RC4.20 emulator runs stopped on the Home-to-Analysis navigation and when a compact Overview viewport ended at the site coverage heading. Both prevented the remaining release checks from running. | The GUI tests now verify the destination after a Home tap and scroll the coverage card into view before reading it. The next hosted run supplies independent acceptance. [Analysis navigation](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47718635748) · [Overview coverage](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47718030824) |

The [feature ledger](../FEATURES.yaml) records pending and partially exercised workflows. See the [operator checklist](validation/operator.md) for hardware work.
