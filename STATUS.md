# DD Pocket status

## 2026-12-02 UTC · Observation quality

Two reviewed source commits are published on dedicated branches. Use this pair for the next integration candidate. The checkout of `docs/project-handoff` carries this record and the older `dev` source snapshot. Open the pinned source links below for the fixes. Addam confirmed ChatGPT independently read all four documents at the prior handoff. [Prior handoff](https://github.com/DigitalDropkick/dd-pocket/commit/f2692c8e3858df3bac673317a62bc3c753a7ee79)

| Component | Reviewed revision | Change available |
| --- | --- | --- |
| Termux | `feature/observation-quality` at [`ef26b39`](https://github.com/DigitalDropkick/dd-pocket/commit/ef26b396b7ea07199d30cb6cce4c5d45f36831dc), based on `dev` at `c1438f3` | Empty Wi-Fi references are refused in preview and both approval paths. Operators see each selected survey's frequency coverage and which frequencies support priority review. Legacy empty references remain readable. Native reports, inventory comparisons and per-capture PCAP output explain insufficient observations. |
| Android | `feature/dashboard-observation-quality` at [`0118bf9`](https://github.com/DigitalDropkick/dd-pocket/commit/0118bf957c8bf70495fc5a95c3c9fddd8617d4e9), based on dashboard `5c255b4` | Saved reports show empty and partial native Wi-Fi, BLE and PCAP results. Earlier PCAP v1 reports use their existing counters and AP list. The BLE collector explicitly handles loss of permission at scan start or stop. The return-to-dashboard change is inherited from `5c255b4`. |

### Acer verification

| Check | Scope and result |
| --- | --- |
| Backend regression and preflight | All six shell suites listed in the discovery record were run individually and passed with read-only source, isolated networking, temporary storage and radio mocks. `bash install.sh --check` passed all 15 utility syntax checks. Its temporary prefix lacked `iw`, `termux-wifi-scaninfo` and a local lab configuration. ShellCheck passed on the changed shell files and Python syntax checks passed for the changed utilities and fixture generators. |
| Baselines and persisted data | Three empty surveys reproduced the prior approval defect. The fix refuses interactive approval before the confirmation prompt and also refuses `--approve`. The regression also covers a legacy empty reference followed by 25 samples, cancellation, partial coverage and later empty or disjoint surveys. The reference and SQLite bytes survived legacy inspection. Separately, a synthetic native survey generated and imported with `c1438f3` was regenerated and reimported with `ef26b39`. JSON, CSV and database bytes matched and the importer recognized the prior import. [Coverage regression](https://github.com/DigitalDropkick/dd-pocket/blob/ef26b396b7ea07199d30cb6cce4c5d45f36831dc/tests/baseline_coverage.py) |
| PCAP | The original five-record fixture passed. All four classic radiotap encodings (little/big endian × micro/nanosecond timestamps) had file/stream parity and matched offline `tcpdump` 4.99.6 on the known beacon, timestamp, 2412 MHz and −47 dBm. Source bytes stayed intact. A valid header with no records reports `empty_capture`. Wholly filtered or undecodable records report `no_usable_frames`. Both yield `insufficient_observations`. Truncated and unsupported files failed parsing. [Four-format regression](https://github.com/DigitalDropkick/dd-pocket/blob/ef26b396b7ea07199d30cb6cce4c5d45f36831dc/tests/pcap_formats.py) |
| Dashboard tests, build and lint | From `android/`, `gradle --offline :app:testDebugUnitTest :app:assembleRelease :app:lintDebug` passed with JDK 17, Gradle 8.9, AGP 8.7.3, SDK 35 and Build Tools 34.0.0. Four JUnit tests passed, covering saved reports through the app's formatter, including empty/partial BLE v1/v2 and mixed files at the preview limit. Lint at `5c255b4` reproduced two `MissingPermission` errors. Lint at `0118bf9` had zero errors and the same 33 warnings. The unsigned release APK reports `com.digitaldropkick.pocket.dashboard`, version code 3, `0.5.0-preview`. `apksigner verify` confirmed it was unsigned. [Android tests](https://github.com/DigitalDropkick/dd-pocket/blob/0118bf957c8bf70495fc5a95c3c9fddd8617d4e9/android/app/src/test/java/com/digitaldropkick/pocket/SavedReportTest.java) |
| Backend → dashboard | A separate Acer JVM check passed eight actual synthetic JSON outputs through `DashboardActivity.summarize`. Four were current PCAP reports (empty, filtered, mixed and observed), two were older v1 PCAP reports (empty and observed), and two were native survey reports (empty and partial). This was a one-off cross-component check. Automating it on one integration tree is the next step. |

**Physical evidence.** Addam relayed that Dashboard v0.5.0 installed, BLE v2 recorded 20 observed addresses across 1,063 samples, with zero incomplete samples and one locally bonded observation. AirGuard returned no findings on its initial check. Outbound SSH from the phone to the Acer worked. The installed dashboard revision and signer are unknown. The committed return-to-dashboard fix still needs physical testing. Inbound SSH to the phone requires separate authorization and configuration. [Source and limits](DEVICE.md)

**Open work.** The new feature commits have Acer validation only. Integrate the tested pair on one tree, exercise the runtime capability check and copy flow, then seek separate approval for a synthetic handset test. Driver-format validation, live scoped capture/recovery, document-provider behavior, denied permissions on real Android and a same-signer upgrade remain open. Addam's persistent signing identity is a plan. A working installation, signing credentials and operational evidence were outside this work. [Integration and signing plans](PLANS.md)

**Rollback.** `main`, `dev` and the dashboard milestone branch still point to their prior revisions. Each code change is one commit and can be reverted independently on a future integration branch if needed. The backend introduces no database or frozen-reference migration. Use the pinned prior handoff to review the documentation history.

## 2026-12-01 UTC · Discovery archive

The Acer discovery used Git source, GitHub build records and synthetic fixtures. The findings below describe the original branch tips. Later fixes, tests and physical results appear above. [Device history](DEVICE.md)

### Where the code lived at discovery

| Branch at discovery | Commit | Contents |
| --- | --- | --- |
| `main` (GitHub default) | `a2729c0` | README and ignore rules only. |
| `dev` and `feature/baseline-0.3.3` | `c1438f3` | Current Termux utilities, installer, six test scripts and milestone notes. Backend reviewed for this handoff. |
| Termux milestones | `71c222a` → `ae1bcfc` → `ce41b61` → `daa7ecf` → `021f980` → `9cd0c82` | Reliability, native survey, inventory, coverage-type fix, site workflow, then PCAP analysis. All are ancestors of `dev`. |
| `feature/ble-companion-0.4` → `feature/ble-sweeper-0.4.1` → `feature/dashboard-0.5` | `fe8490d` → `6cb5667` → `5c255b4` | Original BLE collector, expanded BLE metadata, then the dashboard and explicit return from the collector. |

The dashboard and `dev` share the site-survey commit `021f980`. The dashboard branch's installer omits `monobserve`, `monbaseline` and `monpcap`. Its FieldKit lacks the PCAP menu option the UI names. The seven executables named by dashboard buttons are present in the `dev` installer, with PCAP analysis available through FieldKit option 13. This is a source-level compatibility check. [Backend installer](install.sh) · [Android dashboard](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/app/src/main/java/com/digitaldropkick/pocket/DashboardActivity.java)

At discovery the 12 remote branches contained no tracked `AGENTS.md` or root handoff documents. The Acer supplied global rules at `~/.codex/AGENTS.md` and DD Pocket instructions at `~/AGENTS.md`. These four documents carry the relevant project context for a web checkout. The dated implementation snapshot is anchored to the commits above.

### Implementation and proof limits at discovery

| Component | Implemented | Where verification ends |
| --- | --- | --- |
| Radio control | `dd-pocket-radio-common` provides a shared advisory lock and checked recovery. `wifiup` restores managed Wi-Fi. `montest` tests beacon reception, `monlab` records scoped beacon PCAPs, `monnet` adds an external HTTPS probe and `monbt` tests capture alongside Bluetooth PAN connectivity. | Mocked lock and recovery paths passed. Earlier dual-band reception and reassociation are documented. Current handset contention, PAN coexistence and session continuity need separate checks. |
| Survey and inventory | `monscan` samples beacons on 12 selected frequencies. `monreport` generates JSON and CSV. `moninventory` explicitly imports, labels and compares site surveys in local SQLite. | Synthetic report, import and failure-path tests passed. Earlier on-device survey and comparison are recorded. Automatic site import after successful recovery still needs a handset check. |
| PCAP analysis | `monpcap` analyzes classic radiotap PCAP files or a scoped stream. `monobserve` streams a bounded capture for the configured lab AP and writes local aggregates and capture diagnostics. | Offline tests below. Validation against the phone driver's capture format and an end-to-end live `monobserve` session are outstanding for this analyzer. |
| Environmental baseline | `monbaseline` freezes selected survey IDs, timestamps and stored digests. It compares a later survey, separates coverage gaps and uses that site's inventory labels. | Host tests passed for freezing and comparison. Approval at `c1438f3` could save a reference with no usable coverage. |
| Operator tools | `fieldkit` exposes diagnostics, surveys, comparison, PCAP analysis and recovery. `apkmenu` selects an APK and `apkinstall` uses Android's package manager with root. The Termux installer stages replacements and backs up existing utilities. | Syntax and installer check passed on the host. APK installation, installer rollback and menu behavior on the current handset were outside this pass. |
| Android | The collector runs a bounded 30-second foreground BLE scan and exports observed advertising metadata. The dashboard opens the collector, shows saved JSON summaries and offers fixed Termux commands. The default action copies a command for the operator. | The original 0.4.0 phone export is documented. CI built 0.4.0, 0.4.1 and 0.5. The reviewed Android tree has no UI or instrumentation tests. Preview behavior on the handset is open. [Android milestone notes](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/README.md) |

### Discovery checks run on the Acer

The following six commands each exited 0 at `c1438f3` with a read-only source mount, temporary storage and networking isolated. Radio and site workflow tests used mocks. Shell/Python tools ran on Linux.

```sh
bash tests/monpcap.sh
bash tests/monbaseline.sh
bash tests/moninventory.sh
bash tests/monreport.sh
bash tests/radio-common.sh
bash tests/site-survey.sh
```

- **PCAP.** The repository fixture checked five synthetic records, three in-scope analyzed frames, one reported bad FCS and one out-of-scope frame. File and stream AP aggregates matched. The fixture also checked retry flags, payload and station-address exclusion, and malformed input rejection. A separate one-beacon fixture exercised little/big endian × micro/nanosecond timestamps. All four yielded the expected quarter-second timestamp and identical file/stream aggregates. Offline `tcpdump` 4.99.6 agreed on the beacon, 2412 MHz and −47 dBm. Input bytes were intact after analysis. [Fixture](tests/monpcap.sh) · [Format support](scripts/monpcap)
- **Baseline gap reproduced.** Three synthetic imports each recorded `no_verified_beacons` on 2412 MHz. In a host pseudo-terminal, `bash scripts/monbaseline create fixture empty --confirm` canceled on `NO` and saved all three on `YES`. A fourth survey saw one AP 25 times. `bash scripts/monbaseline check fixture empty` returned zero entries in the main review list and one under limited evidence. The frozen file stayed intact. The fixture demonstrates an unusable reference can pass approval. [Approval and comparison](scripts/monbaseline)
- **Installer.** `bash install.sh --check` exited 0 with a temporary Termux-style prefix and home. It checked all 15 utility scripts and warned about absent local lab configuration, `iw` and `termux-wifi-scaninfo` in that test environment. This was a source preflight.

The independent PCAP comparison used these invocations for each one-beacon fixture. The inputs were generated test files with a locally administered fixture address, and each output path was new. This discovery check became the four-format regression in `ef26b39`.

```sh
bash scripts/monpcap "$fixture" --bssid "$fixture_ap" --json-out "$file_report"
bash scripts/monpcap --stdin --bssid "$fixture_ap" --json-out "$stream_report" < "$fixture"
tcpdump -nn -e -c 1 -r "$fixture"
```

### Android build and integration discrepancies at discovery

- **Signing.** Two dashboard builds for the same package and version code 3 passed assembly, APK verification and checksum generation. The public signing-certificate SHA-256 fingerprints differed between jobs. This prevents an ordinary in-place update between those builds. The workflow builds debug APKs and retains artifacts for seven days. The three application IDs allow the previews to coexist. [First dashboard build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46754631809) · [Second dashboard build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46760375340) · [Workflow](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/.github/workflows/ble-debug.yml)
- **Reports and permissions.** “Export local JSON” writes to the provider the operator selects. That provider can be cloud-backed even though the app lacks Internet permission. “Review latest survey” invokes `monreport`, which rewrites two report files. The saved JSON viewer reads a selected document. Optional direct run requires broad Termux execution permission, has no completion callback and can reach tools with root approval. [Collector export](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/app/src/main/java/com/digitaldropkick/pocket/MainActivity.java#L331-L360) · [Report generator](scripts/monreport) · [Android document providers](https://developer.android.com/training/data-storage/shared/documents-files)
- **Older wording.** The root README summarizes the initial hardware work. Several milestone notes still say tests or builds are pending. Use the dated results above for these commits and the specific historical records for earlier hardware sessions. A passing CI build establishes compilation and signing for that artifact. [BLE 0.4.0 build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46736468177) · [BLE 0.4.1 build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46742109589) · [Physical evidence](DEVICE.md)
