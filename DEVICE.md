# OnePlus 9 device record

## December 21 · station receipts

Both Android 13 handsets accepted the owner-signed 69/12 pair. The private station
verified 23 archives per receiver at the evening checkpoint. Each receiver retained
BLE and Wi-Fi measurements. An earlier OnePlus thermal stop required a manual restart.
A valid archive confirms saved coverage only through its last measured sample.
See the [station validation](docs/validation/managed-station.md).

## December 21 · Android 13 paired control

Both handsets accepted the same locally signed 67/10 pair. The OnePlus still uses the
matching native backend. The stock Motorola has no root requirement. During the
OnePlus managed control both writers retained every submitted row. Measured battery
temperature was 32.6–35.0°C and no thermal warning was reported. These are short
observations under external power. They do not establish overnight stability.

## Powered control on the existing signed app

A supervised 20-minute repeat with low power BLE and Android Wi-Fi, GPS, Classic, USB radio and native holds disabled, renewed both collectors. Both sides contained fresh rows. The ZIP matched its independent device digest. Android reported no thermal warning and the highest battery reading was 34.1 °C. Callback clock inconsistencies remain on the installed build. This control used a manual stop. It cannot validate the new clock, a timed stop, or native recovery.

## December 20 · environmental measurement reference

Verified on the LE2115 running Android 13. Pocket code 63, Sweep code 7 and the code 63 Termux fingerprint matched the earlier signed readbacks. The receiver was idle during inventory and backup. The standard managed-mode channel survey returned no busy-time rows. Monitor reception is established on two bands, while direct 6 GHz reception, controller losses, direction and CSI remain unknown. Motion sensors were enumerated, with delivery during Doze and incremental power still unmeasured.

The prior powered managed repeat had GPS enabled and requested balanced BLE twice. Both cycles produced fresh Android Wi-Fi and BLE, including noninteractive BLE callbacks. The earlier mixed repeat had working BLE rollover and failed managed recovery. See [environment evidence](docs/validation/environment-evidence.md) for scope, comparison rules and hardware acceptance.

## December 19 · mixed run and archive publication

Run with Pocket 59 and Sweep 7, powered and interactive. Twelve requested 60-second holds completed in 60.003–60.200 seconds each. The archive matched all 19,324 saved records, including 12,873 native beacons and 6,322 BLE measurements. Managed Wi-Fi returned 79 fresh and 34 cached readings. GPS had an active request and no fix. The original ZIP was missing. The private supplementary copy recovered 12 PCAPs. All 12,873 accepted offsets, times, signals, frequencies and BSSIDs matched. The receiver marked 2,306 other frames as having bad checksums. No observation was added by replay.

On this Android 13 target Python lacked the link API and coreutils received permission denied even inside a private disposable directory. In an isolated test the revised publisher created a private synthetic archive, verified its contents and refused a conflicting write. This does not establish end-to-end recording with the replacement backend. The existing signed build and prior sealed archives remain the evidence for this run.

## December 19 · LE2115, Android 13

The initial owner-signed pair was Pocket RC4.37 code 55 and Sweep 0.3.0 code 5. The code 57 and 7 pair passed signed readback, upgrade and preservation checks. Matched BLE recording revealed one result could reach the two Android subscriptions with slightly different measurement timestamps. Updated Pocket to RC4.39 code 59 with the same signing identity. Sweep remains at 7. Both original install dates, 27 table counts, the installation, export profiles, sync state, reviewed equipment and site references matched the pre-update checks. Consistent backups, private replay and signed rollback files remain outside Git.

The app still uses schema 13. The installed Termux source fingerprint is `6600671d819fab655d33a3316f7d3ec3673e26d19347f9f17263461c31ceb9ab`. The [recovery procedure](docs/ROLLBACK.md) preserves the current journal. Android registration and callback metrics establish limited coverage. Reference equipment and controlled tests are needed to assess physical detection.

## December 17 · Pocket 51 and Sweep 5 on LE2115

Owner-signed RC4.35 and the matched Termux monitor are installed. The updated publisher verified all 12 retained files in isolation and passed simulated end-of-session publication on the phone. The three saved ZIPs and all 1,639,861 prior rows across 26 tables matched after the update. A new live survey has yet to exercise automatic attachment.


Updated Sweep in place after the pass saved. The owner-signed APK matched readback. Verified 42,210 broadcast beacons in the newest ZIP and 24,299 in a separate recovered copy. The first survey has a journal only. All three original ZIP hashes matched after browsing. [Viewer checks and limitations](docs/validation/sweep-beacons.md)

## December 17 · RC4.34 Sweep recovery

Reproduced the stale Start Collection error through Sweep 4 on the LE2115 with Pocket 47. USB debugging provided local access. Owner-signed Pocket 49 retained the original install date, schema 13, 1,550,293 rows across 26 application tables and both prior survey ZIP digests. Start now reaches authorization. The exact interrupted session returned verified restoration and cleared the saved reservation. Canceled before collection. Handset preflight passed with no guard. [Evidence and limits](docs/validation/sweep-recovery.md).

## December 17 · RC4.33 and DDM1 enrollment

On code 45, the OnePlus presented Android's USB chooser. The owner chose Always for DD Pocket Internal. Android granted the current USB device and launched LoRa survey. A manual GPS-off setup run verified DDM1, processed 73 frames, recorded a USB reply and stopped by operator request at 18 seconds. No RF packets arrived in that short run. The app stored the verified profile. The earlier Termux session contributed all 13 packet records to Android's observation ledger.

The same USB bus address appeared again after power changes. Code 47 corrects the address reuse logic. Following the owner's private signature, the candidate, transfer and installed APK matched at SHA-256 `14bf58678e3e6979491076d3c2a22ecd8d735a27ae8bdcfdf94b644227ee4a3f`. SQLite integrity and the separate file backup passed before updating. Install time, profile, USB handler, backend and schema 13 were preserved. After installation every prior value matched across 26 tables and 1,523,856 rows, including 718,870 observations.

With the OnePlus on power and the radio disconnected, the owner attached DDM1 after charging. Android reused the previous USB address. Pocket automatically started a standalone 600-second survey with GPS off. The live journal reported the correct receiver, one segment, six local heartbeats and six observed status responses, no USB timeouts and no USB interruptions. The setup test was explicitly stopped and saved after 236 seconds. Android never reported a mid-survey detach during this test. Recovery after an actual cable pull and the silent-link timeout still need handset acceptance.

## December 17 · Owner-signed RC4.32 installed

Pocket 0.6.0-rc4.32 (45) installed over 44 with the same application ID, certificate and original installation time. Source `3f87204dfdba62eaac8f61dec8cf9034f1ed87bc`. The signed APK SHA-256 `628af35b45fa3ec253f351f9d20222263c0b83e44db9200cb83950457a6f77a0` matched the verified input, staged file and installed readback. Sweep code 4 and the Termux backend remain unchanged.

Both collectors were idle. The phone verified its SQLite online backup and private files and preferences archive. After installation, all 1,523,814 existing rows matched field for field across 26 tables, including 718,857 observations. Schema 13 is unchanged. Android registered Pocket as a USB handler. Meshtastic was the existing USB default. Clearing that preference left the Meshtastic app-link settings unchanged. The cold Pocket launch reached Field surveys.

## December 17 · Physical DDM1 and Termux

OnePlus 9 LE2115, installed Pocket RC4.31 (44), Sweep 0.2.1 (4). The attached DDM1 with firmware 2.7.26.54e0d8d enumerated as 239a:8029. After temporarily enabling Serial Console and granting Termux USB access, the existing Pocket Termux recorder ran one 600-second LoRa survey with GPS off. It verified the receiver 1.42 seconds into the 600.19-second window. One segment, two fresh RF events, eleven local packets, three status frames, two client heartbeats, zero USB or decode errors. The final receipt was complete. All 16 event records, the summary and link counters agreed with the on-phone JSONL export. The Meshtastic Security screen showed Serial Console off after saving the original setting again.

This established physical reception through Termux. Native Android acceptance is a separate test. [Procedure](docs/validation/lora-survey-start.md)

## December 11 · Owner-signed RC4.31 on the OnePlus 9

The LE2115 was idle and back on managed Wi-Fi after the owner's preceding survey. The update used the existing Termux installation workflow over a verified USB tether. Pocket RC4.31 code 44 and Sweep 0.2.1 code 4 both retained their original installation dates. The installed APKs matched the owner-signed files byte for byte. Pocket SHA-256 was `0f640f3e0171cbc99bf44b1d0e81602aa137f960d3273723b48cb21dd33fdc99`. Sweep SHA-256 was `465c9f09bdbaabf568023c9b0264ae7b7d89155ffd5011c6c41ae2f93edd0a0a`. The version-matched Termux backend reported `bf8dc93dd188d81f2db373604a6d9489381450b0885881f7cf5ac4915a21f2bb`.

Before installation a private, on-device SQLite online backup passed integrity checks. Pocket's private files and preferences archive matched a second read. Sweep had no files in those backup categories. Before opening the new applications, all 1,422,441 prior rows in 26 application tables matched the backup by key and field, including 676,068 observations. The schema stayed at 13.

An eight-channel 5 GHz sweep and a cancelled targeted hold both produced original beacon PCAPs. Pocket displayed native measurements during the sweep, reopened the AP's cumulative history and displayed a real saved frame. After a cold restart, the inspector reopened and every one of the 1,009 new Android observation rows matched its previous contents. Managed Wi-Fi, association and IP recovered after each run. The original recovery peer configuration was restored byte for byte, and the local gateway answered over managed Wi-Fi. The owner has the screen. [Measurements and physical test limits](docs/validation/passive-bssid-evidence.md#handset-acceptance)

## December 10 · RC4.30 installed and LoRa quick start exercised

