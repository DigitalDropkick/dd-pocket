# RC4 owner signing and handset acceptance

DD Pocket Internal `0.6.0-rc4` updates the existing `com.digitaldropkick.pocket.internal` package to version code 4. The product source is `948154a5e42417c84c134b38f21ff8d1712d7ee3`. The unsigned APK in the Acer owner kit, a separate clean build and the downloaded CI artifact have SHA-256 `b10849995b03cb5a80a305d6892f8e96b7cc2912008f3c717ec13fc6fc9786a0`. [Verified build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47536324074)

## Update in place

1. In your private Acer terminal, run the owner kit below. Enter the public certificate fingerprint from your independent record, then the existing keystore path and alias `dd-pocket`. Enter passwords only at the signing tool's private prompts.

   ```bash
   ~/Desktop/DD-Pocket-RC4-Owner-Kit/sign-rc4.sh
   ```

2. Transfer `DD-Pocket-0.6.0-rc4-signed.apk` to the OnePlus, open it in Files and choose **Update**. Alternatively, with your authorized wireless ADB transport, replace `ONEPLUS_TARGET` below with that OnePlus entry from `adb devices -l`. An emulator can appear alongside it.

   ```bash
   adb -s ONEPLUS_TARGET install -r ~/Desktop/DD-Pocket-RC4-Owner-Kit/DD-Pocket-0.6.0-rc4-signed.apk
   adb -s ONEPLUS_TARGET shell dumpsys package com.digitaldropkick.pocket.internal | grep -E 'versionCode=|versionName='
   ```

3. Expect `4` and `0.6.0-rc4`. Open DD Pocket Internal. Existing previews and Termux use separate installation and data paths. A signer mismatch from Android calls for checking the signed artifact and signer before proceeding. An uninstall would erase the Internal archive.

## Brief receiver, BLE and export check

| Operator action | Evidence to record |
| --- | --- |
| Connect DDM1 with its antenna. Use **Surveys → LoRa / Meshtastic → New survey**. Select the attached radio, two minutes and an antenna label such as `Muzi-Works`. Check **Record this receiver’s GPS** only for a GPS-enabled test. Start the survey and approve Android's USB prompt. If Android first requests location, return to the survey form after granting it. | The chooser detects the device, then a verified USB segment, received bytes and decoded frames appear. The receiver must reach **listening**. A node database or configuration response alone does not establish incoming RF. |
| Once listening, have an owned second radio transmit one short test on the existing channel. Look at **Fresh RF packets**, **Reception history** and **Live → All sources → LoRa**. | Check the change in fresh RF count against the send time. Record RSSI in dBm and SNR in dB when present. Keep unknown fields empty. The display angles are for layout. A fresh packet without a matching source or send time proves reception with unresolved attribution. |
| Open **Receiver map** during the opted-in survey. Return to the receiver, select **Stop survey → Confirm** while it is still active. | Report the number of receiver GPS fixes and RF-correlated fixes separately. Check the saved session outcome and USB release. A location request without a valid fix counts as pending. |
| Open **Surveys → Bluetooth LE**, select 30 seconds or two minutes and start. Review **Inventory** and **Live** while scanning. | Record the number of observed advertising identities, callback rows, and whether the display updated during the session. Verify the bounded stop or **Stop and save**. Leave Classic discovery idle during this check to preserve PAN. |
| In **Evidence**, under **LoRa survey journal**, select only the just-finished session and choose **Full local survey**. For BLE, tap the just-finished row under **Android field sessions**. | Check the local export receipt reaches **exported**. Default location is **Downloads/DDK-Surveys**. Keep the private original. A separate trusted remote receipt is required for **synchronized**. Coordinates and raw advertisements stay on the phone unless the operator exports them to a chosen local folder. |

While discharging, 15% triggers an in-app warning and 5% triggers a graceful partial save. End a brief test as soon as its evidence is collected. If two surveys finish close together and one export remains pending, tap **Evidence → Retry pending** and check for its verified receipt. This recovered the retained survey on the Android 13 emulator.

If a different app holds DDM1, hand it off locally and start a separate bounded run. If the first run has no fresh RF, preserve the receipt, transmitter timing, USB frame count and GPS outcome before drawing conclusions about the antenna. Keep only aggregate field results in shared engineering notes.

## Reproduce the unsigned build

Use JDK 17, Gradle 8.9, Android platform 35 and Build Tools 34.0.0 on the product tree. Run the following from the repository root. The CI workflow also lists the offline backend regressions and the Meshtastic SDK 2.7.11 synthetic transport tests. [Exact workflow](https://github.com/DigitalDropkick/dd-pocket/blob/948154a5e42417c84c134b38f21ff8d1712d7ee3/.github/workflows/integration.yml)

```bash
gradle -p android --no-daemon --max-workers=2 :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
bash release/verify-apk.sh unsigned android/app/build/outputs/apk/release/app-release-unsigned.apk \
  b10849995b03cb5a80a305d6892f8e96b7cc2912008f3c717ec13fc6fc9786a0 4
```

## Recovery and later tests

Stop and save running surveys from the app. Keep the installed package, app-private originals, original signing backups and verified exports. The RC3 source checkpoint is `12e60fc07ff396b1428c3ddb6d2209dd51eb00f4`. RC4 upgrades the RF database from schema 2 to 4. A routine recovery update requires the same signer, a version code above the installed version and a reader or tested migration compatible with schema 4. A plain RC3 APK with a bumped version code cannot safely open that database. The previously installed previews and the existing Termux utilities are independent fallback paths.

After the brief acceptance run, schedule same-radio replug, different-radio handling, an extended screen-off session, integrity verification at an alternate SAF folder, loss of a folder grant, calibrated owned-advertiser distance trials and one separately supervised native Wi-Fi recovery. Continue to distinguish emulator results from physical measurements. [Current device evidence](../../DEVICE.md) · [Queue and optional MeshDeck interface](interfaces.md)
