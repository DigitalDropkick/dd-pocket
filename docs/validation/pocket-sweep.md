# Pocket Sweep field guide

### Check managed Wi-Fi after native listening

Managed recording pauses while native Wi-Fi owns the adapter. In a powered,
screen-off Sweep, Pocket can move one due Android scan into recovery after
the driver returns to managed mode. Android may transmit ordinary discovery
requests. This is available when the phone started associated and has yet to
reconnect. The handset does not select a network or initiate a directed probe.

Look for **Due Android scan during managed restoration** in the coverage
receipts. Accepted means Android accepted a request. Check the independent
recovery receipt for association and IP, then look for new platform observations.
Results measured during the pause are excluded. Allow at least one managed
minute after each recovered group, including time for the next scan to return.

If the guard stays active, stop and save, verify managed Wi-Fi on the phone,
then check the recovery steps in Pocket. For a continuous route without
native mode changes, leave **Root Wi-Fi beacon listening** off. Keep Classic
off to avoid scheduled BLE interruptions. A powered run can still use battery.

### Check power and sampling

Open **Receiver health → Phone** during a Sweep. A reading older than one minute
is stale. The field service samples about every 30 seconds on its existing tick.
The first sample has no CPU interval. Percentages use the Pocket process and
one CPU core as the denominator. Other processes and firmware use additional power.
Cable state alone cannot show whether the battery is gaining charge.

In the complete ZIP, look for `sweep_health` receipts in `receiver-events.jsonl`.
Each sampling instant belongs to one active recording, preferably BLE. The receipt
includes coarse operating counters for each active Android listener. No device
addresses, location or packet contents are added. A native reservation can include
recovery time. It is not a measure of channel dwell. Missing hardware readings
are omitted. Treat `reported_current_ua` as the Android net battery reading,
subject to the device's sensor calibration and sign convention.

`sweep_audit.py` reports the sample count, gaps, temperature, power and CPU time
in `recording.instrument`. Older ZIPs have zero samples. Check
`recording.first_rollover` for separate Android Wi-Fi and screen-off BLE
evidence. Strict repeat acceptance still requires both recorders. No health
sample can substitute for fresh observations or proof of radio recovery.

### Original files and recovery

On Pocket RC4.41, **Wi-Fi paused · recovery unverified** means the last guard
could not verify the starting connection. Bluetooth and receiver GPS can still
record. Use **Stop and save**, check the connection locally, then use Pocket
**Advanced Wi-Fi → Emergency Wi-Fi restoration**. Wait for a verified receipt
before starting another group. A later reconnection does not change the previous
group's recovery result.

Use **Saved → Coverage and integrity** to check limitations. An original ZIP can
survive a failed recovery. Pocket checks the exact terminal publication receipt
and compares the first session record in the file before attaching it. A missing
or failed publication stays a gap, even if a same-name file exists. Older
receipts might lack this evidence. Keep the first ZIP and digest. A rebuild
that would omit or replace a previous native attachment retains the earlier ZIP.
Use the independent audit below for the nested checksums and frame evidence.

**Saved with gaps** can also mean an owned recorder ended early, its write
counts disagree, Android returned only cached results, or GPS recorded no
fixes. Check each receiver separately. A quiet channel with a verified dwell
differs from a missing measurement window. A zero count cannot prove absence.

Pocket Sweep 0.4.0 code 7 is a second launcher and application ID for the OnePlus 9. Pocket Internal owns the collectors, equipment registry and original databases. Both apps require the same owner signature. The companion uses a read-only provider and a permission-protected activity that handles operator actions on the phone. Going Home, locking the screen or opening another view leaves collection with Pocket’s existing foreground services.

## Collect and inspect

