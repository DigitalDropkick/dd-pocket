# RC3 owner acceptance

Product commit `b6a56c07fe5ad213906e920cb5157eece673a780` builds DD Pocket Internal 0.6.0-rc3, version code 3, package `com.digitaldropkick.pocket.internal`. The previous RC2 product is `a8a5f0a`. The seven original LoRa utilities are pinned at `be2134e`. [RC3 source](https://github.com/DigitalDropkick/dd-pocket/commit/b6a56c07fe5ad213906e920cb5157eece673a780) · [RC2 source](https://github.com/DigitalDropkick/dd-pocket/commit/a8a5f0a3d155d104a5884500c51029784b8b4754) · [Hardware baseline](https://github.com/DigitalDropkick/dd-pocket/tree/lora-v0.2-baseline)

## Sign and update

1. On the Acer, enter `bash ~/Desktop/DD-Pocket-RC3-Owner-Kit/sign-rc3.sh`. At the first prompt enter the public certificate SHA-256 from your independent backup record. The helper asks you locally for the keystore path and alias `dd-pocket`. Enter passwords directly into Android's signer. Use the included unsigned verifier and the same candidate's signing helper if signing elsewhere. [Portable procedure](../internal-signing.md)
2. Check for the helper's final message verifying the signed internal APK, version code 3. The helper checks the certificate against your public pin and compares APK contents with the reviewed unsigned input. Transfer only `DD-Pocket-Internal-0.6.0-rc3-signed.apk` through your own channel.
3. On the unlocked OnePlus, open that file in the Android file manager and choose **Update** for an existing DD Pocket Internal installation, or **Install** for a first internal installation. RC1 and RC2 internal installations can update directly to code 3. If Android reports a signature mismatch or downgrade, stop and compare the package, code and public signer before proceeding. Keep the current installation and app data.
4. Open **Live**, then **System → RC2 dashboard and CLI tools**. Check an existing report, baseline and BLE import under the same package. The original launcher component remains registered. Preview packages and the Termux installation have their own data.

The reviewed unsigned SHA-256 is `fc5d5196e1ad52edd791fffa1395a5b5db2b37ae736e0c030cfda525377ba7c5`. The matching backend fingerprint is `bfa4043a81bfc566245695ad368d35cd076b1a9c98d957743433255087510472`. Keep a copy of the verified signed result with the owner's release records. [Unsigned build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47230867769)

## Pair the backend when the operator is ready

The Android installation and the Termux utility update are separate. With collectors stopped, review `bash install.sh --check` in local Termux from the exact RC3 source. If you approve replacing the listed utilities, run `bash install.sh --apply` there. Retain the specific `~/dd-pocket-backups/install-…` receipt. The installer stages and backs up tool files. Historical surveys and the inventory have separate paths. Existing fallback `mesh*` utilities have different names.

The USB worker requires the working Android-authorized Termux:API path, `termux-usb`, libusb and the Meshtastic Python SDK **2.7.11**. GPS additionally requires `termux-location` and a location grant for Termux:API. Use the known baseline setup as the reference for the handset. Check `dd-pocket-backend status` against the fingerprint above. In **System → Termux report folder** choose exactly **Termux → DD-Pocket-Reports**. It is a read grant. **Radios → LoRa / Meshtastic → Check backend** accepts the status line or requests a read-only check. The optional Android RUN_COMMAND permission and Termux's external-app setting grant broad power. Manual mode presents the same fingerprint-guarded command for review in local Termux. The phone checks the installed files again at execution.

## Supervised OnePlus checks

| Operator action | Record before advancing |
| --- | --- |
| Inspect the app immediately after the update. | Version code 3, original RC2 entry points and an existing private report. An unlinked source shows an unavailable or cached state. Reopening old receipts must not create live RF. |
| Close other clients of DDM1. Connect the single supported USB radio. Start a short LoRa survey with an antenna label and GPS off. | Android USB grant, matching local node and firmware if reported, verified config nonce, one segment and a final receipt. A period without verified fresh RF ends as insufficient. Verify no GPS fixes were collected. |
| With a controlled transmitting accessory available, start a bounded survey with GPS explicitly selected outdoors. | Compare the receiver-reported RSSI, optional SNR, hop fields and timestamps against the same owned observation. The map displays the phone's fix, age and accuracy. MQTT, local echoes, stale reception and missing SNR remain distinct. |
| Pause, resume, then unplug and reconnect the **same** radio while the operator is present. If Android needs consent again, choose **Request USB grant**. | One survey ID, an interruption receipt, a new nonce and USB segment, earlier rows preserved. A different device identity must end the survey without appending its RF. The configured wall-clock budget includes pauses and detach time. |
| Run a 15-minute receive-only survey from the GUI with its folder linked. Lock the screen. | Record battery percentage and charging state at both ends, USB continuity, fresh packet times, GPS ages, interruptions, disk use and wake-lock release at stop/deadline. The emulator cannot establish OnePlus power draw, USB reconnect timing or vehicle performance. |
| Save two snapshots. Compare them, then review an approved held-out Wi-Fi reference. | Check source timestamps, the five-minute window, scope limits and per-frequency coverage. New-to-reference requires the same site, a later native survey and repeatedly verified reference frequency. Prior observation does not approve equipment. |
| Separately supervise a native Wi-Fi operation on a local recovery path. | Check actual per-dwell changes, stop/cancellation and staged health. If association or global IP fails, retain partial observations and stop. Internet reachability has its own status. |
| Export a finished survey to a local file. Inspect the packet-only station spool first. | Stable records, expected source IDs and no GPS by default. Opt-in co-located receiver positions have the **receiver's** node ID. Any transfer or import into production MeshDeck is a separate operator decision. |

## Recovery and rollback

Stop the affected collector and retain its receipts. **System → RC2 dashboard and CLI tools** remains available in the same app. The verified `lora-v0.2-baseline` remains an independent fallback after the RC3 USB owner releases the radio. Reinstalling the exact previously approved backend using its own installer is one way to restore that backend's command fingerprint. Retain the matching chooser, backup receipt and operational data.

Android ordinarily rejects a lower version code. An app rollback preserving private data requires a reviewed build of the prior source at a **higher unused version code**, signed with the same owner key. Its public verifier must expect that new code. Avoid uninstalling the internal application or clearing storage. RC3 keeps its measurement journal separately from the earlier report archive. The previous releases and their unsigned build provenance remain in Git.
