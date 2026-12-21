# Engineering log

## December 21 · acquisition and interpretation

The parent folder used to outlive multiple child recordings without a convenient
source-specific export. Scoped run ZIPs now retain original journal members, child
headers and explicit completeness information. Import never changes a contiguous sync
cursor. A private replay and a paired receiver control tested duplicate handling,
hardware callback state, future decoder access and receiver-specific timing.
[Procedure and measured limits](validation/inventory-range.md).

## Powered repeats · field.timed-repeat

Repeated cycles required a manual finish even when the operator knew when collection should end. Retain that default. An opt-in limit holds one elapsed deadline across cycles, checks power and temperature on each service tick, and respects the existing native recovery reserve. Show the projected stop during confirmation, the remaining time during recording, and the planned and observed end in Saved. The ZIP includes the planned limit, elapsed duration when available and stop reason.

Check the clock picker, thermal stop and external power loss on a disposable API 33 emulator. Run tests/e2e/timed_sweep_gui.py --rollover with the debug pair to exercise a 30-minute finish. Check the independent recording.timed_stop result and both sources in the final short cycle. Never simulate battery state on a field receiver. Signed hardware acceptance remains separate.

## December 20 · environmental interpretation and coverage

Archived beacons could carry BSS Load even when the normalized record retained only the element list. Replaying the original packet by digest, file offset, session, measurement time, channel, BSSID and RSSI recovered verified reports and explicit omissions. A sealed listen interval remains a separate requirement for comparing coverage. Period headers can supply original times without asserting ownership. Reindexing now preserves earlier interpretations and resumes by source or globally. The comparison is generated locally from one read transaction.

A large-history powered repeat used less CPU with the newer signed app. Both managed trials requested balanced BLE and GPS. A paired low-power control is outstanding. Emulator receipt of the three simulated Mesh formats under both filter configurations gives no measured reason to enable extra filters by default. Optional recorder-clock movement summaries and explicit prompt review help identify inconclusive comparisons. See [tests and interpretation](validation/environment-evidence.md).

## December 20 · field.receiver-coverage · BLE clock consistency

The field recorder should project the Android boot timestamp onto the same
clock pair used for callback delay. Replaying a powered recording exposed
measurements one or two milliseconds later than delivery. A synthetic
Android 13 run on the prior code reproduced the defect in SQLite. Eight of
54 delays disagreed with the two wall times and two appeared negative.

Pass the original elapsed and wall clocks into BleEvents before projection.
The recorder still rejects measurements outside its generation, keeps the
nanosecond key and derives delay from the elapsed clock. Permissions, scan
filters, schema and export privacy are unchanged. Earlier evidence stays
intact. If the check fails, retain the originals and review the clock pair
before drawing conclusions from a boundary measurement.

SignalReadingTest exercises rounding at millisecond boundaries. The local
virtual advertiser in tests/e2e/radio_live_gui.py exercises both callbacks
and compares the recorded times to private exports after a cold restart.
The Home actions are selected by label because a fling on the tall display
can skip Saved results. On the API 33 emulator, all 54 new advertisements
matched the journal, time window export and complete export. The shared
export withheld the private fields. A signed handset run is still required.

## December 20 · field.pocket-sweep · screen-off reconnection

During one powered code 61 repeat, the driver and Android returned to managed
mode. Association and IP failed all 15 recovery checks. Connectivity returned
after a brief wake. This suggests a screen-state dependency, with one trial
insufficient to prove the cause. The original failed receipt remains intact.

For an authorized powered Sweep, move one already due Android request when the
screen is off and a fresh read-only inspection correlates the original
connected target, live watchdog, restoration phase and measured driver state
with the pending start. Expire the opportunity after 12 seconds. A decline
consumes it too. Ignore paused broadcasts and late cache entries. Only a
verified recovery receipt can resume the reservation. Ordinary managed
requests now retry at the shared cooldown deadline.

Regression coverage uses synthetic guard state, a real process birth time
and an exclusive test lock in test_sweep_backend.py. SweepRecoveryTest
exercises stale, mismatched, stopped and replaced inspections and delayed
cache measurements. Compare powered 20-minute repeats with and without native
groups on the handset. Keep any recovery failure in the saved assessment.

## December 20 · cycle.native-slot-readiness · GPS selection

On Android 13, reopening Coverage cycle with native listening on and GPS
recording saved off checked both boxes. The place gate can check a fix without
recording a route. Restore the recording choice independently. Select all
interfaces still explicitly checks both. The cold restart test now waits for
the dialog before scrolling and checks both the stored and displayed values.
The original CI failure to find a checkbox was intermittent on the emulator.

## December 20 · field.pocket-sweep · operating costs and independent repeat evidence

The powered code 61 trial started distinct Android children at minute 20.
All 415 new BLE advertisements arrived while non-interactive, but the Wi-Fi
guard was still held. The combined check correctly failed. Show each source's
first rollover alongside the strict result. The control experiment also needed
an attached logger to show CPU use and thermal cost.

Code 63 journals one operating sample on the existing service tick about every
30 seconds. The signed reader uses Receiver health. Sweep keeps a single
diagnostic event per instant, with no new radio request, permission or wake
lock. Omit unavailable values and reject stale or cross-run status. An absent
diagnostic leaves RF evidence usable. Verify the exported receipts and bounded
CPU intervals with SweepHealthTest, sweep_gui.py and test_sweep_repeat.py.
Keep independent USB telemetry during attached acceptance.

## December 20 · field.pocket-sweep · final child coverage

The parent can clear before the writer sets a final partial or insufficient
state. A completed file could therefore look fully measured. At archive time
read only the owned recording receipts, write counters and existence of GPS
fixes. Include missing requested sources, interrupted windows, zero fresh
samples and inconsistent writer counts in limitations. Replaying historical
ownership links showed cache-only windows and writer failures. Preserve each
row and allow an ordinary measured stop. Regression cases use synthetic counts
in SweepRecoveryTest. No new permission, schema or raw GPS fields.

## December 20 · field.pocket-sweep · original publication and recovery

In a powered code 61 screen-off run the backend published all three one-minute
dwells, including 18 independently verified members, but the guard could not
confirm the previous association or IP. The recorder kept checking a terminal
failure and discarded that receipt. A separate replay showed that opening an
archive by filename alone could attach a previous file after a failed publication.

Code 63 preserves the exact owner's failed terminal receipt separately from the
verified lease release. It shows the operator recovery path. The existing report
grant suffices. Before attaching the original, check the publication result and
its inner session. Check the journal index session before import and retain a
previous ZIP if any original would be lost or changed. SweepRecoveryTest covers
failed guards, substitutions, unconfirmed publication, malformed originals and
loss on rebuild. No database migration or guard release rules changed. Recheck
automatic publication on a signed run and audit its ZIP independently.

## December 20 · awareness and soak · periodic reads on a large journal

A foreground Home view with no active recording held about 60 percent of one CPU core. Returning to the Android launcher removed the sustained load. The same 500 ms projection also runs for background recorders. In the saved schema 13 journal, SQLite chose the historical observation table as the outer Wi-Fi join input. It scanned sources irrespective of which reference the operator selected. A second query sorted all recording sessions again for every prior run.

On the LE2115 the original Wi-Fi statement took 424–482 ms in four read-only trials. Enumerating selected expectations first and looking up source, address and exact time took 0–3 ms at timer resolution. The writer statement took 44–95 ms with 574 runs and 4–7 ms after grouping sources before the latest-run lookup. Both directions of EXCEPT were empty. These are isolated statement timings. See DEVICE.md for any whole-application comparison.

RC4.41 code 63 retains the current polling cadence, source roles, evidence filters, schema and backend. The newest recording can be awaiting its first writer receipt. A previous writer must not stand in for it. Equal start times use insertion order. Synthetic SQLite tests execute the Android SQL, exercise exact time and role filtering, and compare instruction counts as unrelated history grows. Run `python3 -B -m unittest discover -s tests/e2e -p test_projection_cost.py`. No index rebuild or new permission is required.

## December 20 · field.pocket-sweep rollover proof

The displayed cycle advances with elapsed time. A synthetic run can cross the time boundary with no new child. The parent can seal before an asynchronous child reports insufficient samples or failed writes. To reproduce, keep a valid outer manifest and remove the second pair of sessions, change its measurements to cached results or inject a writer failure.

The offline report now checks ownership, Android child timing, terminal capture receipts, writer counts and measurements independently. It separates callback screen state from measurement time, reports receiver outcomes, and distinguishes a native group spanning a boundary from one that started after rollover. The [acceptance procedure](validation/pocket-sweep.md) explains the stricter opt-in test, its clock assumptions and recovery. Earlier bundles remain readable. No capture settings or synchronization state change during replay.

## December 20 · field.pocket-sweep original integrity

A valid outer checksum protected the bytes of each attachment but did not prove publication, recovery or agreement with the journal. A same-name file survives a refused publication. A synthetic failed receipt plus that valid ZIP reproduced the misleading result. A parent save alone cannot establish an intact native run.

The offline auditor now checks group ownership, terminal publication and recovery, the nested checksums and CRC, requested versus measured channel dwell, stream completion, and beacon offsets against the actual radio headers. A forged timestamp, BSSID, signal, noise or bad-FCS reference blocks acceptance. Earlier captures still give useful counts. The read-only verifier exposes aggregate gaps without extracting filenames or identifiers into the public summary. It uses a temporary local offset index, keeps one native attachment open at a time and requires no phone permissions. The [operator guide](validation/pocket-sweep.md) covers limits and recovery. Live publication evidence is recorded separately in DEVICE.md.

