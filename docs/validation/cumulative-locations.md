# Locations and cumulative environmental baselines

RC4.22, Android version code 27, adds a local workspace for turning retained surveys into a location history. Select a location to see its evidence, eligible coverage and changes. Existing trusted references remain individually accessible under **Trusted references**. Current-journal aggregation happens in a background worker and shows its progress.

## Consolidate Home on the OnePlus

1. Open **Home → Locations / Baselines → Select location** and choose **home**. Both historical references under that site contribute their existing links and expectations. A Home reference with no linked survey contributes no measurement rows.
2. Tap **Add existing surveys to baseline**. The initial list shows unassigned surveys. Use **Filters** to choose method, location, local date or time window, or search for a known capture. **Survey evidence** shows the original local session or capture key, time, method, count, signal, completion status and location clues.
3. Select sessions you recognize as collected at Home. For a confirmed time window, use **Select all filtered**. **Review assignment** shows each item's old and proposed location. Tap **Confirm changes** after checking the list. Leave vehicle, travel and client sessions in their own locations. **Find surveys likely taken here** can narrow a large list.
4. Return to the location dashboard and open **Baseline integrity**. Compare assigned items with contributing surveys, measured journal rows and retained report aggregates. Tap an identity, then **Every contributing survey**, to inspect its evidence. **Compare → Selected survey versus location** holds out the survey and its overlapping collection windows.
5. For future recordings, set **Location → home** in the capture setup. Enable **Automatically contribute completed surveys to this baseline** to attach successful nonempty surveys to the evolving history. Use **Unassigned** or **Suggest automatically** when moving. The latter leaves the assignment for review. **Notes and revisions** lets you configure the minimum suggestion confidence and receiver GPS footprint.
6. For a correction, review removal or reassignment in the historical list, or use **Notes and revisions → Undo last edit**. Undo appends an inverse revision for the latest edit across locations. **Export location history** writes a private local JSON file and verifies the bytes by reading them back. **Restore location history** previews missing revisions and checks the shared history on the same database installation.

## What the counts mean

| Dashboard item | Definition |
| --- | --- |
| Contributing surveys | Distinct assigned survey keys containing at least one eligible measurement after exclusions. Snapshots and partial, failed or empty windows remain inspectable. |
| Covered days and visits | Days use receiver-local measurement time. Overlapping contributing windows form one visit even when their receivers or session keys differ. Disjoint sessions remain separate windows. |
| Observations and identities | Original journal records and additional retained-report aggregates have separate counts. One aggregate with many samples contributes one row. Exact protocol and address identify a radio observation. Both Wi-Fi sources observe BSSIDs. BLE and Classic retain separate identities. |
| Presence | A confirmed complete window with positive source evidence and sufficient duration may enter that receiver's denominator. Native windows must cover a matching measured frequency. Partial windows can establish presence. Unavailable receivers cannot support an absence finding. |
| Signal | The range uses measured extrema when available. The centre is a median of survey medians, with one vote per survey. Method-specific medians can be inspected independently. Some older records supply a reported mean rather than individual RSSI samples. |
| Verified, familiar, expected | A physical asset requires a verified registry association. An owned-asset count also requires an explicit ownership declaration. Site expectations, familiarity and recurring observations remain independent. Rotating addresses keep separate entries. |
| Baseline completeness | The ratio shows how many assigned items contribute observations. The percentage of physical transmitters covered in an area is unknown. |

## Historical relationships and evidence

The projection reads the original local observation session ID, field runs, native beacon receipts and the survey name on older dwell summaries. An observed session can lack a field run. Some native dwell records lack a session ID but identify a named capture. An Analysis Export's hashed session reference is an external reference. The private-data check independently recomputed it from each original session ID and the installation ID.

Native duplicate detection checks original capture, BSSID and frequency. New local BLE reports retain an explicit relationship to their original recording. An aggregate for an address present in that linked recording serves as supporting evidence. Older reports lacking that provenance keep their original identity. Snapshot membership lists are available under survey details. A snapshot adds zero RF measurement rows.

Opening an old root result under **Saved results → Root Wi-Fi surveys** exposes its reviewed backend detail to the historical catalog. Existing saved report-library entries and previously opened cached results are discovered locally. A native summary can contribute supported BSSID/frequency aggregates with the survey capture time and an explicit timing limitation. FieldKit results with unverified scan age remain visible for review and are excluded from measured presence. An unopened Termux-only report requires the existing saved-results bridge. The Locations screen performs local database and file operations.

Site suggestions combine confirmed stationary BSSIDs, multiple shared Wi-Fi addresses, stationary BLE evidence, overlapping reviewed windows, original site labels and receiver GPS. A single portable device or SSID cannot establish a site. Receiver coordinates describe the phone at measurement time.

The existing site-survey table supplies links to separately retained references. Bulk edits write append-only transactions under the existing protected receipt table. Each new revision records previous values, legacy reference context and an observation high-water mark. Revision comparison uses original retained rows up to that mark. Current registry labels can change independently. Historical processing preserves original times. Live site visits still require state generated within 15 seconds.

## Evidence and acceptance

The owner export contained 187,722 observation rows. Independent reconciliation across the whole export, before any new site assignments, produced these totals.

| Source | Retained rows | Eligible measured rows or supported aggregates | Exact identities within source |
| --- | ---: | ---: | ---: |
| Bluetooth LE | 168,426 | 168,426 | 1,606 |
| Android managed Wi-Fi | 12,577 | 12,155 | 335 |
| Native Wi-Fi | 6,353 | 6,353 | 137 |
| Bluetooth Classic | 31 | 31 | 19 |

The four environmental sources account for 187,387 rows. Of these, 422 managed Wi-Fi cache rows were excluded. The 335 other journal observations belong to other sources. The export also contained 44 field runs, 25 snapshots and 448 snapshot memberships. One original site-survey link was present. These counts cover all locations.

The Acer verified the original private ZIP manifest and compared independent SQLite and Python calculations. The Android 13 emulator received a regenerated copy retaining source, time, identity and session relationships, with substituted addresses, shifted dates and generated session IDs. It received no original labels, GPS coordinates or payloads. The independent projection agreed with the Android integrity dialog and counters.

```sh
python3 tests/e2e/location_scale.py
python3 tests/e2e/nearby_locations.py android/app/build/outputs/apk/debug/app-debug.apk
python3 tests/e2e/location_volume_emulator.py android/app/build/outputs/apk/debug/app-debug.apk
```

The latter commands require a disposable API 33 emulator selected with `ANDROID_SERIAL`. They clear only its debug package. The physical code 26 registry export and cold readback are recorded in [DEVICE.md](../../DEVICE.md). The [rollback procedure](../ROLLBACK.md) covers database backups, evidence exports and higher-version recovery.