An idle preflight found zero open field or receiver recordings and no active native guard. A new SQLite online backup passed integrity checks on the OnePlus. Its private files and preferences archive matched a second read. Pocket RC4.30 code 43 and Sweep 0.2.0 code 3 matched the owner’s signing identity and reviewed unsigned contents. Their installed APK digests matched the signed files (`96e8433d03af87967d51c4da82f4b1d9b37bb05bedcd9f38a3f321b869f31f5c` and `efd844eb0067a8a190fc0eae956f0744a7aa186e732dd744e93022f290ba545f` respectively). Both original installation times, schema 13 and matching backend were verified. Before opening the UI, all 26 table counts matched the backup. A second comparison matched every original row by key and every field against the verified backup. All 1,290,157 original rows matched, including 610,851 observations. SQLite integrity passed.

Through the companion launcher the operator control opened the real Pocket survey on the LE2115. It showed the two-minute wait and Android’s empty external-device list. **Recheck USB** queried the current list, and **Cancel USB request** ended the wait with zero new or open receiver runs. The physical receiver has yet to appear for the new build. The owner has the screen.

## December 10 · DDM1 attachment diagnosis

The LE2115 was running owner-signed Pocket RC4.29 code 42. During two owner-confirmed attachments the phone reported host/source and USB data enabled. The only enumerated kernel USB device was the dummy root hub. Android recorded no new USB attachment during either attempt. Four earlier attachments recorded DDM1’s exact `239a:8029` descriptor. No receiver survey was open at the first diagnostic check. The owner reports no exposed OTG settings switch. The observations isolate the failing stage to USB enumeration on these checks. The underlying hardware or controller cause and reception during the trip are undetermined. The RC4.30 hardware permission, reconnect and RF acceptance are still pending. [LoRa checklist](docs/validation/lora-survey-start.md)

## December 10 · owner-signed Sweep installed

The LE2115 updated in place from Pocket code 40 to **0.6.0-rc4.29 (42)** and installed **Pocket Sweep 0.1.1 (2)** alongside it. Both installed APK hashes matched the verified owner-signed files. The ordinary Termux installer verified 28 current tools and retained all 27 old executables with their prior fingerprint. Android retained the original Pocket install time, the companion signature permission and the persisted read-only report-folder grant.

An earlier native survey had timed out waiting for association and a global IP. Its guard correctly blocked another survey. During this install the driver was managed, the prior watchdog had exited, and both association and IP had returned. The installed `wifiup` produced a new successful receipt and cleared the guard. The historical failed receipt retained its original hash. The new backend's handset preflight verified all four recovery stages and local watchdog prerequisites. This check did not enter monitor mode or verify an internet endpoint.

Before the update the SQLite online backup passed integrity checking, and the protected files and preferences archive matched a second read. After the update, an independent comparison against the backup matched every original value and key in all 26 application tables, including 610,851 observation rows. All 1,288,871 original rows matched. The launcher resolved successfully on the installed phone and the companion signature permission was granted. A local, read-only check of the installed provider returned 41 timestamped original records in its first page for each of BLE, Classic, managed Wi-Fi, native Wi-Fi and LoRa. Only aggregate counts left the phone. The system-level readback verifies the source journal path. The operator-present visible screen check and a newly recorded native dwell, cancellation and export remain distinct acceptance cases.

## December 10 · hardware capability check for Sweep

The actual LE2115 reported Pocket Internal 0.6.0-rc4.28.3 code 40, backend `f330ff2f631e02d42248522dda66e82d8f123c2cf79ffecdd827745fa57a9b2b`, driver mode 0 and available local handset restoration. The last phone-only dual-15 receipt recorded a successful 180-second **planned** survey and restored driver, Wi-Fi enablement, association and IP. A separate prior cycle recorded a native slot that had not started before stop. No radio state was changed for this inspection. Read-only PHY enumeration reported 11 enabled/3 disabled entries at 2.4 GHz, 24/4 at 5 GHz and 0/60 at 6 GHz. Enabled entries are driver capabilities, not proof of capture or authorization on every channel. PackageManager reported BLE, Classic, NFC, Wi-Fi Direct/Passpoint, telephony, GPS and USB host; no Aware, RTT or UWB feature was advertised. The new release awaits owner-signed physical tests. [Receiver details](docs/validation/pocket-sweep.md)

## December 10 · RC4.28.3 installed on the OnePlus

The LE2115 received the owner-signed code 40 APK in place over code 39. Its installed SHA-256 is `7fffff30e769b43d59b4c01307cf499bd3d553f5ef496f365e7b95bfb3f1b783`. The certificate and reviewed unsigned contents matched. Android retained the original installation time. The production Termux prefix matched fingerprint `f330ff2f631e02d42248522dda66e82d8f123c2cf79ffecdd827745fa57a9b2b` and all 27 original executables matched the retained code 39 fingerprint.

The handset was idle before installation. A private SQLite online backup passed integrity checking and matched all 26 live table counts at schema 13. Private files and preferences were separately archived and hash-checked on the handset. After the update, SQLite integrity passed. Every original field matched across 1,251,392 rows, including 592,549 observations. The installed handset preflight returned ready. It verified root, capture and restore tools, managed driver mode, Android Wi-Fi, association and an IP address. The previous recovery guard was clear. The first owner-started Home quick sweep subsequently completed on code 40. A read-only check found 25 valid beacons at 2412 MHz and 282 at 5200 MHz, totaling 307. The recovery receipt verified the requested connected target, managed driver, Android Wi-Fi, association and IP. Internet connectivity was unmeasured. Another read-only check confirmed driver mode 0. The ten seconds recorded in this legacy receipt are the requested budget. Custom per-channel timing and a supervised physical cancellation are open on code 41. [Physical steps](PLANS.md) · [Recovery checkpoint](docs/ROLLBACK.md)

## December 10 · pre-update handset-only beacon preflight on the LE2115

On installed code 39, the signed app reported a matched backend, root access, connected managed Wi-Fi and an unusable saved Bluetooth recovery link. The new code 40 backend from product `273e7ec` was then staged in a separate private Termux prefix. Its read-only `inspect handset` returned ready with the real root, restore tools, managed driver, Android Wi-Fi, association and IP. The production prefix still matched code 39 afterward. Driver mode remained 0. This was a physical readiness check. On-air collection, cancellation and restoration from the signed code 40 Home screen remain open.

## December 10 · RC4.28.2 installed on the OnePlus

Android updated the idle LE2115 from code 38 to owner-signed 0.6.0-rc4.28.2, code 39, and retained its original installation time. The installed APK matched the Acer file, SHA-256 `f84410b41e5a4a3391e06aecff5cbf42e5afd30710acbd0ec8156324595a8172`. The certificate matched the prior installed build. The normal Termux installer retained all 27 previous tools and the installed backend matched the new APK’s expected fingerprint.

Before installation, the SQLite online backup passed integrity verification and the phone retained a checksum-verified archive of private files and preferences. After installation, SQLite integrity and schema 13 passed. An independent field-by-field comparison found all 1,251,392 original rows across 26 tables, including 592,549 observations.

Advanced Wi-Fi received fresh version-match and readiness replies from Termux on the OnePlus. Root, the restore tool, managed driver mode, Android Wi-Fi enablement, association and IP provisioning passed. The saved Bluetooth recovery peer did not answer and the phone reported no wired alternate IPv4 address. Preflight kept monitor entry blocked. The long dual-band sweep, single-channel hold and recurring slot still need a supervised run and timed restoration on code 39. Earlier supervised holds verified the Acer USB tether as an independent recovery path. [Wired measurements](docs/validation/wifi-roles.md) · [Next field checks](PLANS.md)

## December 10 · RC4.28.1 installed on the OnePlus

Android installed code 38 over code 36 with the existing signer and retained the original installation time. The signed SHA-256 is `c1b2df463d935341ede5a99ce3dcf9a5e0d57a1129f70bea916d8d61ac85dbaf`. A consistent private SQLite backup passed verification before the update. An indexed field-by-field comparison of 24 protected tables found every original row, including 575,355 RF observations. Schema 13 was preserved.

With DDM1 attached, one Home start and the operator’s Android Allow opened the radio. Home Stop and save sealed 38 packet receipts, 24 receiver fixes and one verified USB segment. Three fresh receptions, 25 historical, eight local and two MQTT events reconciled to the original packet journal. The station history showed 24 fixes and three fresh reception markers. After the owner enabled automatic local export, a second two-minute recording sealed and exported without tapping Export. The timer verified it on ser3d, with 22 handset fixes and zero fresh RF markers. The physical radio test recorded metadata only. [Acceptance and outstanding Wi-Fi tests](docs/validation/home-history.md)

## December 10 · RC4.27 installed; canonical Home checkpoint

Owner-signed code 36 replaced code 34 in place. Android kept the original installation timestamp. The private online SQLite backup passed integrity and an indexed readback of 24 tables found zero missing originals, including 575,355 observations. The 27 installed backend files matched the candidate. Android imported 16 AP station pairs and showed the reviewed Acer station entry in its directly heard client detail. Signed APK SHA-256 `296d973afab101847cd1ac84a334a5c2bf4334f0d455235f066d80e575986614`.

## December 9 · Wi-Fi channel-hold field acceptance

OnePlus SSH and the independent Acer USB tether were verified. The installed build was RC4.25 code 34. A separate normal-user backend test at 80 MHz received the owned AP and Acer as distinct transmitters. Complete and cancelled records reopened and their exports verified. Managed mode, association, IP and gateway recovered. The original PAN setting was restored. A physical AP station entry and signed RC4.27 screen acceptance remain outstanding. [Measurements](docs/validation/wifi-roles.md)

## December 7 · RC4.26 physical preflight

The Acer enumerated the OnePlus on USB. Its tether interface was available, while ADB listed only the disposable emulators. The last known wireless debugging endpoint and the known USB and LAN Termux endpoints rejected connections. The registered tailnet peer showed offline at that check. The last independently verified handset release was RC4.25 code 34. The six-stage experiment has no physical measurements from this preflight. Record the signed digest, private checkpoint and original installation timestamp when handset access returns. [Guided test](docs/validation/guided-home.md)