## December 19 · field.pocket-sweep original archive publication

A powered one-pass run saved the complete measured journal and reported a missing original archive. The earlier Termux fixture removed the Python link API but its Linux coreutils link succeeded. Denying both links reproduced the fault. The replacement uses a flushed, closed private file and an atomic no-replace rename when hard links are unavailable. The new backend requires a matching Pocket build. Signature, scheduler, capture scope and storage schema are unchanged.

Eight isolated backend tests passed, including synthetic link denial, a concurrent winner, a preexisting archive, a directory, a dangling symlink, a failed flush and absent platform support. A disposable OnePlus test of the exact functions produced a verified private ZIP, preserved its original bytes on conflict and left no pending file. The original field archive stayed sealed. Recovered files remain distinct. See [field evidence](../DEVICE.md) and [the field guide](validation/pocket-sweep.md).

## December 19 · managed.scan on a slow Android 13 emulator

Two hosted operator runs opened one or two genuine radar panels after a warm Home visit, yet failed before proof of a fresh update. One accessibility call timed out. A clean 1080 × 1920 local Android 13 run passed after the same three preceding workflows. Inspection age depends on runner latency. It cannot establish measurement age at callback.

The two-visit gate now compares the selected signal header with its original temporary observation, requires an advancing platform update from the current visit and checks the 15-second limit at the Android framework read. The UI must still show a fresh managed reading. The unchanged journal check remains in place. Two further visits with a 17-second deliberate delay showed 23 and 44 seconds of display age for samples delivered in 3.44 and 3.46 seconds. No temporary results were saved. This test uses a disposable emulator and logs counts and timing only.

## December 19 · Broadcast identification and delivery checks

A synthetic BLE advertisement identified in Saved lost its evidence in temporary Live on the code 55 tree. The receiving path now projects a bounded public interpretation before it discards temporary payloads. The same vectors exercise Android and Python, including a changed packet on one address, an unrelated beacon, repeated fields, missing bytes and sharing controls. See [packet evidence](validation/radio-identification.md).

Real two-minute OnePlus comparisons on signed code 57 found two Android registrations could deliver the same event with different boot timestamps. Exact database keys and successful writes could not expose that overlap. Code 59 adds bounded, conservative one-to-one checks and counts probable duplicate deliveries separately. Closely spaced ambiguous candidates are retained. Earlier counts remain historical. Registration time alone still overstates effective display-off coverage. See [recording evidence](validation/radio-capture.md).

The upgrade preserved the installed identity, original ordered journal, private saved files, registry and baseline references. Release builds reproduced from an independent source archive. Disposable API 33 upgrades from schema 12 and 13 also retained the synthetic records through a higher-code return to the previous behavior. [Rollback](ROLLBACK.md) remains an owner operation.

A separate 705lite staging copy matched the handset through authenticated read-only sync. A repeated transfer added no readings. Channel timing files supply context for quiet frequencies without creating observations. An isolated Android [timed movement](validation/controlled-isolation.md) export reproduced the same raw medians and elapsed-second means in both historical views. Physical item movement and field verification of a specific model remain separate work.

## December 19 · RC4.36 code 53 candidate

The [field.ble-isolation workflow](validation/ble-isolation.md) uses existing BLE observations and private receipts. Local build, emulator and staged history checks are separate from pending physical acceptance.

## December 17 · Full beacon inspection

Workflow `field.pocket-sweep`. Sweep 5 reads sealed archives in private storage and checks selected frames against the journal. Termux Python omitted the hard-link API. RC4.35 uses the adjacent coreutils binary when needed. Tests cover exact PCAP retention and refusal to overwrite earlier archives. [Viewer checks and limitations](validation/sweep-beacons.md)

## December 17 · Sweep after low battery

Workflow `field.pocket-sweep`. The December 11 low-battery stop left a reservation through five subsequent boots. The original receipt was present on the phone. The Android gate blocked even independent receivers. RC4.34 checks the matching receipt and defers Wi-Fi until safe. [Reproduction, scheduling, installation, tests and rollback](validation/sweep-recovery.md).

## December 17 · Reused USB address

Workflow `usb`. Multiple physical connections on the same boot reused the same Android USB address after charging. Code 45 remembered a boot and device pair indefinitely, so a later connection could be discarded. Code 47 at `ce7ecc6775849c38ffd70434d826fc0b5592a76f` suppresses duplicate delivery for only one second in process. The verified serial, radio identity and active session remain independent checks. Unit tests cover both sides of the time boundary, the same address later, a changed ID and clock reset. [Validation](validation/lora-survey-start.md)

## December 17 · USB attachment and link recovery

USB workflow at `3f87204dfdba62eaac8f61dec8cf9034f1ed87bc`. Prior code 44 detected changed devices on the open form. It had no cold USB launch path. Its client heartbeat checked writes only, so timed-out reads could leave a silent transport labeled listening. The original Android 13 Sweep form waited and canceled without creating a run. Physical Termux reception required turning on DDM1 Serial Console and granting access separately.

Added a system USB entry point, one explicitly enrolled radio, the ten-minute preset, queue-status checks and a bounded reopen through the existing transport. The control screen distinguishes USB replies from RF. The journal keeps the original deadline and segment count. Normal USB host consent still applies. No new Android permission requested. [Reproduction, field evidence, tests and remaining cases](validation/lora-survey-start.md)

## December 11 · Signed beacon decoder field acceptance

