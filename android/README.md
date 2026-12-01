# DD Pocket Android BLE companion (0.4.0-dev)

This is an isolated development prototype, not a validated APK or a change to the installed Termux utilities.

## Build

Use a Linux development host with JDK 17, Gradle 8.9, Android SDK platform 35 and build-tools 34.0.0. The project uses Android Gradle Plugin 8.7.3, compile SDK 35, min SDK 31, target SDK 34 (initial sideload development target, not a Play Store release). Gradle wrapper has not yet been generated; use a trusted installed Gradle 8.9.

From this branch's repository root:

    cd android
    gradle --version
    gradle :app:assembleDebug

Expected output: app/build/outputs/apk/debug/app-debug.apk. Build and Android hardware tests are pending. Do not install if build fails; retain the same signing key for future updates. No release signing or distribution configured.

## On-device validation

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