1. Open **Pocket Sweep → Settings**. Pick a location if desired. Choose whether to include root Wi-Fi, optional Classic inquiry, receiver GPS and an attached Meshtastic radio. BLE and managed Wi-Fi are the ordinary recorders. Choose **Set seconds per channel** for root Wi-Fi. Enter a value once and apply it to either band or all channels, then adjust individual channels. Zero skips a channel. Save after reviewing the total.
2. Tap **Start collection**. If root Wi-Fi is selected, review the actual listening plan and tap **Start authorized collection**. On first use allow Pocket’s Nearby devices and precise location permissions. For LoRa attach one supported receiver before starting and approve Android’s USB prompt. If USB access fails, choose **Continue without LoRa**. By default, Pocket records one full pass, then saves automatically. Enable **Settings → Repeat until stopped** for continuous collection. If an earlier native survey was interrupted, Pocket checks its exact recovery receipt and starts compatible receivers while Wi-Fi waits. See [Wi-Fi recovery and scheduling](sweep-recovery.md).
3. **Live** shows one point per recent source/address with a measured RSSI. Inner rings are stronger. The angle organizes points and has no compass meaning. A list includes recent measurements with unavailable RSSI. Tap where points overlap to choose the individual reading. A white outline means an owner-verified equipment association. A LoRa packet names its origin; its RSSI/SNR describe the receiving link, whose final relay may be unknown.
4. Tap a point → **All readings for this transmitter** to browse original observations. **Explain the original fields → Original JSON** shows the saved callback and field definitions. **Readings** supports paging beyond the first screen, source tabs, GPS fixes and receiver events. **Receiver health and coverage** exposes source status, backlog, projection generation and report-folder access.
5. For a home baseline, select a point → **Enroll exact interface** → choose or create your physical asset → verify the evidence and save. Then choose that point → **Add to site baseline** → select Home and review the change. Repeat for each independently verified interface. **Baselines** opens the existing manager, including review and reversal. Site presence, a recurring address and a change in RSSI are separate from verified ownership.
6. After the pass ends, open **Saved → Survey-000001** (or a later number). You can also use **Stop and save** to finish early. Pocket already holds your journal and ZIP. To make a second copy, tap **Export complete ZIP**. Android’s document picker lets you choose the local destination. Sweep reopens it and verifies SHA-256. OnePlus originals stay in protected storage. An interrupted export can be retried. Tap **Coverage and integrity** for the counts, gaps and checksum. If a report folder was unavailable, link it in Pocket Integration, then **Rebuild from originals**.
7. Open **Saved → a survey → View full beacon capture** for the original frame list, information elements and raw bytes. For one address use **Browse readings → Native Wi-Fi → a reading → Analyze BSSID history**. **Journal** shows the complete saved records even when no PCAP survives. [Viewer, recovery copies and limits](sweep-beacons.md).

### When the archive reports a gap

A complete listening interval can have a missing original-file attachment. Check both the saved observations and the original ZIP. Preserve the first export and its digest. Inspect the matching native receipt and the retained Termux files before attempting recovery. A verified local supplement in the viewer stays separate from **Export complete ZIP**. A missing attachment cannot justify marking a channel silent or adding new observations.

Pocket RC4.40 code 61 requires its matching Termux bundle. It writes the native archive to a private temporary file, flushes and closes it, then publishes it without replacing an existing name. Where Android denies hard links, the backend uses the platform atomic rename with the no-replace flag. Missing support, a collision and write errors leave the original destination untouched and the native receipt records a publication failure. No new permission, radio mode, network access or retention option is required.

## Choosing a cycle

A single pass records one plan and closes automatically. Repeat mode offers 20, 40 or 60 minute recording cycles. When a whole native plan needs longer, Pocket displays the effective cycle before starting. The cycle boundary determines how the recorder organizes its files. The channel timer determines how long the receiver listens after each successful tune.

For frequent managed opportunities, select a custom plan with 60 seconds per channel and rotate three channels at a time in Repeat mode. Each successful group reserves a minute for managed Wi-Fi after recovery. After four groups all twelve selected channels should have a timing receipt. A slow recovery can push the remaining groups into the next recording. Look for completed holds, quiet channels, skipped groups and cached results in [Receiver coverage](radio-capture.md).

