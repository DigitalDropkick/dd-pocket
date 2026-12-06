# RC4.14 field evidence

Product `a334c907fe3a3f9840a720eac71cfcbb5f50e9ae` builds DD Pocket Internal `0.6.0-rc4.14`, version code 18, from RC4.13 handoff `e552ab34e1498a1ee5527b1caad46111c7b3191c`. Android keeps the existing package `com.digitaldropkick.pocket.internal` and the schema advances from 10 to 11. The validated Termux collector and recovery sources retain fingerprint `df3ef70d0e31ec35fc21e6c8dace4735afe7f5bdc7de24e07efddf12216b8874`.

## What changed and why

| RC4.13 evidence | RC4.14 implementation |
| --- | --- |
| Home polled the command center's newest 1,000 records, while the radar and overview had a process-wide environment generation. | Home subscribes to the same Java environment publisher. Its first card shows current identities, verified assets, site coverage, counts for all five receivers, receiver GPS and sequence. The radar labels its source, confidence and signal filters separately from the shared unfiltered total. |
| An expected identity could generate another departure on each projection tick while its stale row remained in memory. A continuously observed signal could repeatedly become “first seen” as the window moved. | The engine tracks transitions between fresh generations. Events preserve the original measurement time separately from the transition time. The receiver drilldown displays the last receipt, measured scope and strongest fresh signal. |
| Both snapshot paths summarized their detail slice. A busy BLE source could displace a sparse radio and distort signal distributions or differences between snapshots. | Both paths freeze a consistent SQLite window. Source counts, RSSI histograms and measured identity membership cover the entire input window. Detail selection takes turns across receivers and has limits of 1,000 rows and 480 KiB of preview payload. The private journal stays available independently. |
| The mesh route query returned oldest-first points to a renderer expecting newest-first. Bare packet positions lost their marker type. Non-reception records could determine which receiving-link samples appeared. | The map marks receiver fixes at reception even when RSSI is unavailable. A marker carries the original packet ID, origin, receiver and relay evidence where present. Route segments use the underlying sampling gaps and session before thinning. Each chart samples eligible evidence, with up to 400 points. The original packet timeline remains pageable. |
| GPS status could use the most recent fix from a different session. Termux had separate detailed receiver receipts. | The shared health state selects the most recent native or Termux receiver receipt and uses only that session’s GPS evidence. GPS-only sessions are labeled explicitly. |
| An operator could import candidates from a survey without retaining which survey belonged to a site. | Each site has an explicit link to selected survey IDs. Removing a link preserves the original surveys, approved equipment and frozen revisions. Full private exports can include site links, membership edit arrays and mesh node metadata. |

A **Home** snapshot covers the recorded journal for the preceding five minutes. **Live → Take snapshot** covers the retained monitoring window, including temporary listening. Its capacity eviction counter measures the projection since startup. A newly started window has limited historical context. First seen means first measured within the relevant retained source. Snapshot comparison uses scoped source, address, site and frequency keys. Existing v1 snapshots retain their original membership limits. Cached Android Wi-Fi, historical imports and mesh cache rows contribute to the appropriate record totals and stay outside measured RF counts. Local snapshot JSON exports stream the full measured identity list. The separate shareable export continues to apply its field allowlist.

## Operator walkthrough

1. Open **Home** for the condensed environment. **Open overview** shows recent changes, coverage, strongest signal by receiver and the active generation. Tap a receiver row for its last receipt and fresh signal. Choose **Signal radar** for individual measurements. **Hold reading** allows a same-sequence comparison across the two views.
2. For the drive, start a bounded **Home → LoRa USB** survey with the selected antenna and enable receiver GPS if desired. Inspect **Home → Mesh workspace → GPS route** or **Reception markers**. The plotted location is the phone. Signal strength and SNR describe the last RF link into its receiver. A relayed packet can have an unknown last transmitter.
3. Choose **Home → Take snapshot → Save snapshot** to freeze the recorded interval. Under **Evidence → Environmental snapshots**, tap a snapshot to inspect the per-source distributions, compare with a prior snapshot or export its JSON locally.
4. To scope a survey, open **Baseline Manager → Select site → Import saved survey**, choose the matching session ID, then **Link selected survey to site → Link survey**. Open **Site survey history** to inspect the identities or remove the link. **Review additions** remains a separate deliberate membership change.

## Build and acceptance

