# Engineering log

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