Keep Classic off for uninterrupted BLE. When explicitly selected, Classic inquiry is active and suspends BLE while it owns Bluetooth. Two minutes is the standard repeat opportunity when free. A guard can defer the inquiry. The optional powered BLE setting requests Android balanced scanning only when the phone is charging and its health allows it. Android determines the actual duty cycle.

## Receiver coverage on the dedicated LE2115

The installed Android 13 package list, read-only driver capabilities and sensor list were checked on December 10. Android API support, a model specification, an APK compilation and an individual successful reading are different levels of evidence.

| Receiver or resource | Available evidence and everyday use | Limits and behavior |
| --- | --- | --- |
| Bluetooth LE | An advertisement gives an address, measurement time, RSSI and sample. A supplied scan record can add local name, service UUIDs/data, manufacturer company codes, advertisement fields, TX power, PHY/SID and a connectable flag. The durable recorder retains public advertisement bytes up to its 1,650-byte limit with a truncation field. | Scan responses and some fields depend on Android/hardware. A company code is a clue. Address rotation and sleeping devices limit per-asset counts. Scanning itself does not pair or open GATT. |
| Bluetooth Classic | Optional inquiry elicits discoverable-device responses. Pocket records the responding address, local time and RSSI if supplied. | Inquiry is active. Pocket checks for PAN, existing discovery and in-use profiles before reserving a 30-second Classic window. A connected or non-discoverable device may stay silent. |
| Local Bluetooth stack | Adapter/discoverability state, existing bonds, available local GATT profile connection records and connection/bond broadcasts. | A saved bond may persist when the accessory is away. These records are visible under **Readings → Phone Bluetooth** without creating radar points. |
| Android Wi-Fi | AP BSSID, advertised SSID if available, RSSI, received frequency, channel width/center frequencies, reported standard and advertised capabilities/security. | Managed Wi-Fi scan requests may use probes. Android throttles scans. Cached results retain their measurement time. This path does not enumerate every associated client. |
| Qualcomm root Wi-Fi | Bounded listening on one selected channel at a time. The normal Sweep slot captures beacons with a BSSID, SSID when present, receiver frequency, timestamp, RSSI and raw file reference. Native archives include channel logs, dwell records, tuning output and recovery when present. | The Wi-Fi chip time-shares managed scans and monitor slots. Twelve validated frequencies: four in 2.4 GHz, eight in 5 GHz. The driver also listed 6 GHz entries; all sixty carried the disabled flag. Native operation on additional channels or bands is unverified. |
| Targeted client listening in Pocket | **Around me → network → Listen on this channel** can attribute observed uplink, probe and association-request metadata to the transmitting interface. Supports bounded primary/eligible 80 MHz selection. AP station snapshots and DHCP/ARP records retain separate provenance. | A client heard transmitting, an AP advertising, and an AP’s reported association are different evidence. A downlink alone cannot establish that the OnePlus heard a client. Payloads are excluded. This targeted operation is separate from the repeating beacon schedule. |
| USB Meshtastic / LoRa | Android-authorized USB connection to the compatible radio. Fresh packets, receiving link RSSI/SNR, path/hop metadata, node IDs, local/cached/MQTT classes, interruption events and GPS correlation when available. | DDM1 supplies this radio. It receives its configured channel/settings. Fresh RF has its own class; cached nodes and MQTT are retained separately. One owner controls the USB interface. |
| GNSS / GPS | Fix time, receiver latitude/longitude, accuracy and applicable optional fix fields; route and time correlation. | Fixes place the OnePlus. Indoors they may be absent or stale. The survey can proceed without a fix. Raw GNSS satellite observables are a separate Android capability and have not been validated or added to Sweep. |
| Cellular modem | Android reports telephony radio-access support. Serving and available neighboring cells and technology-specific metrics such as RSRP, RSRQ or SINR can be exposed by Android subject to permissions, modem, SIM and network. | Pocket can inspect existing registered and neighboring cell counts on request under **Receiver coverage**. No cell identifier is saved. Sweep has no cell collector. This interface cannot inventory nearby subscribers. |
| NFC | The handset advertises NFC reader and card-emulation support. A deliberate tap can read an owned tag’s exposed technology/record, useful as a physical label for enrollment. | Centimeter-scale intentional interaction. No background room inventory. Sweep does not automatically read tags, payments or secure elements. |
| Wi-Fi Direct / Passpoint | The handset advertises both. Existing AP advertisements may expose setup/Wi-Fi Direct clues. Direct peer discovery and negotiated groups have a separate active lifecycle. | Sweep does not initiate peer discovery or join networks. This build did not advertise Wi-Fi Aware, Wi-Fi RTT or UWB. |
| Cameras and motion | Pocket’s existing camera-assisted finder can associate receiver movement with measurements. Android listed accelerometer, gyro, magnetic field, rotation, steps, proximity, ambient light and pressure sensors. | The phone’s heading and movement describe the receiver. The near-screen proximity sensor detects an obstruction at the handset. Neither supplies transmitter bearings or RF distance. ROM feature flags also claim ambient temperature and humidity; the sensor-service list inspected had no corresponding runtime types. |
| Microphone, camera, biometrics | An operator can use cameras for visible-light images and the microphone for acoustic measurements. The phone reports RAW/manual camera capabilities. Fingerprint hardware is used for local user authentication. | Sweep does not automatically make sound or video recordings. These resources cannot establish wireless identity, ownership or an RF bearing. |
| Local Wi-Fi and network records | The handset can report its own AP association, link state and IP provisioning. A dated station list from the owner's AP independently corroborates client association. Imported DHCP leases and ARP entries describe LAN addressing at the original observation time. | An AP's station list is infrastructure evidence. Passive client frames, local association, DHCP and ARP stay distinct. A joinable setup network may advertise clues while its normal client interface remains quiet. |
| Local service advertisements on an authorized LAN | A future operator-enabled DNS-SD collector could surface an advertised printer or media service name, type, host and port when Android permits discovery on that network. | Network service discovery may send queries. Its records describe a logical service and carry no independent RSSI. Guest isolation, sleep and multicast filtering can hide services. An advertised name requires corroboration for asset enrollment. [Android local service discovery](https://developer.android.com/develop/connectivity/wifi/use-nsd) |
| Receiver health | Existing Pocket health views expose phone battery, charging and thermal state. Sessions also record available scanner, USB and writer health. | Health and gaps explain coverage. A healthy receiver can have zero measurements during a dwell. |
| USB host, wired network, PAN and VPN | USB hosts compatible accessories. Wired/PAN/Tailscale interfaces can expose the phone’s own connection or transport; external specialized radios would need their own drivers, power budget and acceptance. | These are not additional RF emitters detected by the OnePlus. Neither Bluetooth tethering nor a laptop nor internet is required for the local native beacon and channel-hold paths. |

Android also defines optional raw GNSS and satellite status callbacks. A separate collector could record satellite identifiers, carrier-to-noise density and timing where the receiver makes them available. The OnePlus location service listed scheduling, MS-based positioning, geofencing, low power mode and satellite blocklist support. The reported list had no raw-measurements flag. Callback delivery still needs handset validation. No built-in general spectrum, Zigbee/Thread or Z-Wave receiver was identified. Additional protocols would require a supported external receiver and a separately validated decoder. [Android raw GNSS](https://developer.android.com/develop/sensors-and-location/sensors/gnss)

Relevant platform references include [Android Wi-Fi scan availability](https://developer.android.com/develop/connectivity/wifi/wifi-scan), [Android BLE scanning](https://developer.android.com/develop/connectivity/bluetooth/ble/find-ble-devices), [Classic discovery](https://developer.android.com/develop/connectivity/bluetooth/find-bluetooth-devices), [cell information](https://developer.android.com/reference/android/telephony/TelephonyManager), [Android sensor types](https://developer.android.com/develop/sensors-and-location/sensors/sensors_overview), [USB host](https://developer.android.com/develop/connectivity/usb/host) and [NFC](https://developer.android.com/develop/connectivity/nfc/nfc).

## Timing, files and verification

Home and Advanced beacon surveys use the original local watchdog, shared radio lock, root status and known starting managed-state checks. Sweep and newly approved regular cycles use the same handset readiness receipt. They can start with Wi-Fi enabled and no association or IP. An original association or IP must be restored if it was present. The handset path does not test internet reachability. Terminal operators may still explicitly request the independent peer workflow. A new root cycle checks after its first 10 seconds of managed observations. Each custom dwell accepts 5–900 seconds with at most 120 minutes of planned total listening. At 180 seconds across twelve channels, listening totals 36 minutes and a whole single pass reserves 43 minutes including setup, other radios and recovery. A repeated whole-plan selection steps up to 60 minutes. Smaller groups have independent recovery budgets.

Each new Sweep owns one app-private folder under `files/sweeps/Survey-NNNNNN`. Session membership uses the existing explicit child-session receipts. The aggregate contains source observations with stable original keys, receiver events including GPS and packet classifications, child sessions, writer health, native receipts and a checksum manifest. Each completed root slot also publishes its allowlisted original files into a private per-slot ZIP in the existing Termux reports folder. Sweep includes it in the survey export through the existing read-only folder grant. Older source records and unavailable measurements keep their original precision and detail. Source gaps are listed explicitly. Reading one window, one interface or an unassigned identity does not imply complete coverage of a room.

## Current hardware and rollback

Use the [device record](../../DEVICE.md) and [current rollback instructions](../ROLLBACK.md). For this release the product commit is `6f95bb9b5ee442ecfbe965eb24973613f6e5dc0f`. Pocket owns the database and radio lock. A phone already running code 59 needs a higher version for a return.

## Historical Sweep 0.1.1 acceptance

These commands describe an earlier pair. Keep them for reproducing the old release. Do not install those builds on a newer phone.

The Acer owner kit is `~/Desktop/DD-Pocket-Sweep-0.1.1-Owner-Kit/`. Run `bash "$HOME/Desktop/DD-Pocket-Sweep-0.1.1-Owner-Kit/sign-sweep-kit.sh"` interactively. Its README contains the install and rollback commands. A prior owner-signed Pocket RC4.29 can be verified and reused. For a clean release rebuild, extract published companion commit `fbb21af1bd6043ba02b2496df66ef3f6cb21476e`, set `DD_POCKET_PRODUCT_COMMIT=0dc4ae8806fa161a865e51bf1836eabf9f0c9084` for the independently versioned recorder, then run Gradle 8.9 with JDK 17 and SDK 35:

```sh
export DD_POCKET_PRODUCT_COMMIT=0dc4ae8806fa161a865e51bf1836eabf9f0c9084
gradle -p android :app:assembleRelease :sweep:assembleRelease
```

1. Sign both APKs with the existing identity, install the in-place Pocket update and its matched Termux tools, and install the companion alongside Pocket. Verify the existing registry and survey counts before and after. Keep an owner-controlled verified backup. The private RF database remains schema 13.
2. At the handset, initially choose two local channels for a brief test. Keep managed Wi-Fi enabled, turn off optional links if desired and start Sweep locally. Check for initial managed observations, then fresh native observations while each slot is running. Check the saved recovery target and measured listening duration against the channel logs.
3. Stop during a subsequent slot. Check partial data, Android Wi-Fi enablement, restored driver, and the original association/IP when present. If recovery cannot be verified, use Pocket’s emergency local restore or Termux `wifiup`; investigate before the next run.
4. Check a longer pass with a screen-off interval and an attached authorized DDM1, then review and independently verify the ZIP. Test against independently recognized equipment; a nearby strong radio alone does not identify its owner.

Review checkpoint, build results and the hardware acceptance status are in [STATUS.md](../../STATUS.md).

## Verify automatic original publication offline

Keep the private Survey ZIP and the digest from its independent saved receipt. On the Acer, run from the Pocket checkout.

```sh
python3 -B tools/pocket_sync/sweep_audit.py "$SWEEP" --sha256 "$DIGEST" --require-native
```

`native_evidence` counts the represented sessions, attachments, accepted journal matches, all PCAP records and verified channel timings. Compare `verified_complete` with `sessions`. Each complete custom group must have matching publication, completion, recovery and full-duration receipts. A saved journal entry must resolve to the original at its exact byte offset. Checks include frequency, radio address, signal, noise and measurement time with one millisecond allowed for timestamp conversion. The PCAP can contain additional rejected frames. Replaying those frames never increases history counts.

Strict mode returns a failure when the group list is empty or any group lacks proof. Keep an interrupted or older recording intact. Drop the strict flag to inspect the partial evidence, preserve any separately recovered originals as a supplement and use a new recording to verify automatic publication. An outer hash cannot authenticate its own source. Verify the independent digest and compare the individual Termux copies first.

The default report exposes aggregate results. To retain the nested ZIP and PCAP digests, add `--native-private "$NEW_FILE"` and use a new path in a private directory. It writes an owner-only JSONL file. Use a separate invocation for `--private` interpretations. There is no import or acknowledgement. Keep temporary storage private and allow space for the largest group plus a temporary SQLite index. The verifier accepts up to 4 GiB per native group, 64 GiB total, 128 members per attachment and 256 KiB per parsed native metadata file. If a limit or a structural check fails, keep the original and inspect a separate working copy.

## Prove a screen-off repeat

For a supervised powered run, choose **Sweep → Settings**, turn off Classic, enable **Repeat until stopped** and select the recording cycle. Save, then start through Sweep. For a custom native plan, check the effective length on the confirmation screen. The initial Pocket recording controls have their own duration. Verify the phone is cool and the independent recovery connection is working before a remotely led run.

Switch the screen off after start. Allow fresh readings in the second cycle. For a mixed run, allow an entire new group to start and finish after the boundary. Stop and save during managed recovery. The Android child recorders roll over under a single owner. Each native group publishes its own original ZIP. The combined Survey ZIP is sealed after Stop and save. Keep independent copies of the digests.

```sh
python3 -B tools/pocket_sync/sweep_audit.py "$SWEEP" --sha256 "$DIGEST" \
    --require-repeat 20 --require-native
```

Choose 20, 40 or 60 to match both the requested and effective cycle. Omit the native flag for an Android-only check. With both flags, a successful result also requires an independently verified native group whose first measured dwell began in cycle two. A group already in progress as the Android cycle changed cannot meet that requirement alone.

The `recording` section describes relative timing, writer health, fresh and cached counts, received seconds, gaps including both edges, and receipt outcomes. The repeat test requires a completed first pair and distinct BLE and managed Wi-Fi children starting near rollover. Each pair needs fresh measured observations in its own interval, including explicit non-interactive BLE callbacks. Four seconds of wall-time tolerance on starts and first closure match the service polling interval. A changed wall clock, missing writer or completion receipt, failed writes, unconfirmed legacy metadata and cached-only delivery can block verification. Recheck saved child rows and power logs before repeating. Preserve partial data.

A pass establishes the first rollover. It cannot prove continuous screen state, uninterrupted listening, the number of broadcasts missed over the air, thermal stability or a GPS fix. Review gaps, field limitations, receiver outcomes and independent power samples separately. The archive and local history remain unchanged.
