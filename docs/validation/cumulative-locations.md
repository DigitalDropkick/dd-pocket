# Locations and cumulative environmental baselines

The signed code 30 handset now shows Home and Car. Independent readback and pending field checks are recorded in [the device ledger](../../DEVICE.md).

## One Home and one Car

Code 30 groups reviewed location labels while preserving the original surveys, immutable revisions, and reference membership. From **Home → Locations / Baselines**, select Home and tap **Consolidate locations into Home**. Check each former site that the operator confirms was Home. Tap **Review**, check the number of additional catalog items, then **Group into Home**. Car and unassigned observations retain their original scope. The source labels and original reference IDs stay in the private journal. Creating a new client location later is an independent action.

**Select location** shows Home and Car after the remaining source locations are grouped. **Trusted references → Select site** shows the same two locations when the saved references cover those locations. Tap Home to inspect its separate references. A reference still owns its exact expectation list. The Home dashboard counts contributing environmental surveys once, even when legacy links name two sites that now resolve to Home. A Car conflict is held for review. GPS-only and LoRa records stay in their own journals. To reverse grouping, open **Notes and revisions → Undo last edit** immediately after the group operation. For later edits, inspect the revision sequence before undoing. The Home dashboard also shows the original groups under **Consolidate locations into Home**.

RC4.22, Android version code 27, adds a local workspace for turning retained surveys into a location history. Select a location to see its evidence, eligible coverage and changes. Existing trusted references remain individually accessible under **Trusted references**. Current-journal aggregation happens in a background worker and shows its progress.

## Consolidate Home on the OnePlus

1. Open **Home → Locations / Baselines → Select location** and choose **home**. Both historical references under that site contribute their existing links and expectations. A Home reference with no linked survey contributes no measurement rows.
2. Tap **Add existing surveys to baseline**. The initial list shows unassigned surveys. Use **Filters** to choose method, location, local date or time window, or search for a known capture. **Survey evidence** shows the original local session or capture key, time, method, count, signal, completion status and location clues.
3. Select sessions you recognize as collected at Home. For a confirmed time window, use **Select all filtered**. **Review assignment** shows each item's old and proposed location. Tap **Confirm changes** after checking the list. Leave vehicle, travel and client sessions in their own locations. **Find surveys likely taken here** can narrow a large list.
4. Return to the location dashboard and open **Baseline integrity**. Compare assigned items with contributing surveys, measured journal rows and retained report aggregates. Tap an identity, then **Every contributing survey**, to inspect its evidence. **Compare → Selected survey versus location** holds out the survey and its overlapping collection windows.
5. For future recordings, set **Location → home** in the capture setup. Enable **Automatically contribute completed surveys to this baseline** to attach successful nonempty surveys to the evolving history. Use **Unassigned** or **Suggest automatically** when moving. The latter leaves the assignment for review. To see individual historical readings that have usable coordinates, open **Live → My places → View readings collected here → All retained dates** after selecting the Home receiver footprint. **Notes and revisions** lets you configure the minimum suggestion confidence and receiver GPS footprint.
6. For a correction, review removal or reassignment in the historical list, or use **Notes and revisions → Undo last edit**. Undo appends an inverse revision for the latest edit across locations. **Export location history** writes a private local JSON file and verifies the bytes by reading them back. **Restore location history** previews missing revisions and checks the shared history on the same database installation.

## Automatic GPS contribution on RC4.22.2

Code 27 supports manual and preset-location contributions. The code 29 update adds a GPS-only assignment choice for future completed recordings.

1. Open **Home → Locations / Baselines**, select **home**, and tap **Automatic GPS matching**. Choose **Define this GPS footprint** if one has not been saved. Tap **Use my current receiver GPS** while at Home, or enter known coordinates and their uncertainty. Select a radius that fits the area you want to call Home and tap **Save place**. An existing footprint has a **Change footprint radius** action that keeps its original centre. Pocket blocks edits to the footprint authorizing a running root cycle.
2. Tap **Enable for future recordings**. The default recording location becomes **Match saved GPS places**. Other locations opt in separately. Choosing **Unassigned** or an explicit site in a recording still takes precedence.
3. For BLE and Wi-Fi together with receiver fixes, open **Live → Coverage cycle**, check **Record receiver GPS** and start the cycle. **Choose receiver place** lists existing baseline locations in the same dialog. A site marked **Set GPS footprint** needs a centre and radius once. After saving it, the configured cycle reappears. A site with an existing radius can be used immediately. Other recorders can use a concurrently running Pocket GPS recording. A footprint centre by itself supplies no ongoing fixes.
4. On completion, open **Locations / Baselines → Add existing surveys to baseline → Filters** and choose this location to review assigned surveys. Open **Survey evidence** for the GPS decision, counted rows and supporting fix count. Unassigned sessions remain in the initial list with the reason. **Notes and revisions → Undo last edit** reverses the latest change.