Installed the signed artifacts and verified the original database against its online backup. During a bounded sweep, the matching backend and the signed Android application generated 1,009 records from the same received beacons with matching raw offsets, timestamps, addresses, signal and advertising information. The remaining 90 captured frames carried the driver's bad-FCS flag. A cancelled exact-BSSID hold retained its partial capture, and both runs restored the connected managed state. Pocket's saved-results screen opened the cumulative history and rendered an original frame. Independent Wireshark decoding and the checksummed archives verified the underlying bytes. The release artifacts and schema are unchanged from product `44a1f35415c48dc699d0244cfa89d05318a492d4`. [Physical measurements](validation/passive-bssid-evidence.md#handset-acceptance) · [Installed package hashes](../DEVICE.md)

The post-install development checks passed 11 beacon-context and dwell tests, 9 saved-results tests and 9 advanced Wi-Fi tests. The feature catalog validated all 106 workflows. These host-side checks are separate from the handset results above.

## December 11 · Retained Wi-Fi beacon evidence

The earlier root sweep stored tcpdump’s one-line summary and the saved AP row lacked a route back to original bytes. A passive channel hold and an offline radiotap reader already existed. Product commits `bef2bad` and `c5ef7d9` added original beacon PCAPs, live byte-offset cursors and a second exact-BSSID decode across saved sources. `73a4ec5` integrated the history and supervised follow-up into both existing applications. `44a1f35415c48dc699d0244cfa89d05318a492d4` added a paged, read-only frame inspector with per-frame digests, interpreted fields and original bytes for opaque, repeated and truncated elements. The frame reader only accepts a generated capture key, an exact BSSID and a numeric byte cursor. The matching Termux tool identifier is `bf8dc93dd188d81f2db373604a6d9489381450b0885881f7cf5ac4915a21f2bb`.

The 137 Android unit tests and 37 Python discovery tests passed. The advanced Wi-Fi and saved-results suites each passed 9 tests, native streaming passed 7, and simulated recovery passed cancellation, process death and failed association/IP checks. Android lint completed with 302 Pocket warnings and 16 Sweep warnings. The API 33 emulator opened a saved hidden BSSID, displayed its model clue, read an original frame's unknown bytes and SHA-256, and opened the supervised channel hold. A separate live emulator test reconciled all 1,080 raw offsets after restart and verified the sanitized export. All radio input for these tests was synthetic. The OnePlus was left available for the owner's survey. [Acceptance and evidence limits](validation/passive-bssid-evidence.md) · [Candidate hashes](../STATUS.md)


## December 10 · LoRa survey entry and consent

Product `c105839069be10344e17ee3fe5778a35243a8095` extends the receiver after checkpoint `40e5062361422b9bc7922fb7dd862913c89e2e44`. Home and Sweep now share a bounded attach-and-grant flow. Detection, USB permission, verified handshake and fresh RF have separate states. The all-interface Sweep continues its reviewed configuration after USB permission. On the Acer the 136 Android unit tests passed, including three new USB regressions. All 28 Python discovery tests and the SQLite online backup check passed. Lint reported zero errors and 302 Pocket warnings and 16 Sweep warnings. The Meshtastic SDK 2.7.11 independently checked the wire fixtures and synthetic transport including fragmentation, reconnect and changed-radio rejection. The clean second build matched both unsigned APKs byte for byte.

The Android 13 emulator exercised the Home and companion controls, rotation, return from background, a real 120-second deadline, cancel and retry. The journal retained its original receiver-run count with USB absent. The mesh workspace and camera test also checked five synthetic packet deliveries with two plotted measurements and a real Android framework Wi-Fi scan on the emulator. [Physical boundary](../DEVICE.md) · [Operator flow](validation/lora-survey-start.md)

The final debug build also ran the existing all-interface Sweep regression on the isolated emulator. A synthetic run exported 48 observations and 13 session events, reconciled its ZIP and reopened it after a cold start. The saved-result automation initially landed on Equipment map after a page scroll. Test-only commit `a6e75df` selects the actual accessible Saved results control. The repeated check reopened the sealed partial receiver outcome and its original critical-battery reason twice. No physical radio measurements came from these tests.

The owner signed the code 43/3 pair. The physical OnePlus update, APK readback, both first-install times, new private backup, integrity check and independent comparison of all 1,290,157 original records passed. The signed Sweep shortcut opened the receiver and exercised a live USB recheck and canceled an empty wait without creating a survey. Actual receiver enumeration and RF remain open. [Signed handset receipt](../DEVICE.md)

## December 10 · offline collection and retained detail

Reproduced the inconsistency between the handset preflight and peer-gated advanced/recurring paths. Reused the tested local watchdog and added a scope-specific guard for channel holds. Fixed the recurring slot delay, long-dwell scheduling and timeout. Added a companion rather than a second receiver service. Reproduced and fixed a projected BLE key mismatch that could prevent opening an original record; retained the exact journal key beside the deduplicated render key. Isolated Android 13 testing also caught a read-only SQLite transaction error during archive generation. The corrected exporter reconciles append-only child watermarks while letting other sessions write. Serial directories, verified local ZIPs, capability reference and receiver-specific raw fields are in [the acceptance record](validation/pocket-sweep.md).

The December 10 API 33 run exposed an address-case mismatch between an original observation and the indexed transmitter-history filter. Companion `fbb21af` normalizes the lookup while preserving the original evidence. The regression enters from a radar point, checks a lowercase address, browses more than 40 records, then exports and independently reconciles the run. The controlled emulator produced 47 observations and 12 receiver events. Published recorder `bc18d27` (embedded build ID `0dc4ae8`) and companion `fbb21af` reproduce independently from a clean Git archive. The 0.1.1 owner kit reuses an existing correctly signed code 42 recorder after verifying its certificate and payload.

## December 10 · production package installation and recovery verification

Installed owner-signed Pocket RC4.29 and Sweep 0.1.1 after verified on-handset backups. The signed package SHA-256 digests are `73a50b21ec08e30e7f51e5b95eaf9553237d10175dfc3d05c81c8d1af4b976ee` and `07b9337ddb518f9cf5e653ee500374a94250a21b41f05d747bcd0508250433f7`. The radio was managed at installation. A previous recovery timeout had left a guard on disk; its original failure record was retained while the established recovery utility independently verified the connected starting state. The full existing database matched the pre-install snapshot. Operational records and device addresses stayed on the handset. [Handset results](../DEVICE.md)

The hosted API 33 operator gate missed an off-screen Home projection on a 1080 × 1920 viewport. This reproduced on the Acer emulator. Scrolling to the summary revealed its actual sequence, and both Home → Live visits then displayed distinct framework Wi-Fi readings while the durable journal stayed unchanged. A second hosted run failed while locating Operator context after a cold launch. The test now waits for Home navigation and the rendered controls before searching. A run also caught a partial SharedPreferences XML during save; the readback retries a transient parse/read error for up to three seconds and still fails on a persistently unreadable receipt. On the 1080 × 1920 profile its numeric keyboard also covered the first individual dwell field. The timing test now verifies each entry and dismisses the keyboard before selecting the next field. The isolated AVD's AOSP Keyboard also requested contacts permission while entering coordinates, displacing Pocket. The fixture keeps that permission denied. These test changes leave the owner-signed APKs untouched.

## December 10 · configurable beacon listening

On the installed handset the longest Home preset spread three minutes across twelve frequencies. A 180-second dwell on each channel would have exceeded the previous fixed five-minute deadline. Commit `dc05c4d` carries a bounded schedule from Home through the existing collector and its local watchdog. Timing begins at the capture process’s listening acknowledgement. The per-channel receipt and existing beacon journal survive early cancellation. Live counters use the matching session. A partially heard channel does not count as a completed dwell. A quiet interval can still have valid timing. Saved results and exports retain the schedule and completed timing receipts.

The first Android 13 emulator pass exposed a numeric keyboard obscuring the review action. After resizing the editor the operator could edit an individual channel and open the review. Commit `60e06e8` adds a bulk zero value so the operator can configure a single long channel without changing eleven rows individually. The test also checks that an empty schedule cannot start.

An independent check of the earlier owner-operated quick run on signed code 40 found 307 verified beacons over two channels and verified restoration to the original connected state. The extended code 41 timing was measured with a synthetic receiver on the Acer. Its signed on-air check remains open. [Build and regression evidence](../STATUS.md) · [Physical steps](../PLANS.md)

## December 10 · owner-signed phone-only survey update

The physical OnePlus received the code 40 APK and matched Termux backend in place after checked backups of its database, private files and settings. Android retained its original installation time and continued to grant the existing Termux command permission. The production handset preflight confirmed that the local restoration tool was available and the starting Wi-Fi link was associated with an IP. [Installation and acceptance receipt](../DEVICE.md)

## December 10 · phone-only passive beacon survey

The owner pressed the Home root survey button on signed code 39 and received an alternate-interface IP error. Fresh handset callbacks confirmed matching tools, root access and a working managed connection. The saved Bluetooth peer was unavailable. Home and recurring jobs had shared the same network prerequisite.

Product `273e7ec` gives one explicitly confirmed Home beacon survey its own local recovery policy. The collector holds its existing exclusive lock, records the starting managed state and verifies the watchdog’s process identity before Wi-Fi changes and between dwells. The watchdog can restore if the collector exits or is stuck. Its receipt is written beside the saved survey and can be reopened after the backend returns. The peer-gated collector still serves scheduled jobs and single-channel holds.

Physical read-only preflight returned ready on the OnePlus. Automated fault injection exercised cancellation, collector death, an accelerated deadline with a frozen owner and a failed reassociation. The new receipt semantics passed saved-site import and duplicate protection. The disposable Android 13 upgrade, independent SQLite backup and two cold launches preserved the fixture. [Release evidence](../STATUS.md) · [Remaining hardware tests](../PLANS.md)

## December 10 · longer root Wi-Fi surveys and local recovery

The installed release offered five seconds per channel for a twelve-channel sweep and two minutes on a single channel. Cycles always dispatched the two-channel quick plan. The new durations initially failed the native allowlists. Commit `60be898` carries the selected plan from Home, Advanced Wi-Fi or a cycle to the existing guarded collector and records the requested dwell separately from measured coverage. A simulated loss of the peer after the first fifteen-second dwell stopped the twelve-channel plan, preserved that dwell, and suppressed automatic inventory import. Wired setup reads local neighbor-cache candidates and saves only the selected peer after a successful interface-bound probe. Home checks the Bluetooth lease only when the saved peer uses that transport.

On the API 33 emulator, the open Home duration menu disappeared within one ten-second refresh period. The cause was the periodic reconstruction of the entire Home view. Commit `7920540` refreshes the readings and battery widgets in place. The regression leaves the picker open across a full refresh, then waits through another refresh after selecting a duration. [Release verification](../STATUS.md)

The owner-signed code 39 update and the matching 27-tool backend were installed on an idle LE2115 after a private SQLite online backup and checksum-verified files and preferences archive. Post-update readback compared every original field in 26 tables. The app received fresh compatibility and readiness callbacks. The saved Bluetooth peer was unavailable, no wired IPv4 alternate was present, and the driver stayed in managed mode. A timed field run remains open. [Handset receipt](../DEVICE.md) · [Rollback](ROLLBACK.md)

## December 10 · historical source reconciliation

The OnePlus showed two literal Home references and a third reference linked by a recorded grouping edit. The old reference picker required a second choice and the radio grant callback did no work. The new Home flows, canonical baseline projection and station cursor checks address those cases. The 1.1 GB handset backup also reproduced a slow cumulative scan with a full temporary sort and repeated Android cursor-window reads. Product `8a3dfd1` pages by original timestamp and row ID. The field-history sync contributions are `2234486` and `fe09136`. MeshDeck `59dbaa2` serves verified originals and separate registry confidence. [Workflow and acceptance](validation/home-history.md)

The owner-signed in-place update preserved schema 13 and passed field-by-field readback for 24 original tables. The operator accepted the Android USB prompt after a single Home start. A 38-packet receiver session ended from the Home stop control. All 104 ingestion rows appeared on the private station, including three fresh packet events, three corresponding observations, and 24 GPS fixes. Owner-enabled automatic local export was then validated with a second two-minute run. Its 42 journal records and 22 fixes reached the station automatically. A signed Home root preflight blocked before monitor entry when the alternate link was unavailable.

Hosted emulator runs `48565864505` and `48566734890` reached Stop and save, then timed out waiting for the cycle button to be visible. The test now waits for the stopped run's receipt and scrolls to the Home action when reopening it. The full operator-context workflow passed on the Acer's 1080 × 1920 API 33 emulator before and after the edit. The viewport timeout was intermittent. This change is confined to the test harness. [Cycle regression](../tests/e2e/operator_context.py)

## December 9 · passive Wi-Fi transmitter roles

The source audit identified beacon-only sweeps, BSSID-group RSSI in legacy PCAP reports and infrastructure station rows missing from registry previews. The bounded metadata hold landed in `48d5439`. Physical tests exposed incomplete Qualcomm tune text, a bandwidth-dependent client visibility gap and Android refusing an unprivileged interface-bound ping. The corrections in `aed5deb` passed repeated completion and cancellation tests. The saved-results emulator exposed picker assumptions about the export destination and initial report-tree selection, corrected in `f81f5a1`. The three Around me views landed in `3859bf8`. Product `2e4805b` preserves reviewed station evidence across imports of older previews. Independent builds and both private field-export ZIPs verified. [Evidence and procedure](validation/wifi-roles.md)

## December 7 · guided Home experiment

Hosted run `47976541429` stopped during the earlier operator-context import workflow. After selecting a synthetic file a second time, the emulator still reported Android DocumentsUI as foreground when the test tried to confirm Pocket’s review dialog. The harness now waits for picker dismissal and for the expected preview before confirming. One bounded retry only selects the same exact synthetic file if the picker still displays it. The complete import, cancellation, duplicate and conflict workflow passed at 1080 × 1920 and 1080 × 2400 on the Acer. The change affects the engineering harness only. [Regression](../tests/e2e/operator_context.py)

Hosted run `47978764522` reproduced the open picker. A local receipt-import failure exposed the search field, search-history row and actual file row sharing the same filename. Inspecting the API 33 DocumentsUI hierarchy showed that only the actual file is under `item_root` in the directory list. The shared picker test now selects the exact filename inside a document row and verifies the picker returns. The synthetic station receipt passed digest rejection, verified import, duplicate re-import and cold readback. The operator-context regression passed with the same picker. [Picker regression](../tests/asset_registry_emulator.py)

The site-profile regression reached the overview but retried the Home-only launch control when a previously scrolled overview placed Search outside the viewport. Verifying the destination activity before scrolling to the requested action restored the test. Site creation, rename, saved note, cold readback and the imported-reference restriction passed on API 33. [Site profile regression](../tests/e2e/site_profile.py)

The live-identity test looked for the off-screen radar heading after the Live tab had opened. The visible Expand radar control confirmed navigation and the complete accepted-versus-new review passed. The asset-discovery test assumed Files always saved registry exports to the Download root. Readback found the correct file in the previously selected subdirectory. Resolving the unique generated filename under the local picker roots preserved the exact file-content check and the subsequent undo and restart checks. [Live review](../tests/e2e/new_identities.py) · [Registry readback](../tests/e2e/asset_discovery_gui.py)

The cumulative-places test made the same directory assumption. It now reopens the selected export and scrolls to the Signal chart action in Live. Its full GUI workflow passed with independent backup and restore, rejection of conflicting history, held-out comparison, preserved raw rows and searchable evidence. [Location workflow](../tests/e2e/nearby_locations.py)

The code 35 product is `6881cf95d23ee0ccdd9a5277d35ca0bbbe69e566`. All 129 JVM tests across 27 classes and Android lint passed locally. Two independent unsigned release builds produced identical bytes. On an isolated Android 13 installation, the code 34 to 35 upgrade retained a synthetic observation, receiver journal event, asset and export state through two cold starts. The comparison regression seeds known cumulative action patterns, runs the actual analysis through the GUI and independently reopens the resulting private ZIP. It checks source and address roles, cache and timing exclusions, measured signal statistics, GPS and local Bluetooth counts, prior Home and registry evidence, candidate review and every member checksum. [Comparison regression](../tests/e2e/guided_home_comparison.py)

The standalone private export verifier reconciled 102 synthetic raw observations, six receiver events and all six single-window comparisons. An intentionally altered per-source total was rejected even after recomputing valid ZIP-member checksums. On paused and aborted exports, the verifier checks all raw rows and labels the limits of reconstructing multiple segments from their shared recorder list. [Independent verifier](../tests/e2e/verify_guided_home.py)

RC4.25 supplied the radio recorders, cycle lock, separate Classic window, GPS-only mode, operator annotations, site history and exact identity verification. The earlier enrollment guide had three transient 30-second windows. The new flow composes six confirmed recording stages, links each segment to its actual source sessions and keeps candidate decisions outside the registry. During emulator navigation the first Home button used a row-only layout helper directly on a vertical card. The control occupied blank space and could not be selected. Placing it in a standard action row restored the accessible label and touch target. The API 33 GUI regression follows the Home button through recording, interruption and verified export. [Validation and limitations](validation/guided-home.md)

## December 7 · signed installation and annotation dialog on shorter screens

The signed RC4.25 handset update passed in-place package verification and post-update comparison against the protected backup of 224,456 observations. The original contents of all 24 checked tables and the private files and preferences matched. The device ledger records the signed digest and physical coverage boundary. [Handset receipt](../DEVICE.md)

On signed product `9fca746b324c6f5093a9d03c2370c5f94ee5f111`, the Home preset and cancellation passed on the OnePlus. A separate picker import accepted ten reviewed entries. The candidate filter showed five and all ten matched the source after a cold launcher restart. Bidirectional SQLite comparisons found zero changes to the five checked equipment and site tables after the import. The next hardware check is a bounded mixed-receiver cycle with measured source counts and a restoration receipt. [Operator guide](validation/operator-context.md)

Hosted run `47922000963` passed the export test, then its UI test lost the Save annotation button immediately after typing a synthetic subject. The same failure reproduced on a disposable 1080 × 1920 Android 13 emulator. Its view tree showed the keyboard open and no dialog action row. Dismissing just the keyboard exposed the normal Android Save button. The test now checks the entered text, dismisses a visible keyboard and uses the labeled dialog button for both live and historical annotation. The corrected workflow passed at 1080 × 1920 and 1080 × 2400 with private store and journal reconciliation. The signed product is unchanged. [Regression](../tests/e2e/operator_context.py)

## December 7 · all-receiver cycle shortcut and operator-supplied intervals

On the previous release the cycle was under Live and selected optional receivers individually. Survey records and asset enrollment had no dedicated intervals for recording firsthand equipment context or keeping owner-nominated hypotheses distinct from verified equipment. Product `d1111dc9279b73a68a75eadede295de5f543d023` introduced private atomic storage, typed provenance, a checksum-protected optional analysis-export member and conflict-safe import logic. Product `9fca746b324c6f5093a9d03c2370c5f94ee5f111` added the GUI, shared Home and context cycle settings, optional receiver selection, permission handling and coverage readback. Opening the Home setup shortcut starts no receiver. The existing service still owns scheduling, the USB receiver and blocker receipts, the root acquisition path and its restoration safeguards.

A disposable Android 13 run opened the Home shortcut, selected all interfaces, read the missing USB state, chose a 15-minute interval, and started and stopped the foreground schedule early. Independent UI and preference checks found the same run from Home and context. SQLite confirmed sealed BLE and managed Wi-Fi sessions linked to that cycle. An annotation launched from the stopped cycle receipt retained its exact measured wall-clock bounds. An unavailable USB radio produced partial coverage. The guarded-cycle test retried a blocked location twice and recorded zero native observations. SAF import exercised preview, cancellation, duplicates, conflict rejection and cold readback. An exact registry reference resolved by asset ID. The synthetic annotation never created a verified identity or RF row. A separately opened private analysis ZIP reproduced both fixture entries and original checksums. Default and diagnostic ZIPs omitted both entries. Tests now cancel DocumentsUI correctly when the keyboard or a remembered subdirectory consumes the first Back action.

All 125 JVM cases passed across 26 suites. Release lint completed with zero errors. The advanced Wi-Fi, native stream and radar SQL regressions passed. A disposable code 33 → 34 in-place upgrade preserved both synthetic journals and the asset across two cold starts. The SQLite online backup reopened independently at schema 13. The code 34 workspace and clean source archive produced identical unsigned APK bytes. Physical archive review, staged-file readback and outstanding handset tests are in the device ledger. [Operator workflow](validation/operator-context.md) [Device acceptance](../DEVICE.md)

## December 7 · signed saved-link field test and disposable Wi-Fi reentry gate

Code 33 opened Device ID and Find on real hardware, displayed a dated Android Wi-Fi RSSI for an enrolled access point and displayed insufficient evidence for a quiet enrolled BLE interface. The protected in-place update, guarded Bluetooth-link check and data readback are documented in the [device ledger](../DEVICE.md).

Hosted run `47904594153` ended before a fresh framework radar point could be verified. The previous run had tried to close an observation panel that had never opened. The older test passed on Acer at both viewport sizes and after the same export and receiver tests. It reproduced the hosted assertion on disposable Android 13 with system Location disabled. The hosted failure provided no OS prerequisites or AP counts to identify its precise cause. The revised fixture provisions Wi-Fi and Location, waits for Android readiness, opens the expanded radar in the same Activity, and checks the actual detail panel on both visits. It still requires recent readings with distinct timestamps and an unchanged durable journal. Failure output distinguishes framework APs, scan requests and opened detail panels. Acer verified two fresh readings starting with system Wi-Fi and Location disabled on the fixture, then repeated both Home → Live visits at the full handset viewport. These are virtual Android framework measurements. [Regression](../tests/e2e/live_wifi_reentry.py)

## December 7 · existing paired recovery peer

The signed RC4.24 phone initially had root, recovery, capture tools and all managed Wi-Fi stages verified, but no working IPv4 path over its saved Bluetooth pairing. Android showed Internet access enabled. Reconnecting the existing iPhone IP profile and requesting the paired transport produced IPv4 and a verified reply from the previously saved peer. The Home cycle retried the 15 m location gate eleven times. It recorded zero native beacons while the combined uncertainty exceeded that footprint. On the operator's authorization Home was changed to 25 m. The saved centre and uncertainty matched their previous values exactly. No registry record changed as part of this adjustment.

RC4.24.1 moves the saved-link check to the cycle form, preserves the user's explicit per-run consent, and reuses the bounded Android PAN service. The tests exercise missing bridge permission, a verified or unavailable peer, non-Bluetooth alternatives, short leases, recovery guard ownership and the current receiver location. Pressing the setup button does not request a capture. The previously connected bounded Bluetooth request stays in place when extended. All 121 JVM tests and release lint passed. The focused API 33 foreground-cycle workflow passed on the disposable emulator. Two builds reproduced unsigned SHA-256 `236534bbffc3563b0faf59ba738d88073f114d4f11bcd0260b6eadab496ecc9c`. The signed code 33 installation retained 224,456 observations. On the OnePlus the new button reported an unavailable saved link, consistent with the independent backend check. The previous signed build also retried a verified 25 m Home position with the alternate interface unprovisioned. [Cycle guide](validation/nearby-rounds.md)

## December 7 · RC4.24 identification, Find and guarded cycles

The rollback checkpoint is `bd01ea1cca86fcfc8b830b24ac976a7c9328c50b` and the previous installed product is `dce0e48579459ee9b50c6b236112ef1b96c562e0`. Commit `5d30659` added the Device ID tab, independent record checks, repeat-cycle controls, Finder smoothing, room samples, local floor plans and shared live/replay analysis. The public-advertisement cohort preserves each original identity. A real observation archive supported filter tuning. All examples, tests and screenshots in the kit use synthetic identifiers. The physical archive, station addresses and GPS coordinates stayed private.

Commit `e47d6bf4c28433eb4a1da1c11d4f8edbb1601ff7` corrected the guarded native cycle. On code 31, an indoor receiver checked a GPS footprint once, consumed the interval and stayed in managed mode. Code 32 retries while a safely bounded slot remains and verifies a recent fix again before dispatch. The screen separately reports the missing location, backend, peer, managed or recovery prerequisite. Timed-out checks and receipts from another cycle cannot start a capture. Original PCAPs and beacon ingestion use the same validated path. Backend source ID `df3ef70d0e31ec35fc21e6c8dace4735afe7f5bdc7de24e07efddf12216b8874` is unchanged.

All 119 JVM cases across 25 suites passed. Release lint reported 279 warnings and zero errors. Native stream, advanced backend, radar SQL, version guard, backup, 14 Python end-to-end unit cases and the 97-workflow feature catalog passed. The disposable Android 13 app proved exact-match rejection and confirmation, two interfaces grouped through restart, a changed-name conflict, live Find, room sampling, and a recorded Find replay. A separate foreground-cycle test kept a blocked slot available across repeated real service ticks, showed zero native measurements and reopened saved selections. A code 31 → 32 debug in-place update preserved an independently reopened schema 13 backup, journal rows and asset data through two cold starts. The working tree and a clean source archive built byte-identical unsigned code 32 with SHA-256 `9757fef569259fb5ff12739afede10dd798adb968bed1ed6235139ef6f7c68ed`. The owner kit contains the measured build, owner-only signing wrapper, acceptance instructions and synthetic previews. [Finder field cases](validation/device-finder.md) [Cycle field cases](validation/nearby-rounds.md)

## December 7 · physical RC4.23 update and playback

The handset verified its owner-signed code 31 upgrade, original installation time, protected backup, database integrity and unchanged table counts. A two-source archived recording reconciled with SQLite on the actual device. Its peak interval rendered eight symbols and replay preserved the original observation journal. The two active radio recordings were saved before the upgrade. Hosted workflow 47876099153 and a local reproduction stopped at an off-screen “Signal radar” navigation label. The revised API 33 test opens actual rendered Wi-Fi symbols on two successive visits, verifies newly dated fresh measurements on both and checks that temporary monitoring added zero persistent rows. The focused test passed locally. [Package and acceptance receipt](../DEVICE.md)

## December 7 · recorded signals and location evidence

Products `fa3dcdc`, `2a6f980` and `dce0e48` add operator-confirmed equipment positions, the shared signal history display and trace-to-journal drill-down with searchable field definitions. The release passed 107 JVM tests across 24 suites and Android release lint. The API 33 graphical walkthrough passed for both replay and Live, dated field explanations, background return and equipment positions. The Overview pin regression also verified exact-address search, a radar symbol, cold readback and reversal. Two independent builds reproduced unsigned SHA-256 `cb8563c383010def26f79ff69dc4b05bbe61a69de25a46de377f80cfb2fd9c55`. The independent local historical check exposed a partial-bin overcount and verified the correction at 471 playheads. A further 30-minute virtual-clock stream retained 8 sparse mesh records and 30 managed Wi-Fi records in the final 15 minutes alongside 8,971 eligible BLE records, with zero lane evictions. The original records stayed local. The native-stream, saved-results, radar SQL and backend checks passed. [Reproduction and field cases](validation/signal-history.md)

## December 7 · physical Home consolidation

On the OnePlus, owner-signed RC4.22.3, code 30, reported SHA-256 `7b29d330105b70004a928041c5e5865b93ac22103c606224aa027b12ea664eec`. The reviewed build originally identified product `3a3250b0b0ebfd3a49b695162e5a391d979729bb`. Published product `d7de7e2efdcc00680ccca1aab1e5e1bf4a310719` has its identical complete Git tree. A clean archive built with the original DD_POCKET_PRODUCT_COMMIT reproduced unsigned SHA-256 `139f7f425c77033e2feeb4d7929e67f91dcf04554e0b6227c6b4a72b3197ccf1`. The on-device location picker showed Home and Car. A later independent read found 104 explicit Home catalog assignments, one separate legacy Car link, the owner-reviewed Acceptance group under Home and the saved Home GPS opt-in. Catalog assignments include snapshots. A real geographic boundary-crossing test and post-reboot review remain open. The local group and GPS Android 13 scenarios passed. Hosted run 47864372363 failed on the mesh camera fixture's stop-control lookup during refresh. The release suite's Android recorder preset and moving-screen tap are explicit regression targets. [Handset readback](../DEVICE.md)

## December 7 · Home grouping, GPS defaults and the coverage-cycle chooser

Physical code 27 reproduced two distinct workflows for selecting a site and selecting a receiver footprint. The owner confirmed the Acceptance site and the active indoor session both belong to Home. Read-only checks found one Home footprint, two Home references, four location revisions, 99 Home catalog items and a separate 39-row Car link. The app had no way to group the sites in a single reversible operation.

`84215c4` adds opt-in whole-survey GPS contribution with continuous valid local receiver fixes. `32fb936` exposes existing baseline sites inside coverage-cycle setup. `3a3250b` adds a single reviewed group revision, source-scoped reference lists and two-level selectors in Baseline Manager, Live and Inventory. The group edit preserves the original assignments for historical readback and undo. The GPS recording choice survives browsing a different location. The API 33 GPS workflow exercised two bounded native Android foreground recordings with explicitly synthetic observations and fixes. The grouping test independently compared journal, site link, expectation and reference counts across editing, relaunch and undo. [Procedure and validation](validation/cumulative-locations.md)

## December 7 · owner-signed RC4.22 field upgrade

Product `f79e2bdb53f9547ca6b8423ee94615f7309a7d36` passed independent unsigned builds with matching SHA-256. Installed code 27 matched the owner-signed APK. Original journals and equipment records were compared with the pre-install online backup after opening the Home catalog. The first catalog read added 11 derived legacy report receipts. Home integrity and SQL concurred on zero assigned Home surveys, and 99 historical items were selectable. API 33 covered a reviewed multiselection, an inverse edit, cold readback, verified export/restore, reboot, and a 200,013-row fixture. [Release evidence and operator steps](validation/cumulative-locations.md)

## December 7 · cumulative Home and historical evidence

The independent review correctly identified that merely linking a historical survey did not project its observations and that live site evidence required recent state. The new historical path reads original survey observations independently of the live visit guard. Keep operator-reviewable assignments, site expectations, registry identity, ownership and historical familiarity separate. Checkpoint `024a01b` retains the multi-receiver UI and recovery-cycle changes.

Synthetic GUI review exercised mixed receivers, a missing field run, cache and duplicate exclusion, membership-only snapshots, reviewed assignment, undo, duplicate-free restore and cold readback. The Acer reconciled the private 187,722-row observation export. An isolated emulator reproduced the four source totals from a de-identified projection. Separately, the physical code 26 registry export matched its reopened private database. [Detailed evidence and limitations](validation/cumulative-locations.md)

## December 7 UTC · permanent station pull and field screen

An additional end-to-end first-import test used the real OnePlus and a disposable copy of the original six-row database. The dry run predicted 26 missing rows. The installed CLI imported 26, completed three legacy packet relationships, and independently verified all 32. The repeat transferred zero archives and inserted zero rows. The scheduled production check also remained current throughout.

Checkpoint `67d1410` preserves the previous handoff. `049cb1a` adds the archive pull, official MeshDeck CLI, readback and timer. `f0669ba` adds the operator screen and phone shortcuts. `70e94e4` adds demand-driven, read-only live handset counters. `1d2d0b4` provides the guarded legacy rollback. The timer was enabled after a dry run, live run, duplicate and refused-connection exercise. The original conversion example covered only 13 packet/fix pairs. Three earlier packet rows shared exact stable IDs with sealed raw records but lacked the GPS reference, packet ID and path. We backed up and repaired those fields with readback, then restored them byte-for-byte on a disposable copy. A phone SQL probe found Android system SQLite lacks JSON1. The handset reader now uses existing indexed columns and individually labels cached rows. Original services and Observatory working-tree fingerprints were rechecked. [Reproduction, results and limitations](validation/pocket-station.md)

## RC4.21.1 owner signature and corrected inventory evidence

The owner signed product `9a8e3c3`. The release verifier checked alignment, package identity, version code 26, the public certificate pin and every file against the reviewed unsigned build. The resulting APK has SHA-256 `73ff750419e1c99fbe676c9dcb97ea27c12ff76ce2f64cc674bcf5518f3a539d`. Wireless ADB reached the physical OnePlus with its original code 25 package and no DD Pocket foreground service. That connection closed during the ADB attempt. Ordinary authenticated Termux SSH verified the staged Downloads APK and the code 25 package before the update.

On the owner’s installation request, the Acer transferred the 2,082,086-byte signed artifact into Termux private storage. The operator-approved package update used the repository-matched `apkinstall` helper after checking for an active DD Pocket service, native lock or pending recovery. Android returned `Success` and reported `com.digitaldropkick.pocket.internal`, version `0.6.0-rc4.21.1`, code 26. The original installation time matched across the update. An independent non-root read of the installed base APK matched the signed SHA-256 above. The handset registry correction and its subsequent readback remain open.

The owner identified one previously disputed access-point BSSID. The private analysis now assigns its 34 historical Wi-Fi records to the observed access point. Its previous personal-phone association was excluded from the scoped equipment counts. The original ZIP and both import source documents are retained with checksums. All 111,156 historical rows reconcile. Removing the assignment from the physical registry and confirming the independent phone client and Bluetooth records after cold restart are separate acceptance steps. One unrelated proposed ownership conflict remains unresolved. No registry assignment was applied from the private review files. The inventory suite passed 11 tests, the private archive suite passed three and the 82-workflow catalog passed. The hosted Android gate stopped while waiting for the signed synchronization confirmation. Repeating that workflow on the local Android 13 emulator, at both display sizes and in the full release sequence, verified the acknowledgement, digest and restart readback. The full 12-workflow release GUI suite subsequently passed on the Acer AVD, including inventory import, typed assignment, cold readback, historical site comparison, export and reversible undo. Two GitHub runs, 47736972150 and 47744319260, stopped on different confirmation checks for a signed synchronization receipt and a verified Analysis Export document. Both workflows passed in the local suite. Hosted validation is still open.

## RC4.21 owner inventory and field handoff

Checkpoint `51d79d68637fc147f3ec3b7fc195f68f207381d6` preserves RC4.20. Collector `2faa8d1` and Android product `a8dd771ba7426315d1665ae7064e14718c136d2f` implement strict configured-peer reads, role-scoped comparisons, explicit bulk review, undo, manual device settings, site visits, immediate site comparison and accessory slot markers. Protocol histories and the original collectors continue through their existing paths.

Seven real inventory sources returned hardware data. Source availability, SSH aliases, owner confirmations, two assignment conflicts and full identifiers are in protected local files on the Acer. One target answered with the independently confirmed host key but rejected the existing login. A reviewed operator fallback was supplied. Private owner-provided infrastructure data contained 20 internal leases and 25 internal ARP entries. The local journal index verified 99,842 combined-export rows, 11,314 additional distinct rows and 85,574 overlapping occurrences from 28 Android survey archives. Four home AP identities and 60 home BLE advertising identities were independently scoped to owner-attributed sources. Repeated sightings stayed separate from ownership and association. No synthetic records entered field storage.

Ten inventory regression tests, 81 Android unit tests, six radar projection checks, the backend contract and four-format PCAP checks passed. Android lint completed with zero errors and 189 warnings. API 33 emulators exercised exact inventory selection through SAF, source failure detail, client-role correction and reversal, fresh site history, cached-row exclusion, cold restart, registry export, Easy-Switch entry/cancellation, radar first-sighting filtering and independent complete/incremental/diagnostic ZIP inspection. The immediate schema 13 → 13 debug upgrade preserved both journals, the registry asset and empty export cursors across two starts. A fresh source archive reproduced the unsigned release SHA-256 `14d306c309939a51f8a014cc9f16cdfba69bc6d7f172a90d2dcd60b45c92fe77`. Backend v1 remained `df3ef70d0e31ec35fc21e6c8dace4735afe7f5bdc7de24e07efddf12216b8874`.

After owner signing and explicit approval, the OnePlus in-place installation matched signed APK SHA-256 `0ec665b0f0b6e2ac8e378f3db0c1bdbd92a40dc2de94022c2a9206e85c683c81`. A protected online pre-update backup passed integrity and matched the 17 selected live counts. Following launch, the same counts included 160,241 observations, 2,799 session events, 33 equipment assets and 17 exact identity assignments. Schema 13 passed quick check, the radio stayed managed and both collector counts were zero. The private review file passed the product’s compiled release validator on the Acer and a handset SHA-256 comparison. The 37 proposed identities were not applied to the physical registry. Physical registry application, site comparison and numbered slot evidence remain pending. [Operator workflow](validation/asset-discovery.md)


## Source provenance for the installed APK

The signed application embeds product identifier `a8dd771ba7426315d1665ae7064e14718c136d2f`. GitHub's commit email privacy check required publishing the equivalent changes with the account's established noreply identity. Published product commit `9d0f1d9da7437c77eb7e41b089e9d2210d33e05c` has the identical complete Git tree `aec5acc484f7749cd88e812900b243592d5b8719`. Collector `2faa8d1` likewise corresponds to published `0f793043e459dce508c95f0f2991a48a9c128939`. No force push or privacy setting change was involved. To reproduce the installed binary from the published source, check out the published product commit and set `DD_POCKET_PRODUCT_COMMIT=a8dd771ba7426315d1665ae7064e14718c136d2f` for the documented unsigned Gradle build. Compare the result to the unsigned digest recorded above. The installed public signature and APK digest remain independently verifiable.

## December 6, 2026 · RC4.20 handset installation

Owner-signed product `d4ce2a0a1dc121c149f0c5f5f32b4dae39704d6d` passed signer, signed-entry and package checks. Pinned Termux SSH reached the LE2115. A protected SQLite online backup passed integrity checks and agreed with the 26 selected live table counts. The in-place installer returned success, Android resumed the command center from its launcher, and the installed code 24 APK matched the signed SHA-256 `0f478fb301368f56b900d514eeff3f8210525bf3285114bfe29b2aba8986fdd9`. All 26 counts matched after launch. Source schema 13, backend fingerprint and managed driver mode were verified. The operator took the screen for the first physical ZIP and identity review. [Handset measurements](../DEVICE.md) · [Rollback](ROLLBACK.md)

The Acer had completed all eleven emulator workflows. Two GitHub-hosted runs stopped on different screens. One viewport ended at the site coverage heading, above the count under test. The other failed to reach the complete analysis form from Home. Commit `4f3ed803b30dbe508265d930132ea8c09e13a9d5` checks the destination before retrying a Home tap and scrolls the coverage card into view. Both complete affected workflows passed on separate compact 1080 × 1920 API 33 Acer emulators. The hosted rerun remains independent of the verified signed installation. [Coverage run](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47718030824) · [Export navigation run](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47718635748)

## December 6, 2026 · rolling evidence exports and first sightings

The starting worktree was `fee0cf04ffc335a5d3e55a9c809c4f1c11c5287a` and the installed RC4.19 product was `b42ded91c59c001456fa47b35c68b5b35bde3019`. The preceding release exposed complete, incremental and diagnostic exports. Its arrival marker only tracked the current viewing window. The requested daily operation needed a collection-time selector, consistent redacted aliases and comparison against earlier saved evidence.

- First-sighting commit `9888a083680231800c5165621805a7ef77414191` reuses the shared environment projection and local registry. Only an unclassified fresh exact identity without an earlier saved measurement or selected-site expectation enters the review list. Previously cached Android Wi-Fi and mesh MQTT deliveries are excluded from prior measured evidence. Case-normalized BSSIDs from both Wi-Fi receivers can corroborate each other. A client MAC has a separate role. The emulator classified one identity from Live, saw it leave the review list, then cold-read its familiarity assignment.
- Export product `d4ce2a0a1dc121c149f0c5f5f32b4dae39704d6d` adds a default daily ZIP and four alternate durations. Shareable fields use repeatable, installation-private aliases for exact identities and equipment. Originals, personal labels and linked native captures have separate privacy controls. A synthetic first run exposed a SQLite comparison-affinity error that yielded no rows for populated windows. Explicit integer bounds and independent count reconciliation corrected it. Tests passed for included and excluded boundary times, an overlapping whole PCAP, an undated native result, per-entry and destination digests, redaction, and unchanged incremental cursors. GUI exports at 6, 12, 24, 72 and 168 hours contained respectively 1, 2, 3, 4 and 5 indexed identities in the fixture. Exporting privately preserved the original archived report.
- During the upgrade rehearsal a second database helper attempted to create the export index after the first had completed migration. Commit `0555021964676a401a0bab1d988ce542d790dd0e` checks the database version again under the migration lock. The API 33 upgrade from schema 12 independently reopened the synthetic backup, retained both original journals and one installation UUID across two launches. RC4.19 and RC4.20 both use schema 13. An independent site-profile test also raced the site search field against the opening creation dialog. Targeting the input inside the displayed dialog verified the original create, edit, save and reopen workflow.
- On the final debug APK, a separate Android 13 AVD stored 100,800 synthetic BLE journal rows at six-second spacing over seven days across 128 exact addresses. Home exported 14,378 eligible rows for 24 hours in 6.2 seconds (803,135 bytes), and 100,776 for seven days in 20.8 seconds (5,568,703 bytes). Eligibility used the actual bound recorded at each save. Both files passed the independent verifier, matched separate SQL counts and retained all 100,800 originals. Timings include local file readback and UI receipt and characterize this emulator only.
- The complete eleven-workflow GUI gate passed in one run on the final Android 13 debug build. This included prior export modes, Wi-Fi re-entry, field recording, write-fault handling, site editing, time selection and exact-identity review. The separate native-stream, saved-results, radar-SQL and advanced Wi-Fi host suites passed all 23 tests using synthetic input.
- Two Acer builds produced the same 2,022,178-byte unsigned code 24 APK with SHA-256 `cd08261a9b0d0a7d10c3a6930fd687f0e9bbc6a90b8c33b7c6898a481d14f1bb`. `:app:testDebugUnitTest` passed 81 tests. Lint reported zero errors and 184 warnings. The host backup, Analysis ZIP verifier, feature catalog and backend compatibility gates passed. The catalog contains 79 workflows. Handset first sightings, seven-day export cost and destination readback remain open on this build. [Daily review and privacy](validation/analysis-export.md) · [Physical checks](validation/operator.md)

## December 6, 2026 · starting checkpoint

The newest product worktree and remote head were `feature/rc416-live-mesh-camera` at `8584275abb777ea6aab02bfb83815fc0c69d4861`. All linked worktrees reported clean. The annotated checkpoint object is `966cdc478658e0b50a70f053529fa976d767fa1c`. The new branch is `feature/engineering-validation`. Package and signing provenance are in [rollback](ROLLBACK.md).

USB ADB returned LE2115, Android 13, kernel 5.4.243-qgki-X, SELinux enforcing, code 20 and the signed reference digest. The approved read-only Termux status command returned v1 with the expected backend fingerprint. Read-only SQL confirmed schema 12, both recorder tables closed, and existing registry, memberships, observations, snapshots, events, writer receipts and export jobs. Exact inventory stays private. USB management was observed. Availability of Bluetooth PAN, radio grants, GPS fixes and independent recovery must be rechecked for their respective tests.

The first unchanged-product run passed all ten shell suites plus dashboard backend, advanced Wi-Fi, native stream, saved results and radar SQL. The pinned 2.7.11 SDK and wire fixtures passed. On API 33 the open synthetic LoRa survey changed from one to two incoming RF samples in the camera chart; the USB-absent service started and stopped from the GUI. Managed Wi-Fi Inventory displayed its framework AP with Termux disabled. These are emulator results. Physical evidence and limits from the signed product are in [the RC4.16 record](rc4/live-mesh-camera.md).

## December 6 · validation and installed RC4.17

1. Reproduced the saved-library error on the original product with an emulator-only low-battery receipt. The library displayed “closed.” Commit `980e8a28dc704cfe79274256b65e5ea0c532f52f` displays the recorded outcome and preserves its end reason. The actual entry and detail reopened after a cold restart.
2. Commit `ab74d655e3bc28d98c121d61c029feb2b3b6cd3b` adds Analysis Export and schema 13. Two Acer builds produced unsigned SHA-256 `9493d9f654c1045c7be6c9c116a9b367872153a182265515e5a6e61ab8663fab`. The owner-signed code 21 APK and installed base both hash to `8b57a415478bd48f439a875e198f95794c664d0bc7749e651c7f7bd4d2c57523`.
3. USB preflight found zero open Android and receiver runs, no DD Pocket service, a free backend radio lock and managed driver mode. Created a new SQLite online backup inside the app's protected `no_backup` directory with permissions 0700/0600. Reopened it read-only and compared all 16 tracked counts before installing. The first launch migrated 116,501 observations and 2,787 receiver events into 119,288 index entries. All 16 existing counts matched, including 33 registered assets. SQLite integrity returned `ok`. No private inventory or location left the device for this check.
4. Opened **Home → Saved results → Analysis export** on the signed OnePlus, verified all three modes, and returned to Home. The operator took the screen. Physical acceptance here covers migration, installation and navigation. Independent export readback and live radio tests carry separate evidence.
5. API 33 verified late and equal-time inputs, duplicates, cancellation, restart, privacy-specific cursors, deletions and row-number reuse, empty increments, and SHA-256 readback. All 78 JVM tests passed. Backend and SDK fixtures passed. On code 21 a 13,001-row synthetic projection stress run preserved the rare mesh observation, reached zero final backlog, and reported 2,602 volatile evictions. Peak observed row-ID lag was 12,489, maximum catch-up 277 ms, and maximum projection 156 ms. Those figures characterize this emulator run. Android restarted interrupted collectors and preserved their original deadlines and sealed partial receipts. The saved-result GUI reopened cached PCAP analysis, site history and frozen comparison, and its SAF ZIP passed independent inspection.

## December 6 · live Wi-Fi correction

On the framework-only Android 13 emulator the scanner reported two fresh measurements while the radar displayed zero. Home had already generated state. `EnvironmentEngine.attach` replayed it synchronously before `AwarenessActivity.onStart` incremented the generation. That first attached scanner continued to count its own successful callbacks while the old generation caused Live to ignore them.

The new warm-navigation regression failed on RC4.17. After `763d6b1022c9b720c42c4f636de0612d69e1f029`, two Home → Live visits rendered framework measurements and the temporary session left the durable journal unchanged. RC4.18 uses code 22 and the same schema and backend as code 21. Two builds from the product commit, including an independent source archive, gave unsigned SHA-256 `dd0c0a6d0e1763e3fbfeb3da0ffb557bf65ce6fd0c93bf3769d3502c14b08879`. The Acer verified the release APK, all 78 JVM tests and lint. A separate host correction `1cb8e30` rejects corrupt analysis archives even with Python optimization. See [open issues](KNOWN_ISSUES.md) and [the release walkthrough](validation/analysis-export.md).

## December 6 · screen-off recording and evidence readback

The RC4.17 debug build ran the GUI-started BLE and managed Wi-Fi recorders for 30 minutes on an isolated Android 13 emulator. A virtual BLE advertiser sent through the emulator's Bluetooth controller. Wi-Fi measurements came from the Android framework. Both service IDs remained active through screen off, wake and navigation. Both sealed at their original deadline. `PRAGMA integrity_check` returned `ok`.

| Source | Writer received | Durable rows read back | Measured rows | Duplicate deliveries | Failed writes |
| --- | ---: | ---: | ---: | ---: | ---: |
| Bluetooth LE | 7,201 | 7,201 | 7,200 | 0 | 0 |
| Android Wi-Fi | 32 | 32 | 31 | 0 | 0 |

All 7,233 writer rows reconciled. The 7,231 measured rows are the rows in the source-specific measurement categories. The test sampled process PSS 33 times. It ranged from 46.20 to 54.19 MiB and ended at 50.73 MiB. The medians were 49.56 MiB in the first half and 51.77 MiB in the second. These measurements cover the observed stream and this run's memory footprint. They do not quantify missed over-the-air transmissions or predict handset battery runtime.

On RC4.18 a synthetic Termux-provider journal displayed 21 beacons during the open dwell. The test independently matched all 1,080 journal timestamps, signal values and unique source offsets after repeated publication and restart. Another 300 historical mesh records appeared in the archive, with zero fresh RF entries. Replaying the session retained the original row count. The sanitized export and both private export variants, including the optional original PCAP, passed independent checksum checks. The offline queue separately exported 65 sealed sessions. Every ZIP matched its recorded digest, every payload matched the member manifest, and retrying an existing export produced one copy.

The overview correctly kept the expected 5,200 MHz AP under insufficient coverage after cached, expired, future-dated and wrong-frequency inputs. A bounded synthetic dwell at the same frequency made the expectation eligible for review. The held reading excluded two later arrivals, including one with an earlier measurement timestamp. Both source sessions stopped from the shared workspace. The GPS option was accessible at 130% font scale in both orientations. [Field workflow test](../tests/field_usability_emulator.py)

Host verifier `86e988b` rejects an extra JSON scalar in a checksummed context table. Before the fix it counted dictionaries and skipped the extra line. The synthetic regression exercises ordinary and optimized Python. The engineering program keeps signed hardware acceptance separate for the new Wi-Fi callback, physical export readback, incoming DDM1 RF, and supervised native Wi-Fi recovery. [Operator checklist](validation/operator.md)

With Termux absent, RC4.18 on the emulator displayed the measured Wi-Fi point, the successful scan time, cooldown, missing fine-location permission and disabled system Location. A GUI-started Wi-Fi survey delivered a fresh measurement before sealing. Advanced Wi-Fi displayed its PAN instructions, released the requested network and kept monitor entry disabled without a backend. These checks invoked no physical radio changes. Compact-screen test updates are in `b44feb8`.

On RC4.18 the operator pinned a synthetic AP in the Overview, located its symbol on the signal radar and reopened the same pinned address from Home after a cold process restart. Removing the pin preserved its single original observation. The release gate now repeats that workflow. The duplicate-write and rejected-write GUI tests also completed on a compact screen using the visible Home controls. [Pinning test](../tests/e2e/pinned_environment.py)

The RC4.18 emulator imported two interfaces for a synthetic workstation through Android Files. Its USB interface displayed the supplied hostname, recorded IP and evidence note. Comparing two AP client lists displayed three current clients, two new entries and one without an approved exact match. An offline entry stayed outside the current count. A separately imported survey displayed the 5,180 MHz coverage limitation. [Infrastructure workflow](../tests/expanded_radar_emulator.py)

## December 6 · enrollment, offline GPS and backend validation

On RC4.18, a GUI-guided on/off/on test recorded 120 / 0 / 120 advertisements from each of two virtual Bluetooth identities. A third virtual advertiser stayed on throughout. The registry created the two verified assignments only after individual confirmation and evidence entry. An earlier run without a persistent comparison advertiser correctly marked the result coverage-limited. From a Wi-Fi locator, a separate test saved a family label and site membership, read them back on the symbol after restarting, and independently removed them. Removing both retained an unrelated expectation in another site reference. [Enrollment](../tests/guided_beacon_emulator.py) · [Locator](../tests/capture_home_emulator.py)

The API 33 GPS provider delivered nine fixes in a GUI-started 30-second GPS-only survey. The real Android service received updates with the frontend closed, display off and managed Wi-Fi disabled. At least two supplied virtual positions matched the saved coordinates. The receiver map reopened a measured position with accuracy after a cold restart. The sweep sealed as complete and contained zero packets. Real OnePlus movement, positioning accuracy and battery behavior require a field comparison. [GPS test](../tests/e2e/gps_route.py)

The Acer independently reran the bounded native scheduler, frozen baseline, guarded helper and FieldKit saved-capture selection. The scheduler stopped after one unverified recovery. Empty training, overwritten frozen references, out-of-site surveys and future comparisons were refused. The held-out comparison left the reference digest unchanged. FieldKit accepted the chosen fixture and the staged backend rejected altered commands and mismatched installations. Its mocked radio dwell retained partial coverage after tuning and restoration failures. [Series](../tests/collection.py) · [Frozen baseline](../tests/monbaseline.sh) · [Backend](../tests/dashboard_backend.py)

All seven mandatory GUI workflows passed consecutively on a compact local API 33 AVD. A hosted run also exposed that the migration rehearsal could lose sight of Home between two cold launches. The rehearsal now wakes the disposable device before each measured launch and waits for Android's activity launch result. Starting the AVD asleep, the separate old-version upgrade rehearsed the online backup, the schema upgrade and both cold readbacks successfully. [Migration test](../tests/e2e/migration.py)

## December 6 · identity evidence and local receipt checks

The RC4.18 Android BLE service recorded a synthetic, unnamed, nonconnectable advertiser. Inventory opened its exact address and raw bytes. The Android journal carried the received RSSI, Bluetooth company ID 76 and the Heart Rate service UUID. The test omitted advertised transmit power. The local decoder displayed both identifiers without creating an equipment association. The GUI refused calibration before the operator labeled the identity. It then saved a simulated 15 m reference with the sample count, median and spread. Calibrated distance accuracy needs a measured physical accessory test. In another GUI run an idle Classic adapter returned zero discovery responses. Its result reopened as insufficient and the single local adapter record contributed zero RF measurements. [BLE metadata and calibration](../tests/e2e/advertiser_inventory.py) · [Classic inquiry](../tests/e2e/classic_inquiry.py)

On two disposable API 33 devices, the Evidence page exported a synthetic session locally. The independently computed SHA-256 matched the ZIP. The GUI rejected a receipt signed for a different digest and retained the exported status. A trusted receipt for the correct digest recorded synchronization. Importing it twice and restarting retained one acknowledgement, the same ZIP and the original observation. The test used an ephemeral station key and made no network transfer. [Signed receipt workflow](../tests/e2e/sync_receipt.py)

The standalone optional interchange test used a temporary source archive of the reviewed MeshDeck importer at `cb42d3bf6f091b5d78b962c5c973227c6c551990` with an in-memory database. A repeated station import added zero duplicates. Receiver position and relayed packet evidence stayed distinct. This checks the fixture contract with that importer version. The separately maintained Dell service was outside this run. [Interchange fixture](../tests/meshdeck_station.py)

## December 6 · RC4.19 operator-created site correction

An operator created a site through Baseline Manager on the RC4.18 debug AVD. In **Overview → Frozen revisions and notes**, the two name fields were disabled. That creation route stores the origin as `operator` and the Live route uses `local`. Commit `b42ded91c59c001456fa47b35c68b5b35bde3019` allows edits to both owner-created kinds while retaining the external-reference boundary. The same GUI test then saved a site name, reference name and private note, observed the updated Overview and recovered the note after a cold restart. A synthetic native reference's two name fields remained read-only. [Site profile regression](../tests/e2e/site_profile.py)

The Acer build and a build from an independent Git archive produced the same unsigned RC4.19, code 23, SHA-256 `56d55622b5c56a374b64f9161de7d991d9c40fb0c8d2cc6b8a3756cefd00194d`. All 78 JVM tests passed. Android lint recorded 179 warnings and zero errors. Validation commit `a50bef4` adds the offline acknowledgement and Bluetooth evidence checks. The preceding hosted RC4.18 job passed migration, analysis, outcome, Wi-Fi re-entry and mesh camera workflows, then missed the mixed-session stop dialog. The test now explicitly selects a five-minute recording and checks both original sessions before retrying the dialog. A separate local repeat of both writer faults reverted its test triggers and verified the saved partial outcomes. [Hosted run](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47710537708) · [Operator workflows](../tests/e2e/release_gui.py)

The OnePlus opened the owner-signed RC4.19. Its installed APK matched the signed file and all 19 protected database table counts matched across the update. Device handoff `68052fc` records the physical installation and the nine local Android 13 GUI gates. The updated feature ledger covers 77 workflows. Six have scoped physical passes across the recorded builds, 23 have scoped emulator passes, 44 are partial, two await exercise and two are blocked. [Handset record](../DEVICE.md) · [Feature ledger](../FEATURES.yaml)

On a disposable Android 13 emulator, each synthetic Bluetooth report contained two addresses and 14 samples. The v1 and v2 imports exposed the dated aggregate as historical and counted the undated aggregate in the archive. Searching by name opened the address and recorded RSSI detail. Each local JSON export matched its protected original byte for byte. After process restart, re-importing the same file preserved one dated observation and one index receipt. Other report formats and handset exports have their own acceptance steps. [Archive regression](../tests/e2e/report_library.py)

The RC4.19 training radar expanded from 491,840 to 2,093,040 pixels of drawing area at enlarged text. The test selected both overlapping identities, opened the selected signal, panned, zoomed, rotated and displayed a 23 dB change. Seven synthetic rows stayed in the training database and zero rows with that fixture’s session ID appeared in the field database. [Expanded radar test](../tests/expanded_radar_emulator.py)

## December 6 · private inventory and identity review

The handset could open the earlier inventory document under a hash-suffixed name, but the canonical name was absent. Source and final bytes matched after staging. The Android picker displayed all 37 expected unchecked triples. Both private registry exports matched byte for byte across a cold launch. Every previously offered assignment already matched its saved asset and role. The newer evidence-only preview opened with zero assignments. The OnePlus rendered 13 identities from Bluetooth and managed Android Wi-Fi in one live generation. Both outputs and the device screenshots remain in the owner-private analysis area.

Host correction `7cb9993` removes an Ethernet address assumption from Bluetooth. Nine attributed surveys yielded 121 exact advertising addresses, 61 more than before. Change `7cfbeca` retains the original receiver, category, date and available RSSI counts or ranges. Seven authenticated hosts responded. The remaining login declined existing authentication. The private index reconciles 111,156 journal rows. Exact assignments account for 5,730 verified rows, 6,865 probable rows and 34 disputed rows. These are row counts, and the site counts are per advertised identity.

Android product `c407c00349d0af0638d86240dacfcc7cf7a12a2b` introduces searchable review, direct asset coverage, scoped site-history selection, received-signal evidence and hide-verified filtering that preserves disputes. Build and lint passed, 81 JVM cases passed, 11 inventory cases passed and six radar SQL regressions passed. On the Android 13 emulator the GUI preserved selections through filtering, recognized existing assignments, reopened matching records after restart, linked a historical site, exported and undid a reviewed batch. The old receipt migration and in-place 25-to-26 upgrade passed with a disposable backup and two cold readbacks. The 16 synthetic backend check/test commands passed. Owner delivery and ZIP integrity gates were added in `001a2fb`. The reproducible unsigned APK has SHA-256 `2514488b3cbba248a138d411d4a81682f637220115b2b9c187fbda8721b20be2`.

During a signed code 25 site comparison, a bounded Bluetooth recorder fed 12 current identities after navigating away. With no matched survey set for the selected site, all 12 were labeled new. Product `9a8e3c3` now checks the radio role of saved measurements before labeling an unseen identity. It lists non-comparable observations separately. GUI regression `eadc2ac` compares a missing history, a different radio role, a previously unseen address in covered history and a true exact match. Host packager `da8a999` also reconciles indexed rows with full journal date counts when an event has no usable address.

The installed code 25 hardware results and unsigned code 26 emulator results are recorded separately. Physical accessory switching, a fresh controlled USB mesh transmission, a verified alternate interface for native Wi-Fi and sustained mixed-collector performance remain open. No fixed receivers were deployed. [Acceptance and daily use](validation/asset-discovery.md) · [Rollback](ROLLBACK.md)

## 2026-12-07 · Receiver visibility and repeating coverage development

The field guide distinguishes Android BLE ScanRecord availability from durable survey recording. The two foreground BLE callbacks previously hardcoded the screen state. Both now sample the receiver's interactivity. The live chart, graph drill-down, camera overlay, authorized coverage cycles and GPS footprint view use the existing collectors. Local unit and build gates passed. The release remains pending hardware acceptance. The cumulative site calculation continues from this checkpoint.

## December 10 · Home signals and enrollment evidence

The station had reviewed classification and site membership but lacked the physical asset names needed for drilldown. The optional history sync now includes the registry asset name and scoped link. A rebuildable table reconciles measured daily identities, bounded incremental writes and changes to reviewed site assignments. Synthetic tests covered late readings, dates across an Eastern midnight, capture-only native Wi-Fi, cache exclusion, interrupted transactions and reassignment. The mobile collection and signing code did not change. [Enrollment and rollback](validation/home-history.md#home-signal-history-and-equipment-confirmation)
