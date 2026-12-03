# DD Pocket Internal · daily operations

The home screen answers three questions in order. What happened to managed Wi-Fi after the last operation? What did the collection record? When did a measurement last produce usable observations? The dates identify saved evidence. Opening the dashboard reads local summaries and starts no radio operation.

**Review target** · `0.6.0-rc2` · version code `2` · `com.digitaldropkick.pocket.internal`. The Acer emulator ran the separate debug package on Android 13 / API 33 at 1080 × 2400 and 420 dpi. Every address, label, report and comparison pictured here came from a synthetic fixture. [Candidate source](https://github.com/DigitalDropkick/dd-pocket/commit/a8a5f0a3d155d104a5884500c51029784b8b4754)

<p>
  <img src="dashboard.png" width="265" alt="Dashboard with staged Wi-Fi recovery unverified and last successful measurements">
  <img src="evidence.png" width="265" alt="Expanded synthetic Bluetooth observation with a local bond, signal statistics and identification evidence">
</p>

## Walk through the screens

| From Dashboard | What to look for |
| --- | --- |
| **Wi-Fi sessions** | Review the pass count, receipt time and the five recovery stages. In the pictured failure the driver and Android Wi-Fi recovered. Association and global IP remained unverified. The radio reported 0.00 dBm. Internet reachability was untested. [Wi-Fi screen](wifi.png) |
| **Wi-Fi sessions → Configure session** | Select the 12- or 105-minute preset or edit pass count, interval and maximum window. Review the exact command. On the handset, local Termux asks for each pass. An active session offers **Cancel this session**. A stop request remains pending until the scheduler writes its final outcome. |
| **Bluetooth survey → Start observation** | Choose 30 seconds, two, five or fifteen minutes. The active screen shows elapsed time, sample and address counts, and **Stop observation**. Leaving through Home or Back preserves a partial result. Open **Inspect saved observations** to review a finished session. [Bluetooth screen](bluetooth.png) · [Active progress](ble-progress.png) |
| **Baselines** | Read the site, frozen references, comparison survey, training IDs and comparable frequencies. Expand new observations, signal changes, labeled absences and coverage gaps. The selection form can fill IDs from saved history. Final approval occurs in Termux. [Baselines screen](baselines.png) |
| **Inventory** | Switch between the site's Wi-Fi inventory and the latest local BLE survey. Search by label, address, name or recorded clue. Filter by evidence category, sort by name or samples and tap **Show details**. An operator-supplied Wi-Fi label, an advertised name and a local Bluetooth bond each have their own meaning. [Inventory screen](inventory.png) |
| **Reports** | Browse receipts, site reviews, comparisons and BLE surveys. Import selected local JSON or export a saved report. Opening site history also allows inspection of the saved inventory. Report search uses type or date. Observation search, filters and sort operate on every row included in that report. [Reports screen](reports.png) · [Expanded BLE evidence](evidence.png) |

[RC1 dashboard before the change](rc1.png) · [RC2 dashboard](dashboard.png)

## Connect Termux once

Open **Dashboard → Integration → Link reports folder**. Choose **Termux → DD-Pocket-Reports** in the system picker. If it is absent, run one site review in local Termux to create it. The app retains read access to that directory and consumes the three named recovery, collection and site-review summaries. Opening Reports also works for individually selected files.

For optional direct actions, open **Integration → Check installed backend**. **Request check** needs the operator's Termux command permission and Termux external-app configuration. Manual status copy and paste also works. The helper rechecks its installed file fingerprint before each guarded command. Site reviews and cooperative stop requests return a service result and process exit code. A positive stop response confirms the request was accepted. The final pass or recovery receipt establishes what happened. Native acquisition and reference approval stay in a visible handset Termux session. [Termux command and result contract](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent)

## Evidence limits

- A completed BLE survey with samples or a Wi-Fi import with verified beacons qualifies for the last-measurement panel. Empty and interrupted attempts remain in Reports. Wi-Fi capture timestamps use the backend's local clock. BLE times include a timezone.
- The site review carries up to 50 recent imports, 300 site labels and 300 AP/frequency rows from the latest import. The inventory discloses omitted row counts. A direct JSON import can display the rows provided by that file. Older site reviews can display history before detailed inventory is available.
- Locally assigned equipment labels apply to a site. A partial ID can come from an advertised name or mapped public Bluetooth assignment. Unidentified observations remain available for review. Establishing network membership or system access requires a separately authorized infrastructure or system record.
- The single-file limits are 16 MiB for BLE and 1 MiB for field reports. The existing BLE archive remains app-private. Final linked receipts are archived by content digest. Intermediate Wi-Fi progress is read from the current receipt and can also be saved by opening its details.
- The emulator exercises lifecycle, permissions, navigation, filing and actual Termux integration. RF performance, Bluetooth sampling quality, battery use and Qualcomm recovery still require owner-present OnePlus validation.

## Reproduce the review with synthetic data

Use a disposable API 33 emulator with an isolated ADB server. The build expects JDK 17, Gradle 8.9 and the Android SDK settings listed in the repository. [Android build](../../android/README.md)

```bash
gradle -p android :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
python3 tests/ui_emulator_fixtures.py /tmp/dd-pocket-ui-fixtures
```

The first command generates producer-built site, native survey, PCAP and recovery fixtures under `android/app/build/generated/dashboardTestResources/dashboard/`. The second creates a 75-address BLE survey and a two-pass partial Wi-Fi collection fixture. On the emulator, select `bench-ble.json` from Reports. Filter for **Partial ID**, sort by **Samples**, then search **Last fixture**. Expand the last source row and inspect its local bond, RSSI, sample count and public assignment. To reproduce the three-receipt dashboard, place the generated `recovery-failed.json` under the name `instrument-health.json`, along with `site-review.json` and `collection.json`, in the emulator's dedicated Termux reports folder and link it from Integration.

The acceptance run also paged beyond row 20, round-tripped all 75 JSON rows through **Export JSON**, and retained a filtered result through landscape rotation followed by 130% system text. Stock Termux returned separate success and failure results to the dashboard. A scheduler awaiting its first confirmation accepted a dashboard stop and published a final cancelled receipt with zero passes.

## Release and acceptance

The product commit, build digests, regression results and device acceptance boundary are in the shared status. After independent review, the owner may sign a chosen unsigned artifact with the existing key. On an installed Internal RC1 using that signer, Android should offer **Update**. Preserve the installation and archive if Android refuses. A software rollback that keeps Internal data requires the known-good code, a higher version code and the same owner signer. [Shared status](../../STATUS.md) · [Owner signing](../internal-signing.md)