Every measured part of the window requires a recent preceding receiver GPS fix. Pocket accounts for uncertainty in both the saved centre and each fix. Intervals longer than 15 seconds, boundary crossings, ambiguous footprints and unverified fixes require review. Location rules run when new recordings finish. Existing surveys and travel history remain available for manual review. From **Automatic GPS matching → View GPS-matched readings**, inspect individual readings inside the footprint, including the Home portion of a mixed trip. Ownership, frozen expectations and radio identity permissions stay independent. On the debug emulator GPS rules use labeled fixtures. The handset needs a controlled test with actual receiver fixes.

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

Product `f79e2bdb53f9547ca6b8423ee94615f7309a7d36` is installed as `com.digitaldropkick.pocket.internal`, version `0.6.0-rc4.22`, code 27. The build from the working checkout and an independent build from the Git tree produced unsigned SHA-256 `25d227635c3281f1d2e7660076d8bd2d340c6e75d6c9d06f2d1b8a532e57d971`. The signed APK and installed base APK both produced `baf5d21cc9542f04612201fb80a915b786a04024eabbed0f3d164a6b5a3cd5af`. The schema remains 13 and the Termux backend fingerprint is unchanged from the previous release.

The owner export contained 187,722 observation rows. Independent reconciliation across the whole export, before any new site assignments, produced these totals.

| Source | Retained rows | Eligible measured rows or supported aggregates | Exact identities within source |
| --- | ---: | ---: | ---: |
| Bluetooth LE | 168,426 | 168,426 | 1,606 |
| Android managed Wi-Fi | 12,577 | 12,155 | 335 |
| Native Wi-Fi | 6,353 | 6,353 | 137 |
| Bluetooth Classic | 31 | 31 | 19 |

The four environmental sources account for 187,387 rows. Of these, 422 managed Wi-Fi cache rows were excluded. The 335 other journal observations belong to other sources. The export also contained 44 field runs, 25 snapshots and 448 snapshot memberships. One original site-survey link was present. These counts cover all locations.

The Acer verified the original private ZIP manifest and compared independent SQLite and Python calculations. The Android 13 emulator received a regenerated copy retaining source, time, identity and session relationships, with substituted addresses, shifted dates and generated session IDs. It received no original labels, GPS coordinates or payloads. The independent projection agreed with the Android integrity dialog and counters.

| Validation boundary | Result |
| --- | --- |
| Actual OnePlus, Home | Home opened through the main screen. Baseline integrity showed zero assigned surveys, matching an independent query. The historical catalog offered 99 items. A later read found all 99 explicitly assigned to Home across four reviewed revisions. This count includes snapshots and reports. The single existing Car link points to 39 LoRa records, which remain outside the environmental measurement totals. |
| Actual OnePlus, retention | The online backup passed SQLite integrity checking. After opening the workspace, independent readback compared all 187,722 original observations, every original receipt, the registry and site tables. All matched. The first catalog read added 11 legacy report index entries. The handset then held 26 snapshots and 503 memberships. |
| Android 13 emulator, owner data shape | 186,965 eligible environmental rows yielded 2,043 exact protocol identities across 61 contributing sessions and 42 overlapping windows. This calculation included all eligible sessions in a disposable site. The final run took 22.29 seconds. Independent SQL agreed on the 42 windows and four local calendar days after excluding cache-only timestamps from visit boundaries. |
| Android 13 emulator, synthetic volume | 200,013 original rows reconciled to 197,263 contributions, 1,644 excluded, 277 duplicates suppressed and 829 with unresolved links. The 13 contributing sessions overlapped into one visit. The initial calculation took about 36 seconds. |
| Android 13 emulator, persistence | Reviewed assignment, undo, force-stop, local file export/restore, rejection of divergent history and actual emulator reboot were exercised. A signed-debug in-place upgrade across schema 13 preserved the seeded journals and registry. |
| Physical acceptance still open | Read the updated Home contribution totals, export the revisions and repeat the readback after a convenient handset reboot. Physical Home/Car grouping and enabling GPS matching passed. Verify an independently GPS-matched survey, a crossing, cold-restart readback and held-out readings. The supervised recurring root cycle and camera remain separate checks. |

The measurements above do not establish how many physical devices were present. An environmental identity may rotate, and the home data starts growing when its first reviewed survey is associated.

```sh
python3 tests/e2e/location_scale.py
python3 tests/e2e/nearby_locations.py android/app/build/outputs/apk/debug/app-debug.apk
python3 tests/e2e/location_restart.py
python3 tests/e2e/location_volume_emulator.py android/app/build/outputs/apk/debug/app-debug.apk
```

The latter commands require a disposable API 33 emulator selected with `ANDROID_SERIAL`. They clear only its debug package. The physical code 26 registry export and cold readback are recorded in [DEVICE.md](../../DEVICE.md). The [rollback procedure](../ROLLBACK.md) covers database backups, evidence exports and higher-version recovery.