## December 7 · owner-signed RC4.25 installed

The LE2115 updated in place from 0.6.0-rc4.24.1 code 33 to 0.6.0-rc4.25 code 34. The signed payload matched the reviewed unsigned APK and the old and new packages verified against the same installed certificate. The handset SHA-256 matched the signed Acer APK, `ad3af2327f7b7a5ee480c43dd96eef92103d04916ebcf19449bcb752d021a0f1`. The original Android installation timestamp was preserved.

The OnePlus was charging at 54% with no open recording, Pocket receiver service or busy radio guard. The driver was in managed mode. A protected SQLite online backup and an archive of app-private files and preferences were verified before installation. All 24 table counts matched afterward. Independent row comparisons found every checkpointed original in the main database, including 224,456 observations, 36 assets, 59 assigned identities and 37 snapshots. SQLite integrity and schema 13 passed. The post-installation preferences and saved files matched the private backup hash before opening the new UI.

On the unlocked handset, **Home → Start collection cycle → Select all interfaces** displayed the USB availability result. Cancel returned to Home with zero open Android or USB recordings, managed Wi-Fi and free recovery locks. The test ended at configuration. A timed run with measured coverage from each receiver and a native restoration receipt remains open.

The Android document picker opened the reviewed December 7 file. Pocket previewed ten new entries. After import the candidate filter showed five. A force-stop of idle Pocket followed by a launcher restart showed all ten. Independent readback matched the entire saved context to the reviewed input, including five owner statements, two high-confidence candidates and three tentative candidates. The 224,456 observations remained present. Comparisons in both directions found zero row differences against the pre-update backup for assets, identity assignments, familiarity, site references and site expectations. The screen was returned to Home.

## December 7 · RC4.25 preparation

The OnePlus reported RC4.24.1 code 33 at the time of this review. A scoped read of its retained journal corroborated three fresh and one cached managed Wi-Fi record for the two owner-nominated hotspot candidates. The other three candidate addresses had a combined 1,587 BLE advertisements and four separately classified Classic responses. One already had a probable registry association. The operator supplied the date and site, with no exact start or stop time. Counts describe records for the five nominated addresses and cannot establish ownership.

The private handset import document contains five owner statements and five hypotheses. Its SHA-256 matched the Acer copy on readback from the phone's Downloads folder. The signed installation and subsequent on-device review, import and restart are recorded above. The private document and original observations remain outside Git. [Procedure](docs/validation/operator-context.md)

## December 7 · signed RC4.24.1 installation and saved recovery link

Android Package Manager updated the OnePlus in place to `0.6.0-rc4.24.1`, code 33. The installed APK matched the verified owner-signed file, SHA-256 `de607d1c653ac70cd4fd9541145a989c8b6ceb873cc8a0e00f7ab2a7e7f37d0b`. The original installation time and signing certificate matched. Before installation the app saved the supervised cycle, the driver reported managed mode and the independent capture locks were free. A protected SQLite online backup passed integrity checking. After installation all 24 table counts matched, including 224,456 observations, 36 assets, 59 equipment identities and 35 snapshots. Independent set comparisons across 11 tables found every original row. SQLite reopened at schema 13.

The owner authorized changing the Home footprint from 15 m to 25 m around its existing centre. Private readback verified that the centre and its uncertainty were unchanged. At 25 m the previous signed build passed its location gate and retried an unavailable alternate IPv4 link five times. On code 33 the operator-facing saved-link action also reported an unverified connection while the alternate link lacked IPv4. The version-matched backend independently confirmed that the peer had not replied. It also confirmed available restoration tools, managed Wi-Fi association and IP provisioning. [Cycle field evidence](docs/validation/nearby-rounds.md)

On this signed build the Device ID screen showed 28 current radio identities at one moment. Through **Find enrolled equipment**, an enrolled BLE identity opened with zero recent samples and displayed **Insufficient evidence**. An independently enrolled, currently broadcasting access point opened in the same Finder with a real Android Wi-Fi RSSI and one recent scan sample. The handset stayed stationary for these checks. Stronger/weaker accuracy and time to find an asset still require a controlled walk. [Finder field evidence](docs/validation/device-finder.md)

## December 7 · native cycle skip on the OnePlus

The installed owner-signed RC4.23, code 31, had an active continuous ten-minute run with both guarded root Wi-Fi and receiver GPS selected. The persisted slot was already marked consumed, the recorded reason was an unconfirmed receiver position, and the Qualcomm driver was in managed mode 0. The newest nonmock GPS fix was less than a second old. Its reported uncertainty plus the stored centre uncertainty exceeded the selected radius even at the centre. The operator independently confirmed the phone was stationary at Home. The device was inspected read-only during its active recording. See the signed update receipt below. [Cycle regression and acceptance](docs/validation/nearby-rounds.md)

## December 7 · owner-signed RC4.24 update

The existing recording stopped through its app-owned save action and sealed two Android radio sessions and one receiver session. The driver reported managed mode and both independent locks were free. A protected on-phone SQLite online backup passed integrity and 24 table-count checks before installation. Android Package Manager updated the existing package to code 32 in place, with its original installation time and its owner certificate. The installed APK matched the desktop signed digest `d4e5793549410341bc866665b500a418508f5cb9d72cbd47872e0eb2090e757a`. All 24 table counts matched, including 222,092 observations, 36 assets, 59 registry identities and 35 snapshots. An independent set comparison verified every pre-update row in 11 measurement, recording, registry and reference tables. The reopened database passed integrity at schema 13. A supervised Home → Device ID visit displayed changing counts of 28 and 39 current radio identities on the OnePlus. These counts are distinct observable identities, without a claim about the number of physical devices nearby.

## December 7 · owner-signed RC4.23 and physical replay

The LE2115 now runs `0.6.0-rc4.23`, code 31, signed SHA-256 `265a310e610049246771d24de6ef31a0449face222edc38acf2c0c7c310999f8`. Public signer and APK-entry verification passed before transfer. Package Manager performed an in-place update using the existing verified Termux installer. The installed APK hash and original installation time matched. The version-matched backend reported source ID `df3ef70d0e31ec35fc21e6c8dace4735afe7f5bdc7de24e07efddf12216b8874`.

The BLE and managed Wi-Fi recordings closed through the recorder's save path. The receiver service then released its resources. All radio locks were free, managed mode was 0 and no recovery guard was active. A private on-phone online backup passed SQLite integrity checking before installation. Afterward 24 table counts matched, including 206,655 observations, 35 assets, 54 identities, four original references and 32 snapshots. An independent SQL comparison found every original row present in 11 measurement, registry, survey, site and snapshot tables. The reopened application database passed integrity checking at schema 13.

On the physical handset, **Home → Replay a session** opened an existing two-source recording. Its 210 dated records and 205 measured RF rows agreed with an independent database query. **Jump to most active interval** showed eight RSSI symbols. Replay left the journal at 206,655 rows. The screen returned to Home with both recordings saved and stopped. Controlled motion, carried-equipment mapping and power acceptance on code 31 remain open. [Field checks](docs/validation/signal-history.md)

## December 7 · RC4.22.3 handset acceptance

The signed in-place installation retained the original installation time and all fifteen checked table counts, including 194,953 observations, 35 assets and 54 typed identities. The SQLite online backup passed integrity checking before installation. After site grouping, independent SQL EXCEPT queries against that backup found zero missing or altered original observation, asset, typed identity, reference, expectation or legacy survey-link rows. Schema 13 and a full integrity check passed. Normal Wi-Fi driver mode was 0. The group picker showed just Home and Car. The four original references remain individually accessible. The saved Home footprint retains its 15 m radius. The operator enabled matching for future recordings. Readback found 104 catalog assignments to Home and one legacy Car survey. Two field sessions and a receiver were active at the last independent read. Cold restart and reboot on this installation are pending to preserve that collection.

## December 7 · signed code 27 Home assignments before consolidation

A read-only physical check found four trusted references across three original site labels. Two references were already filed under Home. The operator confirmed the Acceptance reference also belongs to Home. Its four expectation entries had no linked survey or saved visit. Car has a separate reference and one legacy link to 39 LoRa observation rows. The independent location-revision read found 99 distinct catalog items explicitly assigned to Home in four operator edits. These are survey and snapshot items and cannot be interpreted as 99 measuring sessions. One saved Home receiver footprint was present. The owner identified the active instrument and bedroom session as Home. Protected measurement journals continue to grow during collection. This checkpoint precedes code 30 installation.

## December 7 · RC4.22 installed and Home catalog opened

The physical LE2115 accepted the owner-signed update from code 26 to 27. Package Manager reported `0.6.0-rc4.22`. The original installation time and signing certificate matched. The installed APK and owner-signed file both hashed to `baf5d21cc9542f04612201fb80a915b786a04024eabbed0f3d164a6b5a3cd5af`. Before installation there was no open durable recorder or pending recovery. Wi-Fi reported managed mode. The private SQLite online backup passed a full integrity check. Fifteen table counts matched across installation, including 187,722 observations, 35 assets, 54 typed identities, four site references and 31 expectations. The handset had 26 snapshots and 503 memberships at this checkpoint. Schema version was 13 on both builds.

From the normal launcher, **Home → Locations / Baselines** opened the existing Home location. **Baseline integrity** reported zero assigned and zero contributing surveys, consistent with SQLite. **Add existing surveys to baseline** showed 99 available historical items and zero selected. Returning to the location dashboard restored the review button. Opening the workspace indexed 11 retained reports. A second database comparison found every original observation and receipt intact and identical, as well as every saved asset, typed identity, legacy survey association, site reference and expectation. SQLite quick_check returned ok. No production site assignment was made. The first reviewed Home assignment and its readback after handset reboot remain open. [Instructions and coverage](docs/validation/cumulative-locations.md)

## December 7 · signed code 26 registry verified