The unsigned release is 1,923,642 bytes, SHA-256 `7d8958c6bc3fde021b25c03272a4e22e70adf1d713fe88467c53278fb4b79966`. Two Acer builds, including a new detached worktree, matched byte for byte. The local verifier checked the internal package, code, unsigned state, archive and alignment. The private CI artifact matched both Acer builds and its published checksum. [CI run 47668743126](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47668743126)

The debug validation APK was `9bdee676d2f88a213248a14a3ff2e94cd9bd85df690ced5427313b53c06bdf9f`.

- Gradle 8.9, JDK 17 and Android SDK 35 ran `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease`. All 74 tests passed. Debug lint reported 151 warnings and zero errors. A clean `:app:assembleRelease` reproduced the release hash.
- The Acer ran all existing shell suites plus `tests/dashboard_backend.py`, `advanced_wifi.py`, `native_stream.py`, `saved_results.py` and `radar_window.py` using synthetic inputs.
- The Android 13 upgrade rehearsal retained at least 44,652 prior synthetic observations. An engineering build held the same two unfiltered identities at sequence 58 in Live and Overview. The final debug build reproduced that agreement at sequence 57 against a database that already held 52,588 rows. A reviewed two-interface membership change survived restart and was undone. A 132-packet fixture yielded six pages, four independent receiver GPS fixes and a packet-linked marker.
- On the final debug build, `tests/field_evidence_emulator.py` saved a snapshot with a rare LoRa reception and 1,600 competing BLE samples. Per-source histogram counts, measured membership and full totals reconciled with independent SQL, including a Wi-Fi cache row and a separately counted historical import. A future-dated row stayed outside the interval. The GUI linked a survey to a site, reopened it after process restart and removed the link while preserving every original session row.

- The final code 18 debug APK displayed 21 incremental synthetic native beacons before the terminal receipt. The full 1,080-record stream reconciled across batch boundaries and restart. Three hundred archived mesh packets stayed outside live RF. Replay added zero journal observations. The sanitized ZIP matched the complete recorded journal and its manifest digests.

- The private full export test opened both nested ZIP archives, verified their manifests, and recovered a membership edit as its original JSON array. Operator-selected raw PCAP, classification files and the device-local mesh journal followed the export options.

**Installation verified. Functional handset acceptance remains open.** Addam signed code 18. The kit verifier matched its signing certificate to the installed owner certificate and compared every APK entry with the reviewed unsigned build. The signed SHA-256 is `ec5f7a57ef922052e08ed6ee067e644d81da34ff5bebcbfa63909504a153066b`. Android reported code 17 immediately after staging. After the owner’s Termux update, Android reported code 18 and its installed base APK matched the signed digest. Regression driver refinements are at `186bdc6d9019397d6b7b8c319f7b9c2e33cbbb66`. The previously reconciled 64,958-row physical recording belongs to RC4.12. [Handset receipt](../../DEVICE.md)

| OnePlus check for code 18 | Evidence to retain privately |
| --- | --- |
| BLE, managed Wi-Fi, navigation, filtering, pinning and freshness | One held generation and both unfiltered totals, dated scan results and the selected identity after returning to each screen. |
| DDM1 and GPS | Owned sender and receiver, original fresh packet before session close, path class, receiving-link values, receiver fix accuracy and time. Inspect the separately labeled node cache. |
| Native Wi-Fi and recovery | Supervised run after an independent recovery path is verified. Observe beacons before close. Retain the completion or failure receipt with driver mode, association, IP, gateway, DNS and HTTPS outcomes. A deliberately offline or unconfigured test records untested connectivity stages. |
| Sustained mixed recording, replay and export | Thirty minutes on the handset with named sources, time buckets, process memory, backlog, latency, duplicates and failures. Compare per-session journal counts and checksums with exported rows, then confirm replay adds zero live records. |

## Owner signing and installation

On the Acer run `bash ~/Desktop/DD-Pocket-RC4.14-Owner-Kit/sign-rc4.14.sh`. Use alias `dd-pocket` and enter credentials privately. After signing, verify the signer against the installed public certificate and compare payloads with the reviewed unsigned APK using the kit verifier. Stage the signed APK only through an authorized local or tailnet transfer. Compare the SHA-256 of the staged bytes with the signed file on the Acer.

After the active survey and any export have saved, accept Android’s in-place **Update** prompt, or use `adb -s ONEPLUS_SERIAL install -r DD-Pocket-0.6.0-rc4.14-signed.apk` on an already authorized connection. Recheck the exact installed package, code, signature and local records. Keep the RC4.13 APK and a private full export. Schema 11 adds two tables. A data-preserving rollback after opening code 18 requires a higher-version-code corrective build supporting schema 11, signed with the existing owner key.
