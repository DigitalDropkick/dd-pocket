# Saved BLE coverage and isolation

RC4.36 code 53 retains schema 13. In Live, temporary readings stay in memory. Recorder health signals are independent from the latest committed sample. A source with no saved sample can still be listening. An independent BLE or managed Wi-Fi run can be extended for up to five minutes at a time before its deadline, to one hour total. A coverage cycle owns its own schedule. Review individual runs under Saved.

## One-item experiment

Choose a persistent 15-minute BLE recording, keep Bluetooth enabled and leave the receiver fixed. Open Live → BLE isolation and saved comparisons. Select the collecting BLE session. Check only known stationary references. Edit the comma-separated item order if necessary. Keep the prompt visible. Leave everything in place for two minutes, then move one item away for one minute and return it for one minute. Confirm each change at the actual time. Repeat with the next item. An assistant can tap without lifting the phone. Mark receiver movements separately. End the test, then stop and save the recording when appropriate. Reopen the test to include late writes. A closed dialog can be reopened through Resume. There are no background alerts.

Times use half-open measurement intervals. The report uses the median, min–max spread, change from the opening phase, and last-sample lag. A 30-second lag is the freshness limit. The 6 dB reference warning is a review aid. Missing references and receiver movement weaken interpretation. No range or bearing is calculated.

## Compare

Raw addresses remain separate. Compare any two within one session. Use an optional local HH:mm:ss cutoff on that date, or the first phase boundary. Shared epoch-aligned ten-second bins use median RSSI and Pearson correlation. Missing bins stay empty. Successive streams receive one point each for a gap up to ten seconds, a shared public Apple prefix and boundary medians within 6 dB. Overlapping streams receive two points for at least six common bins with correlation at least 0.8 and one for a shared decrease of 6 dB or more during an away phase. Divergent phases reduce support. Scores are exploratory and do not establish identity. Undo review on the same pair. No enrollment or baseline edits occur.

Apple type and length bytes precede each field. Android supplies the company number separately. The model bytes in proximity pairing are little-endian. The [Bluetooth Framework model list](https://docs.btframework.com/bluetooth/.net/html/F_wclBluetooth_wclBluetoothLeAppleProximityPairingFrameData_DeviceModel.htm) associates 0x2010 with Beats Flex. Model, ownership, and operating state require independent confirmation.

## Storage and recovery

The existing private receipt table contains the experiment, items, reference addresses and marker times. Original measurements remain in the BLE journal. Full private exports and overlapping private time windows include the receipt. A time-window file can contain only part of the journal. Use complete originals for independent replay. The private history reader accepts additive receipt data without advancing a station cursor. Sharing and location controls remain in force.

The prior build put the raw action deep in the detail scroll and a scanner heartbeat could precede a durable write. Address and signal now use a fixed multiline header. The original handset clipping has not been reproduced on hardware. The Android 13 virtual-radio check covered 1080 × 2400 at 420 dpi and font scales 1.0 and 1.35. Synthetic checks covered five persisted markers, an undo, a schema 13 upgrade and a higher-code recovery. No physical movement result is implied.

Run Gradle 8.9 offline in android with :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug. Run python3 tests/e2e/catalog.py and python3 -m unittest discover -s tests/e2e -p test_history_store.py from the root. On a disposable API 33 emulator use tests/e2e/migration.py with the prior debug APK, candidate debug APK and 13, and tests/e2e/period_export.py with the candidate. For physical rollback, close all surveys, verify a new online backup and the owner certificate, then install the signed code 54 build made from RC4.35 with the higher version code. Retain the newer database and archives. Never replace a live database with an older copy.
