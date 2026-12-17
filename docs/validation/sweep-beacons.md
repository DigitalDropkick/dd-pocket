# Pocket Sweep 0.3.0 · saved beacon viewer

## Reading the evidence

Open **Pocket Sweep → Saved → a survey → View full beacon capture**. Each position is one retained broadcast beacon. Use **Next**, **Previous**, **Jump** or **Channels** to move through the original files. The order follows the archive and each file's record offsets. **This BSSID** restricts the frame list to the selected address within the survey. **All beacons** restores the full survey.

Scroll past the timestamp, receiver header, transmitter, frame length and file offset to see the information elements in wire order and every retained packet byte in hex and ASCII. Missing, repeated, unknown and truncated elements remain distinguishable. Receiver-reported bad FCS is a warning. It can explain a difference between retained frames and accepted journal readings.

For one reading choose **Browse readings → Native Wi-Fi → a reading → Analyze BSSID history**. The viewer matches survey membership, session, filename, byte offset and address before opening the frame. **Journal** shows the complete original saved record and lets you page through the readings. Address history can span sessions. **Pocket history report** keeps the existing aggregate report available.

Only saved public broadcast beacons in classic radiotap PCAP files are decoded. Managed Wi-Fi scans and older journal-only records have no raw frame to reconstruct. The viewer describes unavailable or rejected evidence and leaves the saved records readable. It verifies the outer ZIP SHA-256 against Pocket's saved digest. An optional local recovered copy is separately verified and labeled, and stays outside the original export. Preview uses private temporary storage limited to the lesser of 1 GiB and half of available space, with up to four million indexed frames. A complete original archive can still be exported from Saved.

## Build and tests

Product commit `2ef2b622e99475a70458baa371de355395b0d234`. No new permissions, migrations, receiver changes or network access. Sweep code 5 uses the same owner signature as the existing code 4 and Pocket Internal 49. The original development checkout was left in place.

- From `android`, Gradle 8.9 with JDK 17 ran `:sweep:assembleDebug :sweep:assembleRelease :sweep:testDebugUnitTest :sweep:lintDebug :app:testDebugUnitTest`. 3 Sweep tests and 146 Pocket tests passed. Sweep lint recorded 29 warnings and zero errors. Two unsigned builds matched SHA-256 `cf996c9bf3127bd4c0e31843b4699245134365213c31ff4316950b2bca05bf5a`.
- Disposable Android 13 debug emulator, `python3 tests/e2e/sweep_beacon_gui.py` and `python3 tests/e2e/sweep_gui.py`. Verified synthetic original frames, channel navigation, bad FCS label, address selection, reading links, recovery copy, journal fallback, checksum rejection, repeat launch, ordinary collection and export. Rehearsed a higher-version rollback and verified the saved ZIP digests, recovered copy and database counts.
- Owner-signed code 5 SHA-256 `076288bb92426be150956b388487f2c24c7d973165edd73887ee9e0094cab3d8`. Verified package, version, signer and payload against the unsigned build before the in-place USB update.

## Recovery and limits

On the OnePlus, Termux Python lacked `os.link`. Reproducing the archive step on an isolated fixture raised AttributeError at publication after collection. The native stream and original files could survive while the published ZIP was missing. The viewer cannot reconstruct missing bytes or change that backend. The matched backend fingerprint is compiled into Pocket Internal.

For survey 2, all 23,283 journal references matched their offsets, timestamps (within one millisecond) and BSSIDs across six retained PCAPs. A separate on-device copy was bound to the SHA-256 of the sealed survey. For survey 3, the same checks matched 39,004 journal entries across 12 PCAPs. After Wi-Fi restoration and lock release, the existing publisher ran once with an exclusive Termux hard link for this invocation. Its ZIP was checked against the source bytes and manifest before publication. The recovered session notes preserve the interrupted status and the separate complete journal. No live receiver command or change to the installed tools was needed.

For rollback only, sign the included prior Sweep logic as code 6 using `./sign.sh recovery` in the Acer desktop kit `Pocket-Sweep-0.3.0`. Verify the owner certificate and update in place with `adb -d install -r` and the signed recovery APK after all recorders are idle. Do not uninstall or clear data. A later update must exceed code 6.

## OnePlus acceptance

Survey 3 finished its own Classic window before the update. Pocket saved 43,933 observations and 840 events with a partial-coverage warning. The recorded reasons include USB LoRa unavailable and a stale queued Wi-Fi note. Wi-Fi had restored and all 12 PCAPs were present. Confirmed driver mode 0, no active guard, both locks free, no active receiver runs and matching checksums before installing with `adb -d install -r`. Readback matched the signed APK, original installation date and Pocket code 49. After browsing, all three ZIP hashes, schema 13, 776,003 observations, 41,131 events and 526 field runs still matched.

On the LE2115 the viewer showed 42,210 broadcast beacon frames for survey 3, 24,299 in the separately verified survey 2 recovery copy, and the full saved journal with a missing-PCAP notice for survey 1. Verified the information elements and hex sections, address filter, next frame, journal and direct jump back to the last frame. The Native Wi-Fi reading analysis opened directly on beacon 1,633 of 1,633 for that address. With larger text, swipe upward on the dialog's bottom button area to reveal **Analyze BSSID history**. Adjusting the scroll inside the reading text only moves the JSON.
