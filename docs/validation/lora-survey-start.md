# Starting a LoRa survey with DDM1

## RC4.33 · Repeated connections after charging

Use the setup steps below. If another app opens by default on the OnePlus, use **Settings → Apps → that app → Open by default → Other default preferences** to review the current association before clearing it. On the next connection choose DD Pocket Internal and Always. The owner selected that default for DDM1 on this handset. The first build treated the Android bus number as unique within a boot. This phone can reuse the number. The new build suppresses repeat notices for a single second and still checks the actual serial digest, current grant, node ID and survey state.

Code 47 source `ce7ecc6775849c38ffd70434d826fc0b5592a76f`. The same Gradle, catalog and emulator commands below passed again with 144 JVM tests, zero lint errors and 302 warnings. The separate clean build reproduced the unsigned SHA-256 `fad8e9dbabb827c527fbd85c41a9985cf554012c3642a30df8c9daa19ad6b065`. The disposable API 33 emulator verified retained survey and receipt digests after upgrading from code 46 to 47 and installing recovery code 48. SQLite quick check passed. The unsigned recovery SHA-256 is `b93e85e757e13d7bb68a608b48dd6be52480be2cebca3db91b3121b28421af6b`. [Actual OnePlus results](../../DEVICE.md)

### Reproducing the installed APK from GitHub

The published commits use the project's GitHub no-reply identity. Their file trees match the original build commits. Gradle embeds the product commit in the APK, so use the original identifier when reproducing a specific build.

| Pocket version | GitHub source commit | Embedded product identifier |
| --- | --- | --- |
| RC4.33 (47) | `32c73cc4bb8a3dc29f31bb0d7d2a530ccb80f691` | `ce7ecc6775849c38ffd70434d826fc0b5592a76f` |
| RC4.32 (45) | `dcf65afa9d8c997be6e892289e11670535802b27` | `3f87204dfdba62eaac8f61dec8cf9034f1ed87bc` |

For RC4.33, run the following in the published source's `android` directory with Gradle 8.9 and JDK 17. Compare the unsigned digest with the value above before signing privately.

```sh
DD_POCKET_PRODUCT_COMMIT=ce7ecc6775849c38ffd70434d826fc0b5592a76f gradle :app:assembleRelease :app:testDebugUnitTest
sha256sum app/build/outputs/apk/release/app-release-unsigned.apk
```

## RC4.32 · USB attachment and automatic refresh

1. In the local DDM1 Meshtastic settings, enable **Security → Serial Console** and save. Use a data cable. Finish any Termux or other USB session first.
2. When Android offers a USB handler, choose **DD Pocket Internal** and **Always** if available. A grant for Termux is separate. If Android asks again, approve Pocket for this attachment. Open **LoRa survey** manually if the chooser is unavailable.
3. Start a manual survey. Select **10 minutes** for the new preset, or use a short session for setup. Turn off **Record receiver GPS** if desired. Wait for **listening** and check the displayed node. Under **Automatic USB surveys** tap **Remember** for the expected radio. Use **Stop and save** to end setup.
4. A new, Android-approved attachment of this receiver while idle starts one ten-minute survey with GPS off. This feature requires a readable serial. Another radio, missing consent, multiple radios, an active cycle or a pending operation cannot start a new automatic survey. A manual pending request keeps its own choices. Android may delay delivery while locked. If needed, unlock, reopen the controls and tap **Reconnect receiver**.
5. During a live survey, unplugging and reconnecting can add a USB segment. The original timer continues through the gap. The service checks the receiver node again before using buffered observations. An automatic session also checks the stored serial digest. A changed identity stops the attempt. **Forget** disables future automatic starts. To stop the current survey use **Stop and save**. For a cycle use its own controls.

### Data and failure handling

Feature `usb` uses Android host consent for 239a:8029. Android's USB manager permission guards the launch activity. Pocket does not request that privilege. The activity re-enumerates and checks the grant on one current device. The service verifies the session and radio again. Code 45 originally used a boot count and attachment ID. Code 47 uses the one-second check above. Private preferences store the enrolled serial's SHA-256 digest and node ID. These checks help catch equipment mix-ups. They provide no cryptographic authentication. No raw serial is exported. No additional radio transmit, GPS, Wi-Fi, Bluetooth or root capability was added.

