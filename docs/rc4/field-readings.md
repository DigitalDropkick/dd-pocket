# RC4.15 field readings

DD Pocket Internal code 19 was built from `529ae117ade5d78ca024cca54e95a8f14bd018ed` on `feature/rc415-field-usability`. The starting point was the RC4.14 handoff at `306ca2ca840adcb2597717f15c2ab9c89e0f9868`. On the Acer's Android 13 emulator, tapping the large Environmental overview heading in RC4.14 left Home visible. The smaller Open overview button opened the correct screen. The owner also reported a physical launch failure. Its cause on the handset awaits a repeat of that exact gesture.

## Using the screens

- **Home → Environmental overview** opens by tapping the card heading, its summary or **Open overview**. The site coverage section and receiver activity appear below the current identity count.
- **Home → Live readings** opens a list of the latest measured row for every observed receiver and identity in the retained five-minute window, ordered by time. The same button is available from the radar and Overview. Pick a source, page through the list, and tap any row for its measured time, RSSI and frequency or SNR when reported. **Evidence fields** shows that projected row. **Signal details** opens the existing equipment and locator controls. The list includes measurements that have aged out of a receiver's individual freshness interval. Radio-specific filters, fresh or aged labels and a sequence number make the selection explicit. Saved results retains the underlying durable sessions.
- **Hold reading → Save held reading** saves the complete measured membership and totals that existed when that sequence was held. Holding alone uses memory. Repeated saves of the same hold reuse its snapshot ID. The preview remains bounded while membership and source totals cover the available window. **Resume readings** follows the receiver feed again.
- **Home → BLE + Wi-Fi → Start** still opens a paired recording. Home, Live, Overview and the mesh workspace display the open recorders and their receipt status. **Stop and save** names the local recorders in a confirmation and targets their original session IDs. **Open last result** opens the most recently closed local source. Both mixed-session results are available individually in **Saved results**. Root-assisted Wi-Fi keeps its own stop and recovery action.
- **Home → LoRa USB** exposes **Record this receiver’s GPS** in a scrollable form with fixed start and cancel controls. The running receiver label shows the requested GPS choice. Position fixes and radio packets retain their separate evidence.

[Synthetic Overview screen](usability-review/rc415-overview.png) · [Synthetic Live readings screen](usability-review/rc415-live-readings.png)

## Evidence and storage

Wi-Fi opportunity requires fresh measured activity on a frequency supported by the expected interface's enrollment evidence. An unrelated AP on another channel, cached scan results, future timestamps and observations older than the receiver's freshness interval supply no such opportunity. Exact durable enrollment observations and reviewed frequencies are retained per site. Without a recorded frequency the site shows insufficient coverage. Even a comparable channel sample cannot establish continuous coverage or that an unheard AP is offline.

The shared environment worker serializes ingestion, projection and on-demand snapshot capture. The held snapshot contains the generation, time, durable ingestion cursor, selected site and frozen-revision ID when available. The independently timed Home snapshot still reads the recorded journal. Schema 12 adds the site frequency evidence and indexes for recorder completion. No prior measurements are rewritten. Temporary view and persistent recording retain their respective lifetimes.

## Validation and installation

The unsigned APK is 1,940,026 bytes. A second build from an independent clean export of the staged product source produced the same SHA-256, `db753bc3dd3ac9703d9922679b0981529504b55753da6c0cf5f8ff1e6908e310`. The private CI run succeeded and its downloaded APK matched both Acer builds byte for byte. The release verifier checked package, code, unsigned state and alignment. The backend source fingerprint is `df3ef70d0e31ec35fc21e6c8dace4735afe7f5bdc7de24e07efddf12216b8874`.

Gradle 8.9 on the Acer ran `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease`. All 74 JVM tests passed. Lint completed with 165 warnings and zero errors. The saved-results, radar-window, native-stream, dashboard-backend, advanced Wi-Fi, four-format PCAP, frozen-baseline and native-recovery regressions passed. [Private integration build](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47688879147)

The API 33 emulator exercised ordinary Home navigation, the source filter, individual reading details, cached and different-channel coverage, a positive same-channel comparison, saving a held sequence with a later backdated arrival, repeated saves, mixed recording through navigation, last-result readback and 130% text in both orientations. The in-place schema 11 to 12 rehearsal retained at least 52,733 synthetic rows. A separate emulator run reconciled snapshot totals and identity membership after 1,600 BLE rows. The site-survey link survived a cold restart and could be removed without changing the original survey. A 13,001-row projection test retained the sparse mesh measurement, reached zero final journal backlog and counted 2,600 volatile buffer evictions. The largest sampled projection took 125 ms. These are emulator timings. In a separate run, Overview and radar both showed sequence 59 with two unfiltered identities. The test added two site interfaces, verified cold-restart readback and undid the change. The mesh workspace opened all six pages of a 132-packet synthetic session.

Run the focused UI test against the disposable emulator and its signed debug variant with the preconfigured UI test Python environment.

```sh
ANDROID_SERIAL=emulator-5592 python tests/field_usability_emulator.py android/app/build/outputs/apk/debug/app-debug.apk
```

The owner's Acer kit is `~/Desktop/DD-Pocket-RC4.15-Owner-Kit`. Run `bash ~/Desktop/DD-Pocket-RC4.15-Owner-Kit/sign-rc4.15.sh` privately and use alias `dd-pocket`. Verify the signed output against the public certificate and the exact unsigned archive. Transfer the signed file, finish active sessions and install in place. Preserve the private exports and the prior APK. After opening schema 12, a data-preserving rollback requires a compatible, higher-code update signed by the owner.

The owner-signed APK is installed on the OnePlus as code 19. Its installed digest matches the signed Acer artifact. The normal launcher opened Home and private record counts survived the migration. Physical acceptance still needs the Home card tap, one known fresh radio measurement with matching Live readings detail, and reopening a stopped session. [Handset verification](../../DEVICE.md)
