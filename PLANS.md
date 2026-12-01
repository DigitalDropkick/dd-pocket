# DD Pocket engineering plan

The next code work can begin on the Acer with synthetic inputs. The backend and dashboard have separate source branches. Check both tips against the reviewed commits before editing. [Current status](STATUS.md)

## 1. Validate PCAP analysis

- **Next on the Acer.** Keep the existing five-record fixture as the regression for scope, excluded payloads, counts and retry flags. Turn the independent four-format check in the status record into a repeatable test. Include empty captures, truncated records, unsupported link types and PCAPNG. A header with zero frames should give the operator an explicit insufficient-observations result.
- **Acceptance.** File and scoped-stream reads agree on aggregates for the same bytes. An independent offline decoder agrees on the known frame count, frequency and signal. Rejected inputs produce an actionable error. Input bytes remain intact and reports contain only the intended metadata. [Existing test](tests/monpcap.sh) · [Analyzer](scripts/monpcap)
- **Later on the OnePlus.** First run a synthetic fixture in normal Termux. For driver-format validation, Addam can separately authorize an on-device comparison against one identified, owned lab capture. Keep the capture on the phone and record only agreement or discrepancies. Beacon-only files can validate beacon parsing. A live scoped stream and recovery are a separate operator-present exercise. [Device acceptance](DEVICE.md)

## 2. Make environmental baselines dependable

- **Next on the Acer.** Show usable coverage per selected survey before approval. Reject a new reference with zero verified beacons in both approval paths. Surface an existing unusable reference when it is checked and retain its file. Keep partial coverage visible by frequency.
- **Acceptance.** Exercise the three-empty-survey case from discovery, partial and repeated coverage, a different site, cancellation and both approval paths. A well-covered reference stays frozen after later imports. A previously unseen AP on a repeatedly observed frequency can enter review. An uncovered frequency remains explicitly incomparable. Show the reason alongside the result. [Baseline implementation](scripts/monbaseline) · [Existing fixtures](tests/monbaseline.sh)
- **Decision for Addam.** The current comparison uses at least five samples and a frequency observed in at least two reference surveys. Decide what repeated change merits pausing sensitive work, and what calls for a repeat survey. Calibrate that decision with reviewed normal conditions at the site.

## 3. Verify the dashboard against the right backend

- **Next on the Acer.** Pin the Android commit and the compatible Termux commit together in the build handoff. Exercise the saved-report viewer with synthetic native survey, BLE v1/v2 and PCAP metadata JSON. Cover failed and truncated collection, denied permissions, canceled file selection, an unavailable backend and the 1 MiB preview limit. Distinguish asking Termux to run a command from recording its outcome.
- **Privacy and side effects.** Keep manual copy-and-open as the first integration path. Give private BLE reports an explicit on-device destination. Android's document picker can offer cloud-backed destinations. Opening a saved report and regenerating a survey report should be distinct actions. [Android storage](https://developer.android.com/training/data-storage/shared/documents-files) · [Dashboard source](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/app/src/main/java/com/digitaldropkick/pocket/DashboardActivity.java)
- **Acceptance on the phone.** With an approved build and synthetic data, open a local report, cancel a picker, return from the BLE collector and confirm the displayed result belongs to the selected file. Choose “Home survey history” and verify that the copied text is `moninventory history home` before executing anything. Test actual execution only against disposable fixture data. Exercise the copy flow with direct execution ungranted. [Termux command permission](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent)

## 4. Establish a persistent APK signing identity

- **Owner decision.** Choose a durable application ID and signer custodian. The proposed starting point is owner-controlled local signing with a recoverable encrypted backup under Addam's control. Establish custody before any key provisioning. Keep private signing material and passwords outside Git, CI logs and chat.
- **Build acceptance.** Build two successive internal versions from separate clean builds using the chosen identity. Verify both with `apksigner verify --verbose --print-certs`. Compare the public signing-certificate SHA-256 fingerprints, application IDs and increasing version codes. Record the APK file checksums separately for artifact integrity. [Android signing](https://developer.android.com/studio/publish/app-signing) · [apksigner verification](https://developer.android.com/tools/apksigner)
- **Update and rollback.** Rehearse an in-place update with disposable app data and verify the saved state survives. Preserve the working preview while compatibility with its installed signer is unknown. If the signer differs, use a separately identified test package for the rehearsal. For a later rollback of the durable package, sign the previous working code as a new higher-version build.

## Handoff after each milestone

Record the branch, commit, exact check, result and remaining uncertainty in [STATUS.md](STATUS.md). Add physical results to [DEVICE.md](DEVICE.md) only after the operator verifies them. The remaining owner decisions are the pause threshold, the first authorized on-device check and the durable package/signing arrangement.