DDM1 firmware 2.7.26 uses an empty local heartbeat to request queue status. Pocket expects the first status after handshake, then checks 45 seconds after a reply. After 12 seconds it retries once. A further 12 seconds without a response reopens the link after the existing short delay, subject to the original survey deadline. Queue status can also arrive independently. A recent reply establishes local USB traffic only. The RF count uses separate packet classification. Older firmware without status replies may reconnect repeatedly. Check firmware, serial settings, cable, exclusive ownership and Android permission if a run keeps disconnecting. [Firmware implementation](https://github.com/meshtastic/firmware/blob/v2.7.26.54e0d8d/src/mesh/PhoneAPI.cpp) and [Android host permissions](https://developer.android.com/develop/connectivity/usb/host).

### Verification on December 17

Product `3f87204dfdba62eaac8f61dec8cf9034f1ed87bc`, package `com.digitaldropkick.pocket.internal` code 45. Two independent source trees built identical unsigned bytes using Gradle 8.9, JDK 17, platform 35 and Android build-tools 34.0.0. SHA-256 `a9faf537cf327065cb1ce843ffcc60e661d64fbecb1341d8324c7f92d10dad1b`. The on-device backend fingerprint and `bash scripts/dd-pocket-backend source-id` matched at `bf8dc93dd188d81f2db373604a6d9489381450b0885881f7cf5ac4915a21f2bb`. Sweep code 4 is unchanged.

- From android, `gradle --max-workers=3 :app:assembleRelease :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` passed with 143 tests, zero skipped and zero lint errors. There were 302 warnings. The clean archive rebuild used `DD_POCKET_PRODUCT_COMMIT` set to the product hash. Both unsigned code 45 and recovery code 46 passed `release/verify-apk.sh unsigned` with their respective pins.
- From the repository, `python3 tests/e2e/catalog.py` checked 106 workflows. `python3 tests/mesh_wire_fixtures.py` and `python3 tests/field_lora.py --sdk` passed with Meshtastic 2.7.11. Java tests covered quiet operation, delayed response, stall, reconnect timing, malformed frames, incorrect serial or node, and preservation of duration indices. The Python tests cover simulated USB through the separate Termux implementation.
- Disposable Android 13 AVD only. `ANDROID_SERIAL=emulator-5592 python3 tests/e2e/lora_quick_start.py` passed on the update. Both Home and Sweep waited for a receiver. Cancellation, rotation, background return, 120-second expiry and retry created no empty survey. Separate UI checks selected ten minutes without GPS, read back 600 seconds and confirmed enrollment disabled without a receiver. A synthetic completed survey and receipt survived an in-place switch from debug 45 to debug recovery 46 with matching row digests, schema 13 and successful SQLite quick check. Recovery unsigned SHA-256 `e40be566ee229449a8116d803ae90aeaf55d34a1f5116bb7ee5f2e9a24f4d501`.
- [Physical OnePlus run](../../DEVICE.md) used Pocket's existing Termux recorder. See the later code 45 enrollment and code 47 checks in the device record. The owner-signed update started a new survey on attachment and received six local replies. The next physical test is a mid-run unplug. Verify the original ID, added segment, fixed deadline and exported event order. Check denial, missing serial and mismatched radio with controlled devices.

## Earlier manual workflow

Pocket Sweep has a **LoRa survey** button below Start collection. Pocket Home has **Start LoRa + GPS** beside the duration selector. Either button opens the same Pocket receiver controls and starts a two-minute wait for a supported radio. The survey duration begins when Android grants access and Pocket starts its recorder. The LoRa workspace also opens these controls for setting a duration or antenna label and choosing GPS before starting.

1. Power DDM1 and connect it to the OnePlus USB data port. The app also handles attachment after tapping the shortcut. The receiver screen shows what Android currently enumerates. Use **Recheck USB** at any time.
2. Tap **Allow** on Android’s USB request when it appears. For optional receiver GPS, allow precise location or switch off **Record receiver GPS** and retry. If more than one supported radio is attached, choose one. The receiver asks for its configuration handshake and reports **listening** only after matching the response and radio identity.
3. Watch the fresh RF count. An idle radio can remain listening with zero fresh packets. Open **Live readings and history** for the existing packet charts. **Stop and save** seals the standalone survey. A receiver owned by a collection cycle identifies the cycle in its status. Stop that receiver from the cycle controls.
4. If DDM1 drops out during a survey, use **Reconnect receiver** and approve access to the new USB attachment. Pocket keeps the original run ID and checks the radio’s node identity at handshake. The original session deadline still applies. The receiver notification reopens its controls while LoRa is recording.

The documented receiver USB descriptor is `239a:8029`. A different descriptor stays visible for diagnosis. Devices with matching interfaces but an unvalidated product ID are ineligible for this CDC driver. An empty Android host list means the app has no USB device to present to the permission dialog. Phone USB power and a port reporting host mode are useful diagnostic evidence. Neither establishes that USB data enumeration succeeded. There is no root or Termux prerequisite for this survey. [Android USB host documentation](https://developer.android.com/develop/connectivity/usb/host)

## Field diagnosis on the installed predecessor

The owner reported repeated reattachments during a trip. Source review reproduced three distinct UX problems. Home discarded a start made before enumeration. The old LoRa form kept the device list from when it opened, and allowed a timed receiver run to begin without a USB grant or an attached device. In Pocket Sweep an Android grant for an all-interface cycle required another Start tap. The previous picker in the mixed cycle also required reopening the form after hotplug. The single-radio shortcut, the all-interface cycle and the passive awareness listener retain distinct collection choices.

On December 10 the owner connected DDM1 twice with the OnePlus on RC4.29 code 42. Read-only Tailscale diagnostics found the handset change from USB device/sink to host/source. USB data was enabled. The kernel listed only its dummy root hub (`1d6b:0002`), the Android host manager had no attached peripheral and its connection history did not grow. Four earlier attachments in that history had DDM1’s expected descriptor. This establishes the field failure before application permission on these checks. The radio, cable, port and phone host-controller path still require isolation. The vendor OTG switch read zero on this build, while the port reported host. The owner has no exposed OTG menu. This reading does not establish the cause. No phone USB role or setting was changed remotely.

## Controlled physical acceptance

- Use the same DDM1 and individual cable on the Acer as a reference. `lsusb -d 239a:8029` checks the descriptor without claiming the radio. Compare with Pocket’s fresh USB status after reconnecting to the OnePlus.
- With the owner-signed update, start a short survey from Home or Sweep. Observe Android consent, **listening**, and one fresh incoming packet from a second owned radio. Compare the fresh count with the live chart. Cached and locally generated packets retain their existing classifications.
- During a longer bounded run unplug the receiver, reconnect it, and approve again. Check the same session ID and an additional USB segment. Stop and save, then reopen the original survey. Record any gap or insufficient reception. The owner-signed RC4.30 is installed. The physical shortcut, live empty-device status, recheck and cancel passed. The Android permission prompt, same-radio reconnect and handshake on this build await enumeration.
