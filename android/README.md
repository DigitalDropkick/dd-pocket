# DD Pocket Android dashboard and BLE companion

The integration candidate builds the dashboard against the Termux utilities in this same checkout. The permanent release application ID is `com.digitaldropkick.pocket.internal`. RC2 is version code 2. The daily dashboard opens Wi-Fi, Bluetooth, Baselines, Inventory and Reports. The working preview and the status of owner-controlled signing are documented in the [shared handoff](https://github.com/DigitalDropkick/dd-pocket/blob/docs/project-handoff/STATUS.md).

## Build

Use a Linux development host with JDK 17, Gradle 8.9, Android SDK platform 35 and build-tools 34.0.0. The project uses Android Gradle Plugin 8.7.3, compile SDK 35, min SDK 31, target SDK 34 (initial sideload development target, not a Play Store release). Gradle wrapper has not yet been generated; use a trusted installed Gradle 8.9.

From the repository root, run the following on Linux with Bash, Python 3, GNU coreutils, util-linux and tcpdump available.

    cd android
    gradle --version
    gradle :app:testDebugUnitTest :app:lintDebug :app:assembleRelease

The candidate artifact is `app/build/outputs/apk/release/app-release-unsigned.apk`. CI records its SHA-256, source commit, package version and backend fingerprint. The owner signs the approved unsigned artifact with the release helper in the same checkout. `assembleDebug` is available for disposable development tests.

## Check the installed backend

Open **Dashboard → Integration → Check installed backend**. Choose **Request check** for an operator-authorized read-only compatibility check, or run `dd-pocket-backend status` in local Termux and paste its one-line result. The helper reads the named installed DD Pocket utilities in its own bin directory to compute a SHA-256 fingerprint. It reports a missing or unusable utility. Older installations can continue to use manual copy and saved reports.

A match applies to the exact tool set represented in this APK and lasts for this activity. For optional direct execution, the dashboard sends the approved command and its built-in fingerprint to the helper. Termux rechecks the installed files and accepts only literal commands in its fixed list. The receipt describes compatibility. It contains no device identity and provides no attestation about a rooted host or its operator. Termux permission, confirmation and existing radio locks still apply. Status checks, site reviews and stop requests can return an exit result to the dashboard. Foreground radio commands remain operator-present in Termux. The dashboard reads recorded recovery stages from the linked reports folder.

## Original BLE collector validation procedure

Install the debug APK through normal Android installation or ADB from an authorized development host. Grant Nearby devices and precise location permissions for BLE scanning. The prototype never reads GPS coordinates, does not have INTERNET permission, and does not need root. It does not change Wi-Fi or Bluetooth enable state, pair, connect to GATT devices, or transmit crafted frames. Android's BLE scan implementation may request scan responses.

Open the application at an authorized test location. Start a 30-second scan, keep it in the foreground, and verify the scan stops automatically. Compare aggregate observations with nRF Connect under similar conditions. Export to a user-selected local Downloads document. The JSON contains per-observed-address counts, signal statistics, reported manufacturer IDs, service UUIDs, advertised names, timestamps, and scan outcome. Do not upload actual reports to GitHub.

No automatic address correlation or physical identity inference. Randomized addresses, unavailable advertisements, Android filtering, screen state and radio conditions limit coverage. No background scanning, GPS logging, or SQLite integration yet. A configuration change or process death can discard an unsaved report. Bluetooth PAN coexistence has not been tested for this collector. If Android asks for permissions again, grant them through the normal UI. No SELinux or kernel changes are needed for the Android API.

References:
- https://developer.android.com/reference/android/bluetooth/le/BluetoothLeScanner
- https://developer.android.com/develop/connectivity/bluetooth/bt-permissions
- https://developer.android.com/build/releases/agp-8-7-0-release-notes

## 0.4.1 sweeper preview

The initial 0.4.0 collector was built successfully and a complete JSON export was supplied from the OnePlus 9. This preview uses a separate application ID (com.digitaldropkick.pocket.preview) to preserve that working installation despite ephemeral CI debug signing. It does not provide a stable upgrade-signing scheme.

The preview exports schema dd-pocket-ble-v2, retaining the original fields and adding observed connectable/legacy/incomplete sample counts, PHY values, transmit power when reported, flags, service-data UUID keys, and the local device bond state. Bonding is not connection state and says nothing about another phone. Extended scanning is requested only when supported by the adapter. The limited offline lookup table supplies company and advertised service labels with public source URLs; unknown IDs remain unknown. No proprietary payload bytes, GPS, automatic address correlation, or remote identifier queries are added. The tracker button provides instructions for Android's separate supported unwanted-tracker check; it does not implement its own tracker classifier.

References:
- https://www.bluetooth.com/specifications/assigned-numbers/
- https://python.meshtastic.org/ble_interface.html
- https://developer.android.com/reference/android/bluetooth/le/ScanResult
- https://support.google.com/android/answer/13658562/

Build and hardware tests of 0.4.1 are pending. A complete public registry updater and native database integration remain future work. No Termux changes.

## 0.5.0 dashboard preview

Separate package com.digitaldropkick.pocket.dashboard preserves the two previous collectors. The native dashboard launches the existing BLE collector, provides fixed command actions for the installed Termux dev backend, and renders bounded local JSON summaries through the Android document picker. Copy/paste into a visible Termux session is the default and does not require external app execution permission. No INTERNET permission or automatic background observation.

Optional direct run is explicitly confirmed per action and uses Termux RUN_COMMAND foreground sessions. It requires granting the app the broad com.termux.permission.RUN_COMMAND permission and enabling allow-external-apps in Termux. This is NOT an OS-enforced least-privilege command allowlist; on a rooted device it expands the trust boundary. Leave disabled unless specifically reviewed and required. No direct result callback, automatic success assertion, or silent execution is implemented. See https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent. If Android restricts launching a terminal session, check its notification or use copy mode; do not weaken overlay/security settings just for this preview.

Reports are selected explicitly; choose local files. To view a Termux-private report, deliberately copy the exact selected report to a local shared directory or use an authorized document provider. Shared storage is less private. GUI renders summaries only and does not write back to the SQLite inventory. The dashboard controls require `monobserve`, `monpcap` and `monbaseline` from the separately installed Termux backend. For the tested revision pair and operator-reported handset results, see the [shared handoff](https://github.com/DigitalDropkick/dd-pocket/blob/docs/project-handoff/STATUS.md).

## Saved reports and observation quality

The viewer distinguishes a header-only PCAP from records with zero usable in-scope frames. It reads the additional v1 observation fields and falls back to the AP list and counters in older reports. For multi-capture files it counts insufficient captures even when the preview reaches its display limit. A Wi-Fi survey shows verified frequency coverage. BLE reports identify empty, interrupted or address-limited collection. The collector records permission failures during scan start or stop in the outcome of an initialized scan.

From `android/`, run `gradle :app:testDebugUnitTest :app:assembleRelease :app:lintDebug` to exercise the saved-report formatter, build an unsigned release and check Android lint. JSON and JUnit dependencies declared for these tests are host-test dependencies. Phone UI, permission changes and document-provider behavior require a separate handset check.
