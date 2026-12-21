# Inventory, range and original-run acceptance

## Version boundary

Pocket 0.6.0-rc4.43 code 67, Sweep 0.4.2 code 10 and database schema 13.
The product revision is `b958798390029ecd30eec9ef56168dbff96e40f6`.
The Termux bundle fingerprint is `ac2c3fe27f9f263d025109b1666135a3a08444caeee5a23287e83b9a06b758fc`.
Only the public frame interpreter changed in the OnePlus bundle. Android-only receivers
use the same signed apps without Termux. The reference release is RC4.42 code 65 and
Sweep 0.4.1 code 8. Keep both APKs and the matching return backend together.

## Operator workflows

1. Under **Known equipment**, open **Add my camera** or **Camera review**. Enter an
   authorized device and the exact interface from a label or manufacturer app. Existing
   devices need no reset. Mark setup stages only when observed. Keep temporary setup APs
   and enrollment observations historical. Confirm grouping yourself. A client report
   speaks for its AP at the stated time. A DHCP lease, an NVR reference, an AP beacon and
   a client observation support different statements. Correct or withdraw a mistaken link.
   A shared name or vendor never proves a camera or an asset match. The optional station
   projection omits private form details. A withdrawal preserves the earlier history.
2. **Signal history and calibrated range** and **Signal trend** show a six-minute
   measurement trace. Select the rolling window for the transmitter. Slow broadcasts,
   stale results and receiver outages can leave gaps. Strength changes do not establish
   motion. Calibration requires a confirmed interface, receiver, band, mode, placement,
   site and environment. Keep wall and clear profiles separate. Use independent outward,
   return, validation and changed-orientation stops. A single old threshold has no fit.
   Use strength mode when the fit or placement is in doubt.
3. In **Sweep → Saved**, open a completed recording and choose **Export a saved run by
   source**. Alternatively open **Pocket → Analysis export** and select the parent or an
   individual child. Choose one source or **All sources**. Authorize private originals.
   Include native ZIPs separately if required. The destination defaults to the local
   Downloads/DDK-Surveys folder. Verify the summary and retain the original archive.
   Compare the coverage receipt with the saved rows before interpreting a silence.
4. In Sweep settings or the LoRa survey, optionally select **Save GPS source data**.
   It needs receiver GPS recording and location permission. Leave it off when unnecessary.
   NMEA and GNSS depend on the platform. Extra events can increase storage and power.
   They never increase the count of position fixes.
5. On stock Android leave native Wi-Fi off. New installs outside the validated handset
   default to off. Explicit saved choices survive upgrades. Test BLE and Android Wi-Fi
   with Classic, USB radio, GPS and repeat off. Disable automatic site contribution
   during a comparison and restore the prior preferences afterwards.

## What a private run contains

The ordinary saved journal remains authoritative. A private `dd-pocket-analysis-v1`
archive in `run` mode carries the original installation and sparse cursors, retained
originals, closed headers, writer receipts and selection evidence. A source can share
receipts with another source. A LoRa packet can carry a receiver location. Raw and
normalized representations of one reception must be counted once. The archive has
no sync acknowledgement. Use a full private export for older unlinked records.

Inspect `run.capture`, `run.limitations`, `measurement.retained_original`, the
ordered Android information elements, original BLE scan buffers and any nested native
files. Unknown fields, repeated fields, controller truncation and storage loss are
distinct. Android can suppress frames. Classic exposes discovery results. USB reception
retains approved scalar metadata and excludes private communications and configuration.
The optional accelerometer context is summarized. No exporter can recover a buffer
that never reached the recorder or existed only in an older temporary Live view.

Verify the transferred SHA-256 separately. The private importer retains exact copies under
`original-runs/<sha256>.zip` beside history. It refuses unrelated members and inconsistent
originals. A repeat import adds zero readings. The station shows scoped imports as partial
until the complete header arrives. Native reinterpretation checks the archive, session,
PCAP, channel, byte offset, measurement time, transmitter and RSSI before deriving facts.
Never copy a field archive, map, identifiers or signing inputs into the repository.

## Measured checks on December 21

* 25 release GUI gates passed on an Android 13 emulator. A schema 13 to 13 in-place
  upgrade kept both journals and the equipment record. The 30-minute screen-off
  regression closed at 1,800,101 ms with 7,234 original rows, zero failed inserts
  and automatic sealing 1,529 ms later. The old dispatch threshold could miss a
  nominal 30-minute test by a fraction of a second. The new tolerance applies only
  to the dispatch decision for an already closed recorder.
* The authorized OnePlus and stock Motorola accepted the same signed pair. The
  OnePlus upgrade preserved 27 table counts, 1,163,966 original journal rows, the
  equipment associations and the single Home baseline. The test itself was
  unassigned. Both phones ran managed Wi-Fi and balanced BLE for ten minutes.
  The OnePlus archive sealed 631 ms after stop. Its 3,649 BLE advertisements all
  retained the scan buffer. 1,977 callbacks occurred while noninteractive.
  The 221 Wi-Fi results included 191 platform updates and 30 cache entries.
  Five phone Bluetooth events and 27 journal entries bring the total to 3,902.
  Writer failures and duplicate inserts were both zero. The zipped rows matched the
  separately synced originals. The station reported both sessions and the same
  count, and a second replay added zero rows.
* Private replay matched all 24,416 saved beacon references to original frames.
  Reinterpretation named four additional element types without changing the stored
  recordings. A known element number does not identify an opaque vendor payload.
  Prior capture versions sometimes omitted the BLE scan buffer. Retain this
  limitation in longitudinal comparisons.
* The calibration and camera workflow checks use synthetic examples and private
  historical replay. Independent field confirmation of a physical camera, enrollment
  or a reliable range estimate is still required. No automatic equipment association
  was made.

Run the Android tasks from android/ and the other checks from the project root.
Use disposable emulators only for destructive fixture resets.

```sh
gradle --offline :app:testDebugUnitTest :sweep:testDebugUnitTest :app:lintDebug :sweep:lintDebug :app:assembleRelease :sweep:assembleRelease
python3 -B -m unittest discover -s tests/e2e -p 'test_*.py'
python3 -B tests/e2e/catalog.py
python3 -B tests/e2e/release_gui.py "$APK"
```

For a two-handset comparison, use tools/pocket_sync/receiver_pair.py with two original
private run archives. Verify both digests first. Limit each comparison to intersecting
recording intervals. Supply a measured clock offset only if its sign and uncertainty
are established. A common ten-second bin describes reception of the exact interface.
It cannot establish ownership or equality of two rotating addresses.
