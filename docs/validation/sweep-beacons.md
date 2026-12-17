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

## Automatic attachments · Pocket Internal RC4.35

Product `1249d2b026a837836ecab8cb01a606821b14a471`, code 51. Code 50 remains reserved for the previous recovery kit. Only the publisher in `scripts/dd-pocket-monitor` changed on the handset's Termux side. The usual Python hard link still publishes a closed, flushed ZIP where available. When Python omits that API, the publisher uses the adjacent Termux coreutils `ln -T` binary with separate arguments. Neither path replaces existing files. A publication failure records the missing attachment in the final receipt. The monitor fingerprint is pinned in the matched Android build. Radio controls, recovery locks, permissions and schema remain unchanged.

### Verification on December 17

- `python3 -m unittest discover -s tests/e2e -p 'test_sweep_backend.py' -v` reproduced the missing API crash in both new cases on the old code. All four cases passed after the fix. `python3 tests/advanced_wifi.py` passed nine cases. These use test receivers.
- In `android`, Gradle 8.9 ran `--offline --max-workers=3 :app:assembleRelease :app:assembleDebug :app:lintDebug :app:testDebugUnitTest`. All 146 Pocket tests passed. Lint reported 302 warnings and zero errors. A clean source archive with the product commit reproduced the unsigned APK. USB readback matched the owner's signed APK.
- Android 13 debug emulator ran both GUI scripts again on Pocket 51 with Sweep 5. The signature gate, synthetic captures, original-frame navigation, automatic record handling, stop, export, cold reopen and checksum rejection passed. An in-place debug upgrade to recovery code 52 retained four original survey hashes, 193 observations, 36 events and six field runs. SQLite quick check passed.
- A private on-device backup covered the database, old utility and the three original survey folders. Verified all recorder and radio locks were idle. Replaced the single utility atomically under the Termux UID and installed the verified APK with `adb -d install -r`. The installation date, Termux grant and owner signature remained intact. The installed fingerprint, SELinux app storage label and utility mode matched the planned update. The handset check `dd-pocket-backend monitor <matched-fingerprint> inspect handset` returned ready with root, restoration, driver, managed Wi-Fi, association and global IP verified.
- In the OnePlus Termux environment, a temporary home and simulated receiver exercised the update's automatic session completion with one synthetic beacon. The journal, final available receipt, identical PCAP and checksum passed. Independently replayed the real 12-file publisher into private temporary storage. All 19,387,881 PCAP bytes matched, all 54 manifest entries verified and an attempted second publication preserved the first file. Both tests passed on the staged utility and again after installation. They left the production survey files untouched.
- Reopened survey 3 through Sweep after the matched update. Byte-compared all three retained ZIPs and compared all 1,639,861 prior rows across 26 app tables by row ID and column. Zero differences. No new live radio survey was started for this update. The next authorized pass will be the first live, end-to-end check of the new publisher feeding Pocket's automatic ZIP save.

The normal quality filter and the frame viewer answer different questions. Counts from the on-device offline decoder agree with the viewer. Raw frames flagged by the receiver for a failed frame check sequence (FCS) can be reviewed, but cannot be relied upon as valid observations. Records that fail the broadcast beacon header check stay outside the viewer and remain in their original PCAPs.

| Survey | Accepted readings | Bad FCS shown | Broadcast frames shown | Outside broadcast filter |
| --- | ---: | ---: | ---: | ---: |
| 2 | 23,283 | 1,016 | 24,299 | 1,593 |
| 3 | 39,004 | 3,206 | 42,210 | 3,959 |

The latest archive also includes session and collector logs, coverage, per-frequency requested and measured listening time, tuning output, inventory and recovery records in its nested native ZIP. **Saved → survey → Export complete ZIP** exports the sealed archive. The separate survey 2 recovery copy stays local.

### Artifacts and rollback

| Item | SHA-256 |
| --- | --- |
| Unsigned Pocket 51 | `f20037b44e05c65dcdad71693880cb5b8202f6338b5f895b2eac24cbb5f0abe3` |
| Owner-signed and installed Pocket 51 | `2e6deb4ad1269830f0129d77ea3d57cd24767ea0447f264a9739db13ecc9255e` |
| Backend bundle ID for 51 | `6600671d819fab655d33a3316f7d3ec3673e26d19347f9f17263461c31ceb9ab` |
| Unsigned recovery 52 | `c306ce060f110c1cf8721ab5a9b3696963106ad4ca00f571513bfaa157f50326` |
| Prior backend bundle ID for recovery | `bf8dc93dd188d81f2db373604a6d9489381450b0885881f7cf5ac4915a21f2bb` |

Use the desktop kit `~/Desktop/DD-Pocket-Sweep-RC4.35` for the matched pair. If rollback is needed, finish recording, verify the backup under Termux `~/.local/share/dd-pocket-owner-backups/pre-rc435-1249d2b` and privately run `./sign.sh recovery` on the Acer. Verify the signature and install code 52 in place while restoring the kit's recovery monitor under the Termux account. Verify the previous bundle ID and archive hashes before recording again. Recovery restores the previous publication limitation. The next update after recovery requires a code above 52. No data reset or Sweep downgrade is needed.
