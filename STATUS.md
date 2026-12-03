# DD Pocket status

## December 3 · Daily-use UI candidate

DD Pocket Internal `0.6.0-rc2` is ready for owner review. Source `a8a5f0a3d155d104a5884500c51029784b8b4754` is stacked on the RC1 field candidate at `85ca782`. The permanent package is `com.digitaldropkick.pocket.internal`, version code `2`. [Private review PR](https://github.com/DigitalDropkick/dd-pocket/pull/3) · [Exact product commit](https://github.com/DigitalDropkick/dd-pocket/commit/a8a5f0a3d155d104a5884500c51029784b8b4754)

| Check | Confirmed result |
| --- | --- |
| Release build | Acer and GitHub Actions independently produced the same unsigned APK SHA-256, `4d76cf6c54e649520de24332414a67d7db014f1066929ba639e1ace92a00f739`. The public verifier checked alignment, package, version, non-debuggable status and unsigned contents. Backend fingerprint `0efaef2410721b784776cb95813f27fa3b7740a2aaf925e283722ae52ce240c2`. [Build and artifact](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47214994964) |
| Acer source tests | Eight synthetic shell suites, the Python dashboard compatibility test, installer preflight and 18 Android JVM tests passed. Debug lint had 0 errors and 21 warnings covering English UI strings, the fixed Termux paths and backup-rule metadata. Both release and debug APKs assembled. |
| Android 13 update | The isolated debug installation went from RC1 code 1 to RC2 code 2 in place. An existing BLE v1 report and the read grant to the exact stock Termux report folder survived. A 75-row synthetic v2 report exposed its final observation through search and expanded its exact evidence. Filter, sample sort and paging worked. Its exported JSON matched the original. The query survived rotation and a change to 130% system text, including consecutive Activity recreations. |
| Termux and cancellation | Stock Termux 0.118.3 returned the matching installed fingerprint. An empty-site review returned success. A missing reference returned failure. A real scheduler waiting at its first handset prompt received the GUI's session-specific stop request and published `cancelled` with zero passes. Independent CLI interruption also passed. |
| BLE lifecycle | The virtual scanner displayed elapsed progress, saved an operator stop, met its 30-second deadline and archived an interrupted session when sent to the background. Sample and coverage measurements from this emulator carry no physical RF significance. |

The initial daily interface landed at `1cd2550`. Emulator review led to the prominent active Stop control and visible expanded evidence at `93d76cb`. The final product commit `a8a5f0a` carries the active filter through consecutive Android configuration changes.

The walkthrough and nine emulator screenshots are pinned at `66e72bb`. [Android 13 walkthrough and screenshots](https://github.com/DigitalDropkick/dd-pocket/blob/66e72bb4f0d4bc1b5498d54e2237c72a16c1e325/docs/ui-review/README.md)

The Acer used an isolated temporary HOME and PREFIX for the backend suites. The checks ran from the candidate root.

```bash
for suite in tests/*.sh; do bash "$suite"; done
python3 tests/dashboard_backend.py
bash install.sh --check
gradle -p android --offline --no-daemon --max-workers=2 :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebug
```

The owner controls signing and installation. The matching Termux helper update is separate. Existing OnePlus collection counts, its failed fifth survey and owner-reported key backup checks retain their original sources and dates in the historical record below. Handset reception, power, real managed recovery and same-owner-signer installation remain physical acceptance items.

## December 2 · Internal release candidate for operator signing

The next reviewable source is `6ce7039e2661856e0931c085d6ad82fc1d5ca247` on `feature/internal-field-candidate`, stacked on the unchanged integration branch. The approved `15fd8e8` source, earlier test record and PR #1 remain available. The four canonical handoff documents are mirrored on `docs/project-handoff`. [New candidate](https://github.com/DigitalDropkick/dd-pocket/pull/2) · [Exact source](https://github.com/DigitalDropkick/dd-pocket/commit/6ce7039e2661856e0931c085d6ad82fc1d5ca247)

| Commit | Change |
| --- | --- |
| `37a8263` | Permanent package ID, separate debug ID and public unsigned/signed APK verifier. |
| `12eea73` | Bounded per-pass scheduling, durable progress, held-out selection and staged recovery. |
| `458880d` | Dashboard configuration, private summary folder, recovery gate, baseline/change views, offline SIG lookup and BLE archive. |
| `bc9e318` | Owner-only signing helper with interactive credential prompts and exclusive output creation. |
| `5fc5d48` | Explicit driver mode, interface type, Android enable request and per-address BLE evidence. |
| `6ce7039` | Open the local Termux provider with a pinned authority and exact report-folder check. |

**Acer validation.** In a network- and device-isolated environment, ran `for suite in tests/*.sh; do bash "$suite"; done`, `python3 tests/dashboard_backend.py` and `bash install.sh --check`. All eight shell suites and the backend/dashboard guard passed. These include four independent PCAP formats, empty/partial baselines, exact training/holdout IDs, real terminal confirmation, a bounded deadline, cancellation, exclusive scheduling, single-attempt restoration and rejection of unverified imports. A mock handset completed listening on all 12 channels, then returned mode 0, managed, Android enabled and 0.00 dBm. Association and IP stayed unverified. The real survey/report/restore code retained all 12 coverage records, skipped import and stopped. A tentative-IP case also failed. A recovered control imported successfully. [Specific regression](https://github.com/DigitalDropkick/dd-pocket/blob/6ce7039e2661856e0931c085d6ad82fc1d5ca247/tests/native-recovery.sh) · [Collection tests](https://github.com/DigitalDropkick/dd-pocket/blob/6ce7039e2661856e0931c085d6ad82fc1d5ca247/tests/collection.py)

**Android and signing.** JDK 17 and Gradle 8.9 ran `:app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebug` offline with compile SDK 35. All 12 JVM tests passed. Lint reported zero errors and 36 warnings concerning UI strings, fixed paths, backup-rule guidance and the app icon. An isolated API 37 x86_64 emulator exercised session setup, the 15-minute selection, return navigation, an actual SAF v1 import, weighted signal evidence, retained archive after process restart and the fifth-pass receipt. With stock Termux v0.118.3 installed on that emulator, the dashboard linked the dedicated subdirectory using the system picker. It read a real producer-generated recovery failure and a comparison showing one new observation for review. The read grant survived process restart. Termux omits the local-only root flag, so the candidate instead checks the provider authority and exact directory identity before retaining the read grant. Android 13 RF behavior, long-session resource use and successful physical recovery require handset measurements. [Termux provider](https://github.com/termux/termux-app/blob/v0.118.3/app/src/main/java/com/termux/filepicker/TermuxDocumentsProvider.java)

**Reviewed build.** Package `com.digitaldropkick.pocket.internal`, version `0.6.0-rc1`, code `1`. Acer unsigned APK SHA-256 `85a2752378c116e848f158e2a526e03dbb64f71f3ad723418737893a5e717484`; embedded backend fingerprint `39bd0e4a37610f8f94c9838dfb7d8deb46327afb154952f0be9eff2a5a9cbc18`. The owner helper passed a local interactive signing rehearsal with a disposable key. The signed test APK had identical entries and the expected certificate. Wrong digest, certificate, version, debug package and different reviewed contents were rejected. No production credentials were used. [Signing procedure](https://github.com/DigitalDropkick/dd-pocket/blob/6ce7039e2661856e0931c085d6ad82fc1d5ca247/docs/internal-signing.md)

**Published artifact.** GitHub Actions completed the exact source revision. The downloaded manifest matched the source commit and backend fingerprint. Its checksum verified, and the hosted APK matched the Acer build and private owner handoff copy byte-for-byte. The Acer kit contains the unsigned APK, the reviewed signing and verification scripts, public manifest and SHA-256 receipt. No private signing material is in the kit. [Passed build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46943573585) · [Unsigned artifact](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46943573585/artifacts/15641365799)

**Update rehearsal.** On the isolated Android emulator, a disposable certificate signed the unmodified candidate and a separate build changing only version code 1 to 2. After importing a synthetic BLE report in the first release package, Android accepted the higher-version same-signer install. The second release package reopened the private archive with its original sample count. The version-code-2 fixture was never published. The owner-signed OnePlus update remains a separate acceptance check.

**Backend rollout preparation on the Acer.** Addam authorized the normal-user Termux backend update. The release kit now also contains `dd-pocket-backend-6ce7039.tar.gz` with the exact reviewed installer and 18 utilities (SHA-256 `2e49446df2c030ace08985fd072190cef7b5b812ec1854b72ed84d76c90b5322`), the self-contained transport script `update-backend-6ce7039.sh` (SHA-256 `3d3c8d887fdc1fafb606cd2e754fc8fa681970c9713cb8d19ea8c9ca9fc2e09b`) and the operator's `ACCEPTANCE.md`. In a disposable, network-isolated Termux layout, the updater refused active radio and collection locks, rolled back a forced file-replacement failure, restored the previous utility bytes and permissions, retained the backup on success and verified all 18 installed files. Repeating the completed install created no additional backup. The synthetic inventory stayed byte-identical. Addam controls production signing and the first physical radio test. [Reviewed installer](https://github.com/DigitalDropkick/dd-pocket/blob/6ce7039e2661856e0931c085d6ad82fc1d5ca247/install.sh)

**Owner key readiness.** Addam reports creating the permanent release key with alias `dd-pocket`, keeping two separately stored AES-256-encrypted backups and successfully testing backup recovery. The Acer reverified the unsigned RC1 APK and both signing helpers against the reviewed kit. The owner-signed APK and its side-by-side install await their own verification.

**Owner acceptance and rollback.** Production signing, first side-by-side installation, a same-signer higher-version update retaining synthetic data, physical Termux dispatch, all BLE-duration power/lifecycle checks and a single supervised recovery trial remain pending. Keep the working preview installed and retain native data, reports, frozen references and partial captures. Reverting to the existing preview is the app rollback. The backend remains an independent, backed-up operator action. Experimental equipment correlation, Classic inquiry and accessory classification are queued after signed acceptance. [Field workflow](https://github.com/DigitalDropkick/dd-pocket/blob/6ce7039e2661856e0931c085d6ad82fc1d5ca247/docs/field-candidate.md) · [Device source and limits](DEVICE.md)

## 2026-12-02 UTC · Earlier integrated candidate

`integration/dashboard-backend` combines the backend and dashboard in one source revision, `15fd8e8`. It descends from `dev` via `ef26b39` and includes the reviewed Android code from `0118bf9`. The installer, shared radio lock and recovery behavior come from the backend tree. Draft PR #1 targets `dev` for review. `docs/project-handoff` is still the canonical engineering record. [Draft pull request and checks](https://github.com/DigitalDropkick/dd-pocket/pull/1) · [Source](https://github.com/DigitalDropkick/dd-pocket/commit/15fd8e866b91aedef23d3cc92b40f1d8e448f178) · [GitHub build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/46902875303)

| Checked boundary | What passed |
| --- | --- |
| Termux on the Acer | All six existing shell suites passed in an isolated network namespace with synthetic data. `bash install.sh --check` checked 16 utilities. `python3 tests/dashboard_backend.py` staged a real installation into a disposable prefix and ran the safe history command. Unknown commands, a stale fingerprint and a modified utility prevented dispatch. Missing, non-executable and symlinked utility files each returned an unavailable status. The real FieldKit option 13 selected the fixture for a recording stub. ShellCheck passed on the changed shell files. |
| Dashboard and actual backend output | `gradle --offline :app:testDebugUnitTest :app:lintDebug :app:assembleRelease` passed. Seven JVM tests passed. The build generates six synthetic PCAP reports, including two with the prior v1 layout, and two native Wi-Fi reports. It also checks all eight fixed commands against the installed helper, the exact 1 MiB preview boundary and an unknown BLE version. Acer lint found zero errors and 32 warnings. [Host tests](https://github.com/DigitalDropkick/dd-pocket/blob/15fd8e866b91aedef23d3cc92b40f1d8e448f178/android/app/src/test/java/com/digitaldropkick/pocket/BackendIntegrationTest.java) |
| Android interactions | On a disposable API 37 x86_64 emulator isolated from the host network and USB devices, a debug build of the candidate hid direct execution for absent or mismatched status and offered confirmation for an exact synthetic match. Denying BLE scan permissions and selecting Return to Dashboard worked. Canceling the system document picker preserved the dashboard, and selecting a generated PCAP report through the Downloads provider displayed the empty-capture result. Live BLE, Termux `RUN_COMMAND` completion and the Android 13 OnePlus UI each need separate physical checks. |
| GitHub artifact | The branch CI job passed. The downloaded unsigned APK matched the Acer release build byte for byte. Both had SHA-256 `692dd1875e090929d273d462bfa26488a6a5ffd8d5c936ad6b89dff4bafffea4`. The artifact manifest matched the source commit and backend fingerprint `eb425383bea5e19e3acdf8d482b1528643a2aad9794f969644fbb10c5f78efe6`. Package `com.digitaldropkick.pocket.dashboard`, version code 3, version `0.5.0-preview`. `zipalign -c 4` passed and `apksigner verify` reported the absence of a signature. [CI workflow](https://github.com/DigitalDropkick/dd-pocket/blob/15fd8e866b91aedef23d3cc92b40f1d8e448f178/.github/workflows/integration.yml) |

**Compatibility.** Manual copy and saved reports work independently of a backend match. Optional direct commands require a matching status pasted locally and a second file check at execution. A compatible receipt does not establish that the command completed or that installed dependencies and radio recovery work on this handset. The candidate distinguishes regenerating a survey's files from opening a saved report.

**Field work and access.** Addam reported inbound access from his own Termius client. The Acer did not connect to the phone or change SSH credentials. The four-round collection guide can be used with the working installation, including a local read-only coverage check for an older backend. Its instructions are a procedure. A completed baseline requires actual import, recovery, coverage, approval and held-out comparison results. [Field procedure](https://github.com/DigitalDropkick/dd-pocket/blob/15fd8e866b91aedef23d3cc92b40f1d8e448f178/docs/home-baseline.md) · [Access and physical evidence](DEVICE.md)

**Field procedure rehearsal.** In a separate network-isolated Acer run, the real survey, reporting, inventory and baseline utilities completed three site imports, interactive reference approval and a separately imported fourth survey. Mocked radio input produced beacons on two of 12 frequencies and one deliberately new AP in round four. The check returned one review item and the frozen reference stayed byte-identical. The optional coverage-only SQL example also selected the proper site and most recent three imports without changing the fixture database. These results describe synthetic inputs.

**Review and rollback.** The candidate is on a dedicated branch. `main` and `dev` retain their prior tips. The integration source change can be reverted at `15fd8e8`. No schema migration or release-key provisioning is part of this candidate. Before any in-place installation, resolve persistent signing and check the installed package identity under Addam's control. [Next engineering and signing work](PLANS.md)

## 2026-12-02 UTC · Observation quality

Two reviewed source commits were published on dedicated branches and are the inputs to the integrated candidate above. The checkout of `docs/project-handoff` carries this record and the older `dev` source snapshot. Open the pinned source links below for the fixes. Addam confirmed ChatGPT independently read all four documents at the prior handoff. [Prior handoff](https://github.com/DigitalDropkick/dd-pocket/commit/f2692c8e3858df3bac673317a62bc3c753a7ee79)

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