With the owner's permission, the installed OnePlus exported its private registry using Android's local document picker. With no Pocket recording service running, Pocket was force-stopped and reopened. Independent local SQLite readback matched all 35 asset names and all 54 typed identity records in the exported JSON, including confidence, hostname and supporting evidence. The original export remains in Downloads/DD-Pocket-Inventory. This closes the previously pending RC4.21.1 export and cold-readback check. It does not validate code 27 on the handset.

The original analysis export was read privately and its manifest verified. It contains 187,722 observations and 2,818 session events. No owner site associations were edited. Camera use and supervised radio-cycle recovery on code 27 remain pending. [Cumulative validation](docs/validation/cumulative-locations.md)

## December 7 UTC · OnePlus to station verification

The physical OnePlus still reported RC4.21.1, code 26. Through its existing authorized SSH path, ser3d read a real outbox archive and verified the original bytes and internal SHA-256. The OnePlus itself retrieved the private field page, both sources and historical packet details. Two existing handset recordings were delivering fresh BLE and managed Wi-Fi rows during the test. The ordinary Termux shortcuts are `pocket-field` and `pocket-sync-status`. Browser interaction and screenshots were exercised on the Acer in a mobile viewport. [Hardware and browser checks](docs/validation/pocket-station.md)

## December 6 · RC4.21.1 installed

The Acer transferred the owner-signed APK through authenticated Termux SSH. Before installation, the OnePlus LE2115 had no active DD Pocket service or pending radio recovery. The on-device installer matched the repository copy. Android Package Manager performed an in-place update from code 25 to code 26 and retained the original installation time. Independent readback of the installed base APK matched SHA-256 `73ff750419e1c99fbe676c9dcb97ea27c12ff76ce2f64cc674bcf5518f3a539d`. The backend reported the expected v1 fingerprint. The application still uses schema 13. The new install check covered package identity and integrity. Registry export and cold readback on code 26 remain open.

## December 6 · code 25 handset identification review

USB ADB and the operator-supplied managed Wi-Fi debugging endpoint reached the OnePlus 9 LE2115. The installed application matched the previously verified owner-signed code 25 artifact. A canonical inventory and a separately named evidence-only preview were independently read back through ADB and opened through Android DocumentsUI. The original had 37 unchecked rows. The refreshed preview reached a confirmation for zero assignments. The signed app exported an identical 35-asset, 54-identity registry before and after cold launch. Only a scoped personal subset was included in the private analysis.

The combined radar rendered 12 managed Wi-Fi and one Bluetooth identity in one generation. Aged Wi-Fi results were later labeled stale. The physical registry filter distinguished verified signals. With a bounded BLE recording active, the code 25 site comparison displayed 12 current identities as new to saved visits, with no previously seen identity. The old app compared the explicit local profile; the imported site label and available receiver history need separate interpretation. The authorized mobile radio's Bluetooth bond matched its typed registry entry. Termux reported available root and restoration tools, managed driver, enabled Wi-Fi, association and global address. The alternate path lacked a verified recovery peer. Native capture remained gated. December's saved mesh receptions include receiver fixes. A controlled new transmission, USB+GPS session and sustained combined capture still require operator-present testing.

## RC4.21 evidence boundary

The physical OnePlus contributed a non-root Termux hardware and current association read, plus a selected, checksum-verified projection of its owner exports. The Android application sandbox masked the phone's own Wi-Fi MAC in this session. Existing infrastructure and owner records were kept with their own sources. The owner later signed and authorized installation. The existing pinned Termux route and matched installer performed the in-place update. Android reported RC4.21 code 25 and launched CommandActivity. The protected pre-update backup passed full integrity checking, all 17 selected table counts matched after launch, and the managed driver reported mode 0 with zero active Android or mesh sessions. The new import and site workflows have API 33 emulator evidence and await operator use on this phone.

## December 6 · owner-signed RC4.20 installed and launched

The Acer verified the owner certificate, non-debuggable internal package and signed contents against the reproducible unsigned APK. Over pinned Termux SSH it confirmed the physical LE2115 on Android 13, the previous code 23 APK digest, matching backend and install helper, a clear recovery guard, available radio locks, zero active recorder services or open sessions, and managed Wi-Fi mode 0. Battery was 46% at preflight.

SQLite's online backup remained in the handset's protected application storage and passed a full integrity check. All 26 before-install table counts matched the live database. The Acer staged the signed APK privately, compared its SHA-256 on the phone and ran the existing in-place installer. Android reported code 24, version `0.6.0-rc4.20`, and the command center resumed from its normal launcher. Installed APK SHA-256 `0f478fb301368f56b900d514eeff3f8210525bf3285114bfe29b2aba8986fdd9` matched the owner-signed file. All 26 counts matched again after launch, including 156,307 observations, 2,793 receiver events and 33 registered assets. Schema 13 passed SQLite's quick check and the driver remained in managed mode. The owner has the screen. Physical daily ZIP readback and a controlled exact-identity review remain open. [Acceptance steps](docs/validation/operator.md) · [Rollback](docs/ROLLBACK.md)

## December 6 · owner-signed RC4.19 installed and launched

The Acer reached the LE2115 through the owner-authorized Termux SSH connection over Tailscale. The host fingerprint matched the owner's independent record. RC4.17 code 21 and its installed digest matched the previous signed kit. Both recorder tables were closed, no DD Pocket foreground service was running, the native radio and mesh locks were available, and the driver reported managed mode 0 with no active recovery guard.

Before the update, a new SQLite online backup inside the application's protected storage passed a full integrity check and matched 19 table counts. The Acer verified the new signature against the established owner certificate and compared the signed contents with the reviewed unsigned APK. Its SHA-256 matched again on the phone. The installed repository-matched Termux helper used Android's in-place install. Android then reported `com.digitaldropkick.pocket.internal`, `0.6.0-rc4.19`, code 23, and a cold launcher start opened the command center. Installed APK SHA-256 was `1bc35bad98838ad934bc4e2dc09965fe7d9b3207430984c200adee00f6b06f72`, identical to the owner's signed file.

The 19 before-and-after counts matched, including 156,307 observations, 2,793 receiver events, 33 registered assets and 159,100 analysis stream entries. Schema 13 returned `ok` on the post-launch SQLite quick check. Backend v1 reported `df3ef70d0e31ec35fc21e6c8dace4735afe7f5bdc7de24e07efddf12216b8874`. The phone remained in managed mode with zero running collectors at handoff. The owner has the screen for the warm Wi-Fi radar visits and site editing. [Operator checklist](docs/validation/operator.md) · [Rollback](docs/ROLLBACK.md)

## December 6 · owner-signed RC4.17 update over USB

Verified LE2115, Android 13 and the existing signing certificate. With both recorder tables closed and no DD Pocket foreground service, the Acer performed an in-place install. The protected on-device SQLite online backup was independently opened before the update and passed integrity and 16 table-count checks. Android reported `com.digitaldropkick.pocket.internal`, `0.6.0-rc4.17`, code 21. The installed base APK matched the signed file, SHA-256 `8b57a415478bd48f439a875e198f95794c664d0bc7749e651c7f7bd4d2c57523`.

First launch returned schema 13 and SQLite integrity `ok`. Counts matched before and after, including 116,501 observation rows, 2,787 receiver events and 33 assets. The 119,288 initial export index entries matched the sum of the two source journals. **Home → Saved results → Analysis export** showed complete, incremental and diagnostic. The handset was returned on Home. RC4.18 has separate physical acceptance. [Known limits](docs/KNOWN_ISSUES.md) · [Operator test groups](docs/validation/operator.md)

## December 6 · RC4.16 installed on the OnePlus

Over direct Acer USB, Android reported the LE2115 on API 33 and RC4.15 code 19 before installation. The owner's code 20 signature and every file in the signed APK matched the reviewed kit. Both Android recorder tables had zero open sessions. The checked Termux native and mesh locks were available and no recovery marker was present. The in-place install returned Success. Android reported `com.digitaldropkick.pocket.internal`, `0.6.0-rc4.16`, version code 20. The installed base matched the signed SHA-256 `235feda65a16a25cea1275630af53952c5740da6e2cd51ecd8a7758b84049c9a`. The first-install timestamp and before/after counts for registry assets, site memberships, observations, session events and snapshots matched.

During an operator-present managed Wi-Fi Inventory check, the app listed 24 BSSIDs and its 14:57:40 handset-time completion receipt counted 17 fresh measurements. The list includes fresh and cached observations. Tapping a measured row showed BSSID, RSSI, frequency and measurement time.

With DDM1 attached, the Android USB grant and a listening segment were verified. The active camera counter updated from one to two local packets during a 120-second session. Its saved journal showed 131 USB frames, two local deliveries and zero fresh RF packets. The partial receipt from the next session recorded the 5% critical-battery stop at 34 seconds with zero USB segments. Neither session remained open. A receiving-link sample from another owned radio and a camera position tied to that reception are still pending. [Physical protocol and aggregate evidence](docs/rc4/live-mesh-camera.md)

## December 6 · RC4.15 installed on the OnePlus

The Acer verified the owner's signature, permanent package identity, version code and every signed APK entry against the reviewed unsigned build. A second SHA-256 check passed after transferring the signed APK to the handset over the pinned Termux SSH connection. The repository-matched `apkinstall` helper returned `Success` for the in-place update. Android reported code 19. The installed base APK measured 1,951,014 bytes with SHA-256 `f73b473c8a7044ea943174355138556ba9591beebd015788e38c11496d3ffe86`, identical to the signed Acer file.

Immediately before installing, Android had zero open field and receiver sessions. The Termux survey and transport locks and recovery marker were clear. The normal launcher opened Home. After the migration from schema 11 to 12, the registry, site memberships, snapshots, observation rows and both session-table counts matched their pre-install values. The check compared counts locally without exporting any observations. Home and Baseline Manager appeared as physical foreground activities. The remote accessibility check did not verify an Overview or Live readings tap during this handoff. Those routes and matching measurement detail passed on the API 33 emulator.

