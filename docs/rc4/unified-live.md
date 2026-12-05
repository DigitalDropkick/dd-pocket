# Unified Live and Wi-Fi interface families

DD Pocket Internal 0.6.0-rc4.5, Android version code 9. The field app uses one foreground Live screen. Temporary measurements go into memory. Equipment records, familiar markers, site expectations and deliberately saved snapshots stay in the private application database.

## Start at Live

1. Open **DD Pocket Internal → Live** in the bottom navigation. Bluetooth and managed Android Wi-Fi are selected on first use. The source checkboxes start or stop each observer independently. LoRa attaches to the existing USB receiver service when available. A USB permission request requires an operator tap.
2. Tap **Allow nearby observations** if shown. Bluetooth uses the Nearby Devices permission. Android Wi-Fi needs precise Location permission and the system Location switch. Wi-Fi requests discovery at the selected interval. The platform can delay or decline a request.
3. Tap **Expand radar** for a larger surface. Pinch, zoom or pan there. Tap a triangle for Bluetooth, a square for Wi-Fi or a circle for LoRa. If points overlap, select the exact row in **Signals at this point**. **Select a radar point** and the expanded **Signal list** provide a text alternative.
4. The point panel shows the exact identity, measurement, timestamp, freshness and available identification clues. **Open signal locator** follows that identity. Radius follows smoothed RSSI in dBm. Angle is a stable layout position. Stale points fade and expire after five minutes. Live movement never implies physical direction or distance.
5. Use **Registry · all identities** to select known, familiar or unclassified observations. **View options** controls labels, minimum RSSI, pause, listen-only Bluetooth and Wi-Fi discovery at 35, 60, 120 or 300 seconds. Listen-only Bluetooth depends on an Android scanner already running. Disabling that option requests ordinary BLE discovery. Neither mode connects to observed devices. **Home → Start passive monitoring** opens the same screen with listen-only Bluetooth and on-demand Wi-Fi discovery for that visit. Leaving Live stops its temporary observers. Formal surveys retain their own lifecycle.

## Save one exact identity

- **Point → Add to site baseline → [site / baseline] → Add to baseline.** After the first selection, the same button goes straight to confirmation. A green underline and the words **expected here** indicate a local expectation. **Remove from site baseline** reverses that entry. Use **Live → Site baseline** to select a reference and review or remove expectations even after the radio stops advertising.
- **Point → Add to existing device → [equipment] → enter supporting evidence → Save assignment.** The selected address and protocol are locked. Select verified only when an independent record supports the exact match. **Register as new device** also asks for a friendly name. Repeat for another exact address to associate it with the same asset. Detach a single claim with **Remove device association**. The equipment record and its remaining interfaces stay available.
- **Point → Mark as familiar** records recognition of that exact identity. **Unmark familiar** reverses it. Familiarity, site expectations and equipment assignments are independent.
- Frozen native references appear in the picker when a linked site review lists them. Manual additions form an app-private addendum. The files, reference training pairs and holdout comparison in Termux retain their original contents. **Create local site baseline** makes a named empty list and requires operator selection of individual observations.

## Review related Wi-Fi BSSIDs

Open a **Wi-Fi square → BSSID family**. The point panel shows the reported SSID state, channel, frequency in MHz, security capabilities, Android’s Wi-Fi standard and timestamp. A suppressed SSID element is labeled **Hidden SSID**. An unavailable name is labeled **SSID unavailable**. Neither label changes the ownership or security classification.

Family candidates must have a recently measured peer BSSID. The strongest direct clues are a validated advertised Multiple BSSID profile pointing to the exact peer and independent verified registry assignments to the same asset. Address patterns, the local/global bit, similar network names, co-channel observations and matching advertised security provide weaker support. Four or more paired, varying scan measurements are required for the signal-correlation clue. A peer reported on a different frequency is labeled. Conflicts between exact registry assignments are preserved. There is no automatic family merge, transitive grouping or ownership change.

To confirm multiple interfaces, open a suggested peer, verify its independent evidence and choose **Add to existing device**. Each BSSID retains its own claim. When evidence is limited, leave the suggestion unassigned. The receiver collects access-point advertisements and Android scan metadata. A client’s LAN interface belongs in its separate registry field.

Sources for the Wi-Fi fields and profile address calculation are the [Android ScanResult API](https://developer.android.com/reference/android/net/wifi/ScanResult) and [Linux wireless subsystem documentation](https://kernel.googlesource.com/pub/scm/linux/kernel/git/stable/linux/+/714b82c18ba0d2e76e9c3fd7785ff5a060f5980b/include/net/cfg80211.h).

## Screenshots

These screenshots show an API 33 emulator receiving two controlled virtual BLE advertisers and a virtual Wi-Fi AP. The four views cover the [combined radar](screens/unified-live/01-unified-live.png), [Bluetooth point](screens/unified-live/02-bluetooth-point.png), [saved site expectation](screens/unified-live/03-site-expectation.png) and [expanded radar](screens/unified-live/04-expanded-live.png). Physical screenshots remain in the operator's private local evidence directory.

## Owner signing, installation and rollback

On the Acer, run the kit wrapper in your own terminal. Enter the existing keystore path, alias `dd-pocket`, and passwords privately when prompted.

```bash
bash "$HOME/Desktop/DD-Pocket-RC4.5-Owner-Kit/sign-rc4.5.sh"
```

The wrapper verifies the candidate bytes, package, alignment, version, signed payload and pinned public certificate. Install the resulting signed APK as an in-place `adb -s "$ONEPLUS_SERIAL" install -r` update after any active survey has ended. Report-folder grants and the previous install’s data belong to the same app identity. No backend update is required.

The RC4.4 field commit is `9b54a1ffdc6db23667d3905e4df032f94c70d90f`. This update adds tables to the private database. For a data-preserving rollback after installation, prepare an owner-signed **higher-version** maintenance APK that reads schema 6 and restores the earlier navigation. Keep the previous signing kit and protected originals. Uninstalling or clearing the production package would erase its private data.
