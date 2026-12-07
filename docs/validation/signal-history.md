# Signal history and equipment locations

## Daily use

Open **Live → Signal radar**. The top counters describe the enabled radios. The ring position follows received strength. The angle stays with the exact protocol identity. Tap a waterfall lane to highlight its symbol, then tap it again for measurement details and registry controls. **Selected signal details** provides the same action below the list. Earlier markers expire after the receiver's freshness interval and the selected trail. Older traces remain visible for the selected history window. The counter for earlier identities means their most recent measurement aged out.

**Hide my devices** uses a verified asset and an explicit personal relationship or verified-owned site classification. A verified managed asset keeps its registered label. Family and familiar labels remain independent of ownership. Changing and transient describe the shape of the signal at the receiver. Low sample count, address rotation, a moving phone, scan gaps and interference limit the interpretation. Use **Reading the display** for the legend. Scroll either chip row to see more one-touch filters. The identity and protocol filters narrow the plotted rows. The top counters show the enabled radio totals before the identity filter. Use **Home → Locations / Baselines → Select location** to switch the cumulative comparison. Frozen expectation counts identify their selected named reference separately.

## Reviewing a recording

Open **Home → Replay a session**, choose a survey by local time, receiver sources and row count. The whole-survey strip counts every dated journal record in 72 elapsed-time bins. Each receiver has its own logarithmic count scale. Color denotes qualifying measured RF records and gray includes remaining retained records. Tap the strip or **Jump to most active interval** to move the playhead. **Play**, **Pause**, the speed control, the timeline slider and **Rewind 15 s** work across the same local session. The radar and waterfall show dated evidence at the playhead. Tap the highlighted trace again to see its address, local observation time and recorded signal value. **Explain fields** loads the original journal row with searchable field definitions. Today’s registry label is displayed separately from the recorded evidence. Live collection has its own service lifecycle.

The close-up can span 30 s, 1 min, 5 min or 15 min. The vertical position shows mean RSSI, the band shows the measured min–max range, and brighter cells show a higher count of dated records. Gaps have no received sample. The selected time window uses complete three-second bins. The raw journal and full-session strip retain their exact counts. A stored aggregate represents a dated report statistic. Its row count does not establish the number of original transmissions. Registry names describe labels known when replay was opened. LoRa RSSI belongs to the receiving link.

## Equipment that changes places

Open **Home → Equipment map → Choose registered equipment**. Stand beside the asset and **Confirm resting spot**. A room name is sufficient indoors. The latest six confirmed room labels show their time order. Each saved position remains in private history. For a route, start the existing receiver GPS recorder, then press **Start carrying this equipment** while physically carrying it with the phone. End the carried interval when you set it down and confirm the next spot. The display uses at most the latest 300 GPS records in the latest declared interval, bounded to one hour. A fresh Android GPS fix may accompany a named rest. The trail describes the phone during that declared interval. Missing or widely separated fixes leave gaps in the route. Withdraw a mistaken confirmation through **Withdraw latest position**.

## Evidence and capacity

The graphics consume accepted, deduplicated measured observations. The temporary display holds up to 1,024 receiver/source/identity lanes and 32,000 occupied three-second bins across 15 minutes. It expires old samples and discloses capacity trims. Beginning a temporary monitor can backfill the previous five minutes from the existing projection. Durable replay reads the selected recording's full 15-minute history at any playhead. Pausing Live freezes the selected graphics and leaves an active recording under its original owner.

The station key preserves receiver identity alongside source and typed address, including a USB receiver node when provided. Current phone observations share its local receiver designation. A distributed installation would need authenticated station IDs, synchronized-clock uncertainty, explicit per-receiver calibration and independently validated zone geometry before estimating zone transitions. No network receiver or position estimator is installed by this release.

The stored survey check runs the production signal model on the Acer with private input. All public test fixtures use invented local addresses, rooms and receiver coordinates. Platform unit tests cover dense BLE bursts, gaps, frequency of observations, RSSI range, strength patterns, different receivers, privacy-preserving classification, GPS source validation, and rest withdrawal. The Android acceptance fixture exercises real activities with synthetic measurements. Refer to the release handoff for observed test results.

## Owner acceptance

1. Keep one owned advertiser and the OnePlus still for two minutes. Compare trace spread and count. Repeat with several stationary advertisers. Record the location, source and elapsed time.
2. Keep the phone fixed. Carry that advertiser toward it, away, and through once. Inspect the measured rise/fall and record whether other stationary signals also changed. Repeat with the advertiser fixed and the phone moving.
3. Replay the saved session, select a trace, pause, scrub and rotate. Check that an independent ongoing recorder continues across backgrounding. Compare the full session total with the saved survey.
4. With GPS recording available, confirm two named resting spots for an owned asset, carry the equipment and phone together, and inspect the actual fix count, times and accuracy. Mark missing indoor fixes as missing.
5. Measure battery change, thermal state, memory and writer backlog over matched graphics-on and screen-off recording intervals. External USB power changes the experiment. A long emulator run cannot establish handset battery impact.

Rollback preserves schema 13. Code 30 readers ignore the additive equipment position receipts. Keep the signed code 30 APK and verified private backup. After an installed code 31 update, use an owner-signed compatible recovery build with a version code above 31. Retain every later recording. The verified code 30 backup and retained owner-signed artifacts are the rollback checkpoint.


## December 7 validation

The Acer processed 186,869 qualifying dated RSSI records across 66 sessions from a local owner export. A separate Python sliding-window calculation checked the total measurement and lane counts at 471 historical playheads, grouping records by receiver, source, exact identity and aggregate status. Across these overlapping windows 1,613,152 row memberships reconciled to the production Java projection. The original comparison exposed 52 excess rows in a partially overlapping boundary bin. The corrected display includes only bins whose first sample is inside the selected interval. A regression pins that case. Zero display-lane evictions occurred in the sampled replay windows. Mean projection time on the Acer JVM was 3.79 ms in the first pass and 6.13 ms in the final pass during concurrent Android builds. This measures the model alone, excluding journal I/O, Android layout and battery usage.

A mixed-receiver regression feeds 30 minutes of virtual time at ten BLE records per second, a Wi-Fi record every 30 seconds and one mesh packet every two minutes. The final 15-minute view retained three lanes and exactly 8,971 BLE, 30 Wi-Fi and eight mesh measurements under the documented bin rule. The first partial BLE bin is excluded. The original journals are independent of this projection.

The API 33 emulator passed tap-to-highlight and tap-again inspection, verified personal filtering, radar trail and waterfall window switches, rotation, background return, whole-survey peak seek, playback, rewind, scrubbing, field explanations and unchanged stored row counts. Equipment-map checks passed for two named stops, a cold readback, a withdrawal and two dated GPS fixture records in an explicitly co-carried interval. These fixtures contain synthetic identifiers and coordinates.

On the signed RC4.23 OnePlus, a two-source historical recording displayed 210 dated records and 205 measured RF rows, independently confirmed in SQLite. Peak navigation showed eight RSSI symbols. Returning Home retained the original journal total. Handset glance readability, controlled moving-accessory and co-carriage trials, and sustained power measurements remain open. [Handset receipt](../../DEVICE.md) [Underlying Bluetooth measurement limits](https://www.bluetooth.com/bluetooth-le-primer/)