## RC4.15 preparation

On December 6, the paired Termux SSH endpoint on the LE2115 returned the internal package at version code 18 and installed APK SHA-256 `ec5f7a57ef922052e08ed6ee067e644d81da34ff5bebcbfa63909504a153066b`. This matches the owner-signed RC4.14 artifact. The RC4.15 review exercised an API 33 emulator with synthetic observations. [Installation and handset checks](docs/rc4/field-readings.md)

## December 6 · RC4.14 installed on the OnePlus

At delivery the Downloads copy matched the Acer and Android still reported code 17. Addam reported completing the update through Termux after the Files installer failed. The Files error code and cause are unknown. A later read-only check over host-key-verified SSH identified model LE2115. Android returned `com.digitaldropkick.pocket.internal`, version code 18. Its installed base APK was 1,934,630 bytes, SHA-256 `ec5f7a57ef922052e08ed6ee067e644d81da34ff5bebcbfa63909504a153066b`. This matches the owner-signed `0.6.0-rc4.14` artifact. The kit verifier checked the reviewed payload and the same public signer as RC4.13.

At the follow-up check the Termux radio, native monitor and survey-series locks were available, the Termux mesh survey lock file was absent, and there was no native recovery guard marker. Those checks cover Termux. The earlier trip’s Android stop/save receipt and radio behavior on code 18 still need independent verification. [Physical test gates](docs/rc4/field-intelligence.md)

## December 6 · RC4.13 installed on the OnePlus

The Acer verified the LE2115's existing RC4.12 public signer and the owner's RC4.13 signature. The installed phone had no active DD Pocket survey, recovery or export service. An in-place USB update preserved the original Android install timestamp. Android reported `com.digitaldropkick.pocket.internal`, `0.6.0-rc4.13`, code 17. Reading the installed base APK back gave SHA-256 `7f30087add44807a551dc3ce1bb0b3f4b6a300fa86efacc60b9df39a5517f757`, identical to the owner-signed file. The handset was returned to Addam for a mobile DDM1 survey.

Physical acceptance on code 17 is still open for simultaneous live identities, site edits and cold-start readback, a controlled DDM1 packet with receiver GPS, supervised native monitoring and restoration, and a sustained mixed-receiver run. The earlier 64,958-row handset result belongs to code 16. [Operator walkthrough and acceptance](docs/rc4/operational-state.md)

## December 6 · RC4.12 collection engine

The LE2115 runs Android 13 and owner-signed `0.6.0-rc4.12`, code 16. The Acer matched the old and new public certificates and checked both payloads before installing in place. Android retained the original first-install timestamp. The installed APK matched the signed file byte for byte. The ordinary Termux installer verified all 25 tools and retained the previous utilities in its dated local backup. [Source hashes and rollback](docs/rc4/collection-engine.md)

During a GUI-started Bluetooth LE and Android Wi-Fi recording, the radar rendered 21 identities from each source. The overview then showed 54 current identities, including three verified equipment assets. Returning to the radar showed 25 Bluetooth and 39 Wi-Fi identities. Both views continued to receive measurements. Android's foreground recorder remained active after leaving the app and turning off the screen. These are sequential window samples. A native monitor-mode run and controlled DDM1 reception require separate physical tests.

During the same recording, selecting and pinning a measured Wi-Fi point on the radar opened its exact BSSID from the overview. Clearing the test pin restored the prior selection. The recorder remained active throughout.

Both source sessions ran for 1,800 seconds and reported complete. The phone's own writer receipts matched the local ZIPs. The Acer independently verified both ZIP hashes, both inner manifests, all 64,958 stored keys and each source's measurement count. The BLE export contained 58,547 advertisements across 82 observed advertising addresses and five local Bluetooth events. The Wi-Fi export contained 6,381 timestamp-verified AP measurements across 72 observed BSSIDs and 25 separately classified cached results. Neither writer reported a duplicate or an uncommitted row. Both sources had measurements in each of the 30 one-minute intervals. These identity counts do not establish a number of physical devices.

The phone marked 582 BLE callbacks as screen-off. RC4.12 uses selected advertising data types with the display asleep, so screen-off coverage can be narrower. Over the whole session the longest interval between measured rows from any identity was 11.12 seconds for BLE and 4.42 seconds for managed Wi-Fi. Each Wi-Fi row describes one AP observation. The receiver can hear platform scans requested by other Android components.

The Acer sampled process PSS 26 times during the recording, from 98,917 to 257,029 KiB. The peak occurred during interactive testing. A six-minute gap between samples coincided with loss of wireless ADB before USB took over. The stored surveys contain measurements in every minute of that interval. Battery readings were 33% at the first sample and 34% at the last, and reported battery temperature ranged from 32.9 to 34.6 °C. USB was connected for part of the run. Unplugged battery life, a steady-state upper memory bound and transmissions missed by the radios remain unmeasured.

After the recording ended, the Acer opened the recorded BLE session from **Home → Replay a session**. Its retained count matched the exported count. Scrubbing displayed 31 recorded identities at the selected playhead, and 2× playback, pause and exit worked. The foreground recorder stayed stopped. A separate 30-second recording restored the operator's prior duration preset. It stopped normally, and reopening the controls confirmed the preset. The phone was returned to DD Pocket Home with the recorder idle.

## RC4.11 physical validation

Wireless ADB verified the LE2115 on Android 13, installed RC4.10 code 14, and Google Play Services for AR 1.57.262640293. Android reports realtime timestamp capability for rear camera configurations. The selected camera must pass that check again at runtime. The owner-signed RC4.11 update installed in place. The package kept its original installation time. During a subsequent 30-second, GUI-started Bluetooth LE and managed Wi-Fi session, the radar showed 429, 933 and 1,471 window records and 40, 50 and 60 rendered identities. These are Live window counts. At completion both measured sources reported Complete, the recording service ended and the phone returned to Home. Physical camera pose correlation and walking trials remain open. [Procedure](docs/rc4/camera-locator.md)

## December 5 · RC4.10 installed and combined export verified

The operator reported managing a root capture on RC4.9. That report supplied no frequency coverage or recovery receipt. After the RC4.10 owner signing, the Acer verified the installed code 13 checkpoint, the incoming payload and the pinned certificate. With the LE2115 connected over USB, managed Wi-Fi associated, the launcher open and collectors idle, Android installed code 14 in place. First-install time was retained. The signed APK read back from the handset matched SHA-256 `595595ed6596dccf74a505509ea4c268306001a8c45be6126dad47c7c8f07c29`.

On physical Home, all eight recorder shortcuts, **Saved results** and **Export all** were present. In landscape, the lower rows needed a scroll. The actual combined export included both phone and Termux data and original PCAPs. The option to export private registry and site label tables stayed off. Android saved the ZIP to the operator's local Downloads survey folder, and DD Pocket verified SHA-256 by reading it back. The Acer pulled a copy into owner-only analysis storage and independently verified every file listed by both checksum manifests. Two saved monitor-statistics entries had ended without a statistics report. The archive included retained originals. No linked LoRa journal was present in this export.

An owned Wi-Fi point opened the live locator. Both the relationship editor and the site-baseline action opened and returned to the meter. The check preserved the existing private associations and left the phone on Home. Editing, persistence and independent removal of relationship and site membership were exercised on the emulator. A supervised code 14 root capture and recovery cycle remains open. [Physical and synthetic acceptance steps](docs/rc4/capture-controls.md)

## December 5 · RC4.9 saved results on the OnePlus

