# DD Pocket status

**Discovery record, 2026-12-01 UTC.** The Acer review used Git source, GitHub build records and synthetic fixtures. The OnePlus, network infrastructure, operational reports and private signing material were outside this pass. Earlier maintainers recorded separate results from the handset. [Device history](DEVICE.md)

## Where the code lives

| Branch at discovery | Commit | Contents |
| --- | --- | --- |
| `main` (GitHub default) | `a2729c0` | README and ignore rules only. |
| `dev` and `feature/baseline-0.3.3` | `c1438f3` | Current Termux utilities, installer, six test scripts and milestone notes. Backend reviewed for this handoff. |
| Termux milestones | `71c222a` → `ae1bcfc` → `ce41b61` → `daa7ecf` → `021f980` → `9cd0c82` | Reliability, native survey, inventory, coverage-type fix, site workflow, then PCAP analysis. All are ancestors of `dev`. |
| `feature/ble-companion-0.4` → `feature/ble-sweeper-0.4.1` → `feature/dashboard-0.5` | `fe8490d` → `6cb5667` → `5c255b4` | Original BLE collector, expanded BLE metadata, then the dashboard and explicit return from the collector. |

The dashboard and `dev` share the site-survey commit `021f980`. The dashboard branch's installer omits `monobserve`, `monbaseline` and `monpcap`. Its FieldKit lacks the PCAP menu option the UI names. The seven executables named by dashboard buttons are present in the `dev` installer, with PCAP analysis available through FieldKit option 13. This is a source-level compatibility check. [Backend installer](install.sh) · [Android dashboard](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/app/src/main/java/com/digitaldropkick/pocket/DashboardActivity.java)

At discovery the 12 remote branches contained no tracked `AGENTS.md` or root handoff documents. The Acer supplied global rules at `~/.codex/AGENTS.md` and DD Pocket instructions at `~/AGENTS.md`. These four documents carry the relevant project context for a web checkout. The dated implementation snapshot is anchored to the commits above.

## Implemented functionality and proof limits

| Component | Implemented | Where verification ends |
| --- | --- | --- |
| Radio control | `dd-pocket-radio-common` provides a shared advisory lock and checked recovery. `wifiup` restores managed Wi-Fi. `montest` tests beacon reception, `monlab` records scoped beacon PCAPs, `monnet` adds an external HTTPS probe and `monbt` tests capture alongside Bluetooth PAN connectivity. | Mocked lock and recovery paths passed. Earlier dual-band reception and reassociation are documented. Current handset contention, PAN coexistence and session continuity need separate checks. |
| Survey and inventory | `monscan` samples beacons on 12 selected frequencies. `monreport` generates JSON and CSV. `moninventory` explicitly imports, labels and compares site surveys in local SQLite. | Synthetic report, import and failure-path tests passed. Earlier on-device survey and comparison are recorded. Automatic site import after successful recovery still needs a handset check. |
| PCAP analysis | `monpcap` analyzes classic radiotap PCAP files or a scoped stream. `monobserve` streams a bounded capture for the configured lab AP and writes local aggregates and capture diagnostics. | Offline tests below. Validation against the phone driver's capture format and an end-to-end live `monobserve` session are outstanding for this analyzer. |
| Environmental baseline | `monbaseline` freezes selected survey IDs, timestamps and stored digests. It compares a later survey, separates coverage gaps and uses that site's inventory labels. | Host tests passed for freezing and comparison. Approval can still save a reference with no usable coverage. |
| Operator tools | `fieldkit` exposes diagnostics, surveys, comparison, PCAP analysis and recovery. `apkmenu` selects an APK and `apkinstall` uses Android's package manager with root. The Termux installer stages replacements and backs up existing utilities. | Syntax and installer check passed on the host. APK installation, installer rollback and menu behavior on the current handset were outside this pass. |
| Android | The collector runs a bounded 30-second foreground BLE scan and exports observed advertising metadata. The dashboard opens the collector, shows saved JSON summaries and offers fixed Termux commands. The default action copies a command for the operator. | The original 0.4.0 phone export is documented. CI built 0.4.0, 0.4.1 and 0.5. The reviewed Android tree has no UI or instrumentation tests. Preview behavior on the handset is open. [Android milestone notes](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/README.md) |

## Checks run on the Acer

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

The independent PCAP comparison used these invocations for each one-beacon fixture. The inputs were generated test files with a locally administered fixture address, and each output path was new. The four-format fixture is a discovery check awaiting inclusion in the committed suite.

```sh
bash scripts/monpcap "$fixture" --bssid "$fixture_ap" --json-out "$file_report"
bash scripts/monpcap --stdin --bssid "$fixture_ap" --json-out "$stream_report" < "$fixture"
tcpdump -nn -e -c 1 -r "$fixture"
```

## Android build and integration discrepancies

- **Signing.** Two dashboard builds for the same package and version code 3 passed assembly, APK verification and checksum generation. The public signing-certificate SHA-256 fingerprints differed between jobs. This prevents an ordinary in-place update between those builds. The workflow builds debug APKs and retains artifacts for seven days. The three application IDs allow the previews to coexist. [First dashboard build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46754631809) · [Second dashboard build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46760375340) · [Workflow](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/.github/workflows/ble-debug.yml)
- **Reports and permissions.** “Export local JSON” writes to the provider the operator selects. That provider can be cloud-backed even though the app lacks Internet permission. “Review latest survey” invokes `monreport`, which rewrites two report files. The saved JSON viewer reads a selected document. Optional direct run requires broad Termux execution permission, has no completion callback and can reach tools with root approval. [Collector export](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/app/src/main/java/com/digitaldropkick/pocket/MainActivity.java#L331-L360) · [Report generator](scripts/monreport) · [Android document providers](https://developer.android.com/training/data-storage/shared/documents-files)
- **Older wording.** The root README summarizes the initial hardware work. Several milestone notes still say tests or builds are pending. Use the dated results above for these commits and the specific historical records for earlier hardware sessions. A passing CI build establishes compilation and signing for that artifact. [BLE 0.4.0 build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46736468177) · [BLE 0.4.1 build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46742109589) · [Physical evidence](DEVICE.md)