Addam reported that PCAP, home history and the home/normal shortcut did not open usable measurements on RC4.8. The Acer confirmed code 12 over USB. After the owner signed RC4.9, the Acer verified the reviewed payload and the pinned public certificate, installed code 13 in place on the LE2115 and compared the installed bytes to the signed APK. The first-install time matched. The ordinary Termux installer backed up the preceding utilities, and a post-install check verified the new backend fingerprint. [Source and build hashes](STATUS.md#december-5--rc49-installed-and-saved-results-checked)

With managed Wi-Fi on, the installed app refreshed its catalog directly from Termux. From **Evidence**, a saved PCAP opened into measured frame statistics, a site-history row opened into verified frequency coverage, and a retained root survey opened into its measurements. The default frozen reference named `normal` at site `home` was absent. The app displayed the reason and offered a site selector. The review ended on **Saved results**. No collection or baseline approval ran. Operational records stayed on the phone.

A positive held-out comparison and an Android ZIP save with checksum readback were exercised on the emulator using synthetic data. A combined export on the handset and a newly collected root survey followed by managed recovery remain physical follow-ups. [Operator guide](docs/rc4/saved-results.md)

## December 5 · RC4.8 installed and physical readiness

The owner signed RC4.8 product `6bed47a1246a375ac3f1676a55dec18179f2234a`. Over physical USB, the Acer verified the previous installed code 11 bytes, matched the new APK contents to the independently built code 12 candidate and checked the pinned public certificate. Android installed it in place with the same first-install timestamp. Read-back SHA-256 `8b5382c9c6f8efab2658c73515b6ffb024b95c7c3fcf2cc5b01bc38c4b7b637c` matched the signed Acer file. RC4.8 incorporates the Bluetooth network operation from the dedicated 45-second experiment below. The signed app opened from Home, reported code 12 and obtained a matching direct Termux response. It displayed verified root, local recovery tools, collection tools, driver, Android Wi-Fi, association and IP. The operator's PAN request started the app's service; Android listed a Bluetooth-specific request from the production package. At the last attached sample, the app was awaiting the transport and the backend still showed no saved recovery peer. The operator disconnected USB before a production peer reply or radio test. No monitor-mode survey started. The temporary experiment's previously obtained IPv4 address and gateway remain separate evidence. [Procedure](docs/rc4/advanced-wifi.md)

## December 5 · RC4.7 advanced Wi-Fi, OnePlus 9 LE2115

The installed APK before the update was the owner-signed RC4.5, code 9. Its bytes matched the earlier RC4.5 acceptance record. The operator enabled Termux external commands and reloaded settings. The existing dashboard obtained a direct response matching the installed backend fingerprint. A separate scoped check in an ordinary Termux session verified root UID 0, driver mode 0 and the absence of a configured recovery peer.

The owner signed RC4.7 product `5d58edb90818040e44fe7f7ccac8a52d98999ca1`. The Acer verified the reviewed payload and pinned public signing certificate, confirmed idle collectors, installed the APK in place over USB, and matched the bytes read back from the phone. Signed APK SHA-256 `fb03f5b084836aaab64b569c671eb30d18232a4e801280df664ebbce4eb4bd21`. Android reported `0.6.0-rc4.7`, code 11, with the original first-install timestamp. The ordinary Termux installer completed `--check` and `--apply`, retained a dated backup, verified its 22-file fingerprint and preserved the owner's enabled external-command policy. Managed Wi-Fi stayed associated through installation.

On the handset, **Home → System health → Advanced Wi-Fi monitor → Check backend and root** displayed the current code and **Matched by direct Termux execution**. **Choose and verify owned peer** listed **bt-pan · awaiting IPv4**. The operator confirmed the paired iPhone's Internet access setting was enabled. Android registered a Bluetooth tethering provider while its active network was managed Wi-Fi. The independent USB debugging connection remained available. The PAN did not have a verified IPv4 path to an owned peer at that check. Collection, alternate-route continuity, cancellation, managed recovery and export on this build still require a supervised run. Earlier physical monitor receipts are from earlier builds. The owner reconnected the paired iPhone once. The kernel reported the PAN link up with carrier, while it still lacked an IPv4 address and gateway. In a separately authorized 45-second test, an isolated Android app requested that existing Bluetooth transport. By three seconds Android supplied both a PAN IPv4 address and a default gateway alongside working Wi-Fi. Both networks were present at 9, 18, 30 and 41 seconds. After release, Android removed the PAN IP network and retained Wi-Fi. The temporary package was removed and its absence verified. This test did not enter monitor mode or verify a bound reply to the gateway. Private physical screenshots stay on the Acer. [Operator guide](docs/rc4/advanced-wifi.md)

## December 5 · RC4.6 signal-meter candidate

The code 10 candidate inherits the hardware-accepted RC4.5 point-selection workflow. The meter build and synthetic radio tests run on the Acer. A code 10 OnePlus installation, an exact observed measurement on that build and tactile feedback while the operator holds the OnePlus require separate confirmation. Field screenshots remain on the Acer. [Signal locator acceptance](docs/rc4/signal-locator.md)

## December 5 · RC4.5 physical acceptance

The physical OnePlus 9 LE2115 reported Android 13 and owner-signed RC4.4 version code 8 during the initial read-only audit. Its installed APK matched the previous acceptance bytes. The source review found that the former Live tab read the survey journal while temporary monitoring opened a separate activity. The private report grant and Termux bridge retain their previous access boundaries.

RC4.5 product `f3f036086be87725672909de25acce9cb7713e3f` passed the API 33 emulator workflow. The owner signed the APK on the Acer. The in-place update verified the reviewed unsigned payload and the pinned production certificate, preserved the original first-install time, and read back the same signed bytes from the handset. An expanded physical radar frame contained seven Bluetooth LE identities and eight Android Wi-Fi BSSIDs together. The physical screenshot is stored only in the owner's local evidence folder. The operator chose a separate **Live acceptance** baseline for the save-and-reopen test.

**Physical workflow passed.** From Home, the operator's Live tab was opened and both observation sources enabled. A measured frame contained 38 BLE identities and 42 Wi-Fi BSSIDs. The test tapped an exact owned AP symbol, saved a new verified AP asset using its independent admin and field records, and added that BSSID to the existing separate **Live acceptance** list. A unique, bounded, nonconnectable BLE advertisement from an owned development host was selected on the radar and attached to its existing equipment record. It was saved as probable because the radio's on-air address differed from its public adapter address. The labels and expected-site marker changed on the radar and persisted after closing and reopening with new measurements. The Wi-Fi detail page reported a possible family peer. This demonstrates presentation of a candidate. It does not independently establish a shared enclosure or validate an advertised Multiple BSSID profile. The test advertisement stopped, and the phone returned to Live. Real screenshots remain private on the Acer.

## December 5 · RC4.4 managed Wi-Fi hardware acceptance

The Acer queried the connected LE2115 running API 33. RC4.3 code 7 had fine Location and Termux run-command permission, system Location on, managed Wi-Fi enabled and 27 rows in the framework cache. The RC4.2 header was a hardcoded string. A normal private Termux 0.118.3 shell independently verified that the expected helper executable and five other bundle tools were absent. The 15 present utilities matched earlier Git versions. Termux external commands were disabled by default.

The reviewed installer ran without root in a visible Termux session, first with `--check`, then with `--apply`. All 21 executable files passed the post-install fingerprint check. The installer retained backups under the normal Termux user's `~/dd-pocket-backups` and wrote the local backend receipt. Wireless ADB and managed association remained available. The owner-signed RC4.4 code 8 was installed in place after checking the original package’s public certificate, reviewed payload and idle collectors. The original first-install timestamp was retained.

From **Live → Scan nearby Wi-Fi**, the signed APK reported a successful framework scan, 26 fresh measurements, 53 received rows, 26 eligible identities, 26 rendered and 27 filtered. The expanded view showed measured APs and the signal list exposed 12 RSSI entries in the visible viewport. The session stopped with managed Wi-Fi still associated. A separate temporary Bluetooth-only view rendered 40 advertising identities and stopped. A separate 30-second Wi-Fi-only foreground survey completed with 145 verified measurements on its own source receipt. With the Android Wi-Fi filter selected, Live showed 48 eligible identities and drew 36 at its configured display limit. Multiple measurements can belong to one BSSID. The setup UI identified Termux 0.118.3, the granted Android command permission and the exact expected digest. Pressing its explicit read-only direct check reported the disabled Termux policy. The operator authorized read-only SAF access to the single Termux folder `DD-Pocket-Reports`. The OnePlus showed mode `0x1` for that folder and the dashboard subsequently displayed the matching installer receipt and disabled-at-install policy. No raw AP identifiers or operational captures accompany this handoff. [Validation boundary and owner controls](docs/managed-wifi.md)

## RC4.3 signed installation and acceptance

On December 5 the existing owner-signed RC4.2 registry on the OnePlus was reopened after a local import. All 15 newly supplied equipment names were visible among 28 asset cards. The Acer independently matched its three interface MACs, including one physical interface with its link down. A separate dated receiver check verified one current managed Wi-Fi association. All addresses, site names and infrastructure records remain in the operator’s private inventory.

The 27 approved LAN-interface records and four-survey Wi-Fi review passed the RC4.3 parser locally on the Acer. The owner signed product `a0ea670`. The Acer verified the signature and reviewed payload against the previously installed owner-signed APK. With collection idle and battery at 69%, Android installed code 7 in place and retained the original first-install time. The installed bytes matched the signed artifact, SHA-256 `cb6a83a25755b99fd51dcdd1cd3f4192f8394924156c8cb56eae99177a7cfba4`. While the operator used the updated handset, a read-only screen check saw Live Awareness running and its expanded radar at 1.0× with one visible signal. Its source and the arrival rate were not recorded. The signed-build physical checks of overlapping points, incoming BLE callbacks, and private client-interface readback remain open. [Physical checklist](docs/rc4/network-inventory.md)

## RC4.2 physical acceptance

The owner signed build `4467e06`. The Acer verified the reviewed unsigned contents, the public signer of the previously installed release, and the original first-install time before and after the in-place update. The OnePlus reported `0.6.0-rc4.2`, code 6, at 97% battery. The installed APK and owner-signed Acer file had the same SHA-256, `97e7b1573ce91dee017e8b25e3e32bb38933e98558b11362b45d9432e21f8cab`.

On the exact **Bluetooth → Start observation** route the first two pre-completion measurements read **25 received / 14 eligible / 14 drawn** and **94 / 18 / 18**. Tapping an actual BLE marker opened the locator with RSSI history, smoothing and identification evidence. The 30-second run displayed **completed · saved locally**. The final Canvas counters read **1,439 received / 23 eligible / 23 rendered / 0 filtered**. These are measured callbacks and advertising identities.

The separate **Surveys → Bluetooth LE → 30 seconds** route fed the main Live dashboard on the same physical phone. During this session the displayed counters advanced from **62 received / 14 eligible / 14 drawn** to **81 / 16 / 16**. The bounded collector stopped before the next standalone enrollment.

From **Home → Start passive monitoring**, the temporary radar advanced from **2 received / 2 eligible / 2 drawn** to **4 / 3 / 3**. The source panel showed a fresh Bluetooth LE callback. Android Wi-Fi had no recent callback and LoRa was waiting for a receiver. The operator-facing stop control ended the temporary monitor. This check used no formal survey.

### Supervised BLE enrollment

The owner switched one item at a time while the OnePlus stayed in place. The guide listened to BLE results already available to Android 13. Each window lasted 30 seconds. The callback column counts all advertisements seen during each window. Candidate sample counts describe a single advertising identity that appeared in both powered-on windows and was absent from the powered-off window.

| Item tested | BLE callbacks, on / off / on | Distinct advertising identities across all windows | Candidate evidence |
| --- | --- | ---: | --- |
| Owned iPad | 19 / 23 / 19 | 6 | Two candidates. One had 1 / 0 / 1 samples and was flagged as sparse. The other had 2 / 0 / 2 and passed the guide's repetition checks. Three other identities appeared in every window. |
| Owned iPhone | 25 / 26 / 20 | 8 | Zero candidates. |
| Removable USB Bluetooth adapter in an owned computer | 17 / 15 / 23 | 5 | One sparse candidate with 1 / 0 / 1 samples. Two other identities appeared in every window. The adapter manufacturer is unknown. |
| Owned wireless mouse | 16 / 25 / 22 | 7 | Zero candidates. The owner used the mouse's power switch and left the USB adapter plugged in. |
| Owned wireless keyboard | 14 / 15 / 8 | 6 | One candidate with 2 / 0 / 1 samples. The guide flagged sparse coverage in the final window. Two other identities appeared in every window. |

The tablet's existing pairing to an owned receiver could also have influenced the observed change. The owner kept the other equipment powered during each test and used a separate connection during the phone power cycle. The first keyboard baseline attempt remained on Step 1. The keyboard row uses the repeated baseline with a visible countdown and a confirmed transition to Step 2. No identity from these comparisons was assigned to the registry. Independent exact-address evidence is still needed for verified ownership.

At handoff the phone was back on DD Pocket Home, showing **Start passive monitoring**, with 92% battery. Android reported both the field capture service and the USB receiver service idle.

### Exact BLE pairing and registry readback

In a subsequent check the owner identified an existing OnePlus Bluetooth pairing as their mobile radio and explicitly approved saving its exact address. Android exposed one matching named bond. Through **Known equipment → Add an exact identity**, the operator-approved entry was saved with verified confidence. Opening the asset and its assignment evidence confirmed that the stored address matched the bond exactly and that the evidence note survived. The address stayed out of the handoff. No new pairing or radio connection was needed to establish this record.

A separate temporary BLE-only monitor with the verified filter ran for a nominal 32 seconds. Five sampled dashboard frames showed up to 22 received BLE callbacks and zero eligible verified identities. The registered radio's exact address was not observed in this window. Its live friendly label on the physical radar still needs a reception. The phone returned to Home at 91% battery and both collection services reported idle.

### Pre-update checks

Before signing, the Acer rechecked the authorized physical target. It reported OnePlus LE2115, Android 13, installed Internal `0.6.0-rc4` and 96% battery. The RC4.2 kit pins the public signer verified on that installation. Virtual advertiser and local queue results are in [STATUS.md](STATUS.md).

After an Acer terminal interruption, wireless ADB reconnected to the already authorized OnePlus debugging endpoint. The phone still reported Android 13 and Internal RC4, with 98% battery at this check. The RC4.2 owner kit passed a fresh integrity check.

## RC4 bounded BLE radar field defect and RC4.1 gate

The operator confirmed using **Bluetooth → Start observation** and the report JSON export. Their separate 30-second RC4 run yielded 27 advertising addresses, 1,388 advertisements (about 46.2/s), 14 connectable identities, valid RSSI, no reported TX power, and completed without truncation. The integrated radar remained empty. These aggregate results came from the operator. The earlier on-device 946-row test below exercised the separate field service and live inventory, and the DDM1 test left the global scope filter on LoRa. Neither established that the bounded BLE report fed the radar.

The Acer independently verified the physical target still reported LE2115, Android 13 and code 4 while preparing the owner update. The code 5 unsigned artifact is reproducible and ready for private signing. New physical radar, locator and owned-asset enrollment outcomes require their own checks. [RC4.1 field procedure](docs/rc4/awareness-registry.md)

## December 5 · Physical acceptance

The Acer reached the intended OnePlus LE2115 over authorized wireless ADB and read Android 13, installed Internal `0.6.0-rc3` code 3 and 22% battery at initial inspection. The Android USB host's *currently attached devices* contained the supported DDM1 VID/PID `239a:8029`. Addam reports that the attached antenna is the new Muzi Works antenna. Enumeration establishes host detection. RC4 permission, a matching configuration nonce and fresh incoming RF each require their own evidence. Only aggregate acceptance results belong in this record.

The attached USB descriptor exposed CDC control interface 0 (class 2) and data interface 1 (class 10), with bulk OUT `0x01` and bulk IN `0x82`, both with 64-byte maximum packet size. These match the RC4 receiver's endpoint selection. This check read the Android USB host manager without claiming either interface. The installed RC3 APK verified with a modern Android signature, providing a public signer for the in-place update continuity check.

At 15:51 UTC Android accepted the owner-signed RC4 in-place update over wireless ADB. Post-install verification on the actual installed release confirmed code 4, the same public signer as RC3, payload equality to the reviewed unsigned build, and the original first-install time. The phone reported 19% at installation. Operational archives were not opened for this check.

Addam accepted the Android USB permission prompt. The physical RC4 receiver entered **listening** during a GUI-started, 300-second bounded survey, displayed radio/firmware metadata and recorded one verified segment, 16,200 USB bytes and 127 decoded frames before the controlled transmission. At the first checkpoint it showed zero fresh incoming packets. A subsequent increment to three local-origin packets still left fresh RF at zero. The independent foreground service continued while another screen had focus.

| Brief physical check on December 5 | Observed on the owner-signed code 4 installation |
| --- | --- |
| Incoming LoRa and visualization | Addam reported sending a test message from an owned solar node. The LoRa-filtered Live screen showed a measured row at −42 dBm. The receiver showed **USB / LIVE** and its fresh count rose from 0 to 2. The saved survey recorded −42 dBm with +6.25 dB SNR and −119 dBm with −14.5 dB SNR. Timing supports reception during the test. Individual frame attribution to a specific transmission was not checked. |
| Bounded stop and GPS | **Stop survey → Confirm** stopped the receiver at 203 seconds. Final counters were 48,985 USB bytes, 138 decoded frames, 1 verified USB segment, 8 packets (2 fresh, 6 local), 67 receiver GPS fixes and 2 RF-correlated positions. The app showed **stopped** and the receiver service was idle before physical disconnect. |
| Bluetooth inventory | A separately GUI-started BLE survey used a 120-second limit and ended with **Stop and save**. During collection the recent inventory census changed from 21 to 27 uncertain advertising identities. The sealed session contained 946 advertisement rows and 28 distinct advertising identities. There was no distance calibration in this run. Android reported both collector services idle afterward. |
| Offline local evidence | **Evidence** exported the two new sessions to **Downloads/DDK-Surveys**. Both receipts displayed **exported**, remote unconfirmed. On the handset an independent SHA-256 of each finalized ZIP matched its app receipt, and each JSONL SHA-256 matched its embedded manifest. The LoRa/GPS ZIP was 2,939 bytes and the BLE ZIP was 36,297 bytes. The sealed records agreed with the GUI counts. The ZIPs stayed on the phone. The Acer filtered the app's visible UI metadata in memory and retained aggregate results for the handoff. |

This establishes the short GUI collection and local-export path on this device. Controlled antenna comparisons, calibrated distance, long-duration power, screen-off multi-radio coexistence, deliberate USB reconnect, PAN continuity and managed Wi-Fi recovery still have separate physical gates. The receiver test used the reported Muzi Works antenna; a paired comparison with another antenna has not been performed.

Addam's earlier December 5 field report counted 366 independent GPS observations in a 46-minute mobile run, 421 across three sessions, successful DDM1 CDC handshakes, approximately 80 cached nodes and graceful USB release. The mobile run had 17 local-origin packets and zero incoming RF measurements. That collector intentionally leaves `observer_gps` empty on local-origin packets. Sparse reception predates the antenna change. The cause of sparse incoming RF remains unresolved. [Source review and controlled test](docs/rc4/upstream.md)

The operator authorized a brief non-destructive test to a 4% floor. While discharging the RC4 services warn at 15% and save and stop at or below 5%. Controlled BLE distance calibration, long screen-off coexistence and comparative antenna performance have separate acceptance criteria. [Physical walkthrough](docs/rc4/acceptance.md)

## December 3 · USB receiver baseline and RC3 validation boundary

Addam reports physical OnePlus validation of the native v0.2 USB descriptor and CDC/libusb exchange, binary Meshtastic configuration handshake with SDK 2.7.11, passive packet persistence, antenna labels, independent GPS, GPS-correlated RF, screen-off collection and vehicle surveying. The seven fallback programs were checksummed against `be2134e84e1037149011681d5dcdc05cb230cd46`. The original baseline is available for recovery. [Hardware-validated source](https://github.com/DigitalDropkick/dd-pocket/tree/be2134e84e1037149011681d5dcdc05cb230cd46/lora/baselines/v0.2)

RC3 `b6a56c0` has source, synthetic USB, stock Termux and Android 13 emulator evidence. A debug update preserved RC2 private data and its SAF grant. The emulator's bounded screen-off session closed as insufficient with no verified RF and released its CPU lock. Synthetic coordinates and packet data were used throughout development. No RC3 signature, install, physical survey, current draw, physical reconnect, OnePlus SSH session or Dell service operation was performed by this engineering pass. Current handset state remains operator-reported. [Exact physical acceptance list](https://github.com/DigitalDropkick/dd-pocket/blob/743b1d4cff402680d34b4f4e2dac3422b66c00b0/docs/rc3/acceptance.md)

---

The dedicated OnePlus is the physical validation target. The Acer is the development host. The discovery and observation-quality development sessions ran on the Acer. The physical results below came from a separate session.

## December 3 · Android 13 emulator acceptance

The UI team used an isolated x86_64 AOSP API 33 emulator on the Acer, with a 1080 × 2400 display at 420 dpi and stock Termux 0.118.3. The app retained a synthetic RC1 archive entry and its Termux folder grant through the RC2 debug update. Termux callbacks, cancellation at a local confirmation prompt and BLE foreground lifecycle checks ran on this virtual device. The handset, its operational reports and the owner signing key stayed outside this exercise.

On the OnePlus, the pending checks are the owner-signed package update, archive retention, actual phone readability and permissions, BLE reception and power, and managed Wi-Fi recovery during one separately authorized pass. Android service success, scheduler cancellation and final radio recovery are three distinct outcomes. [Android 13 walkthrough and screenshots](https://github.com/DigitalDropkick/dd-pocket/blob/66e72bb4f0d4bc1b5498d54e2237c72a16c1e325/docs/ui-review/README.md) · [Exact RC2 source](https://github.com/DigitalDropkick/dd-pocket/commit/a8a5f0a3d155d104a5884500c51029784b8b4754)

## December 2 home collection and recovery failure

Addam reported a six-survey schedule at approximately 30-minute intervals under `home-quiet`. Four surveys completed and imported successfully. They recorded 6,195 valid beacons and 226 cumulative AP/frequency observations. Each verified 10 of the 12 selected frequencies. Eleven frequencies were verified at least twice across those four. The figures are operator-confirmed aggregates. The Acer session did not open the original inventory, logs or partial directory.

Survey five finished the listening sequence. Managed Wi-Fi verification failed twice. The reported driver mode was 0, interface type was managed and reported transmit power was 0.00 dBm. Association and a global IP were unverified. The operator retained the partial directory, and the collection loop stopped. Android service enablement and internet reachability during the failure were not established by the supplied report. Survey six has no confirmed collection or import. The cause and the effectiveness of the candidate recovery code on this handset remain open.

Addam also reported that separately authorized infrastructure records resolved earlier discrepancies and corroborated a likely owned device. Specific private inventory and addresses remain with the operator. The new Android package, extended BLE durations and frozen reference have no reported physical acceptance yet. The Acer did not connect to the handset in this pass. [Candidate recovery and field procedure](https://github.com/DigitalDropkick/dd-pocket/blob/6ce7039e2661856e0931c085d6ad82fc1d5ca247/docs/field-candidate.md) · [BLE acceptance](https://github.com/DigitalDropkick/dd-pocket/blob/6ce7039e2661856e0931c085d6ad82fc1d5ca247/docs/bluetooth-validation.md)

## Backend update access check on December 2

Addam authorized an Acer-to-OnePlus Tailscale SSH session for the backed-up, normal-Termux-user backend update and fingerprint check. The named Android peer appeared online, and its SSH service answered on the operator-confirmed port 8022. The Acer had no pinned host key for this endpoint. Only the public SSH handshake was performed at this checkpoint. An authenticated login, installed backend receipt and operator-confirmed Internal APK install are pending. The earlier Termius login uses a separate client credential. The operator can also run the verified local updater from Termux using the existing file-transfer path. Keep private keys and operational reports on their respective systems.

## Earlier results reported by Addam, recorded 2026-12-02 UTC

Addam relayed these results from ChatGPT's work on the OnePlus. The Acer review used the supplied aggregates, with no device session, raw export, capture or device identifiers. The recorded date is the handoff date.

| Check | Reported result | Limit |
| --- | --- | --- |
| Dashboard installation | Dashboard v0.5.0 installed successfully. | The installed commit and public signer fingerprint are unknown. The explicit return-to-dashboard change is committed and still needs a handset test. [Return fix](https://github.com/DigitalDropkick/dd-pocket/commit/5c255b4f9ebc5873705b4155f2d9870c777520e5) |
| BLE v2 | 20 observed addresses, 1,063 samples, zero incomplete samples, one locally bonded observation. | Addresses can rotate. The incomplete-sample count describes data status for received samples. A local bond indicates a pairing relationship with this handset. Device count, current connections, ownership and total environmental coverage remain unknown. |
| AirGuard | The initial check returned no findings. | The result applies to that check and its coverage. It cannot establish that the area was clear of trackers. |
| SSH | Outbound SSH from the OnePlus to the Acer worked. Addam subsequently reported a successful inbound login to the phone using his own Termius key. | The Acer's inbound login to the phone has never been tested in this project. Its endpoint, host key and command authorization are separate. A working SSH session does not establish an independent radio recovery path. |

## Target and historical evidence

| Item | Documented configuration | Current evidence |
| --- | --- | --- |
| Hardware and OS | OnePlus 9 LE2115, ARM64, Qualcomm wireless, PixelExperience Android 13. The Acer project instructions specify kernel `5.4.243-qgki-X`, Magisk root and enforcing SELinux. | Project description and Acer instructions. Current build, kernel, root grant and SELinux state await a device check. [Repository README](README.md) |
| Termux and radio | Native Termux utilities use `wlan0`. On the documented driver, global `con_mode` 0 is managed operation and 4 is monitor reception. Bluetooth PAN through an external phone was used for independent connectivity. | Installed backend revision, current association and an independent recovery path are unknown. |
| Android apps | The builds use `com.digitaldropkick.pocket` (0.4.0), `com.digitaldropkick.pocket.preview` (0.4.1), and `com.digitaldropkick.pocket.dashboard` (0.5.0 preview). | Dashboard v0.5.0 installation is operator-reported. The other installed package versions, dashboard update compatibility and installed Termux revision await confirmation. [Android notes](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/README.md) |
| Remote access | Tailscale may be available. | Operator-reported paths are phone → Acer and Addam's Termius client → phone. The transport for each path and ability to connect from the Acer with the screen locked are unverified. |

The backend source places the SQLite inventory, frozen references and native survey reports under `~/.local/share/dd-pocket/`, lab beacon captures under `~/fieldcaptures/` and private lab configuration at `~/.config/dd-pocket/lab.conf`. Preserve these across upgrades. These paths come from source, independent of what is on the device.

**Earlier OnePlus results reported in the repository**

- The 0.1.0 lab path produced three readable captures with 201 scoped beacons. The later 0.1.1 primary path recorded 202 beacons, the expected frequencies and zero reported kernel drops, then verified managed association and an IP address. The recovery check did not test internet reachability. [0.1.0 record](docs/reliability-0.1.1.md) · [0.1.1 record](docs/native-survey-0.2.md)
- The first documented native survey saw 66 AP/frequency pairs and verified beacons on 11 of 12 selected frequencies. Normal association and an IP were reported afterward. A later 55-observation import was compared with that first survey. The combined menu and automatic import workflow still needs its own physical run. [Inventory and site history](docs/inventory-0.3.md)
- The Android notes record one complete 0.4.0 BLE export from the OnePlus. The later BLE v2 result appears above. The saved-report viewer change, report destination, return flow and update compatibility still need physical acceptance. [Collector history](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/README.md) · [Build evidence](STATUS.md)

## Proposed first device check

Addam can run this in an ordinary local Termux session if he wants to verify the target. The block reads five system properties or values and checks for named executables. It does not run a DD Pocket command. Record only target match, OS/kernel versions, SELinux status and present/missing tool names. An unavailable value is a valid result.

```sh
getprop ro.product.model
getprop ro.build.version.release
getprop ro.product.cpu.abi
uname -r
getenforce
for tool in monpcap monobserve monbaseline moninventory monreport monscan fieldkit wifiup python jq iw tcpdump timeout flock
do
    if command -v "$tool" >/dev/null 2>&1
    then
        printf '%s present\n' "$tool"
    else
        printf '%s missing\n' "$tool"
    fi
done
```

Use Android Settings → Apps to read the version of a named DD Pocket package if needed. Command presence alone leaves the installed backend revision unknown. A later approved comparison can check hashes of these specific utility files against the reviewed commit and report match, different or missing.

**Remote alternative.** Addam can run the block locally and relay just the listed outcomes via the existing outbound path. A future inbound session requires authorization of the endpoint, user, port and command scope, an existing SSH service and a trusted host key. Use `StrictHostKeyChecking=yes`, `BatchMode=yes`, `ConnectTimeout=5` and agent forwarding disabled. This diagnostic needs only ordinary Termux access. It reads public system properties and executable presence.

**Screen lock.** With the usual credential-encrypted Termux storage, unlock Android once after reboot. Relocking leaves that storage available. An ordinary SSH session can then work with the screen off if the daemon and network remain available. Android idle restrictions can interrupt connectivity. Testing a dashboard button, picker or permission prompt needs an unlocked screen. The Acer candidate and local-operator survey procedure require no new SSH credential. [Android Direct Boot](https://developer.android.com/privacy-and-security/direct-boot) · [Android idle networking](https://developer.android.com/training/monitoring-device-state/doze-standby)

**Prior field procedure.** After the December 2 failure, review the four existing imports first. A fresh native pass requires a separately approved recovery acceptance test. The original procedure was to run the bounded Wi-Fi surveys in local Termux with the operator at the phone. Record each recovery and the return to the expected network before starting another pass. A separately managed AP supplies association counts. Keep the working installation, operational evidence and raw identifiers local. [Four-round collection and legacy coverage check](https://github.com/DigitalDropkick/dd-pocket/blob/15fd8e866b91aedef23d3cc92b40f1d8e448f178/docs/home-baseline.md)

## Later physical acceptance

1. **Offline parser first.** Start with a synthetic fixture in Termux. If Addam later selects an owned lab capture, compare locally with an independent decoder. Keep identifiers and source bytes on the phone. Report the commit, format, aggregate agreement and any mismatch.
2. **Live observation and recovery.** Arrange an operator at the phone, start on the expected managed network and verify a recovery path independent of the Wi-Fi being tested. Under separate approval, use the existing shared lock and bounded observation of the configured owned AP. Confirm the requested frequency had matching frames and the aggregate report completed. After exit verify lock release, mode 0, Wi-Fi enabled, managed association to the expected network and a usable IP. Report each check as pass, fail or unknown.
3. **Know what recovery proves.** The helper actively enables Wi-Fi and accepts any associated SSID with a global interface address. The operator must check the expected network locally. If recovery fails, stop the exercise and use the existing local recovery procedure with Addam present. Physical lock contention, Bluetooth PAN continuity and internet reachability each need their own observation. [Recovery implementation](scripts/dd-pocket-radio-common) · [Recovery procedure](docs/reliability-0.1.1.md)
4. **Dashboard and upgrades.** With an approved build containing `5c255b4`, open the BLE collector, return without starting a scan and verify the dashboard can open a synthetic local report. Record the tested revision and outcome. Cover the copy path, picker cancellation and safe local destination separately. Rehearse a same-signer upgrade in a disposable installation. [Acceptance criteria](PLANS.md)
