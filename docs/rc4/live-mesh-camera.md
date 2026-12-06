# Active LoRa sweep and camera readings

## Starting evidence

The owner reports that RC4.15 LoRa intelligence stays empty during an active sweep. In code 19 the Android receiver commits the raw USB packet and its normalized observation in one transaction. The workspace rereads a measurement-time history selection every two seconds. It builds the route before the packet view and handles a failure in either read as a failure of the entire view. A quiet receiver, local-only traffic, an old selected session and an active receiver with new incoming packets have no dedicated live display. The temporary feed also adds items to the history page without updating its total. Source inspection identifies these defects. It does not establish which occurred on the owner's trip.

The existing camera locator consumes selected BLE advertisements and synchronized camera poses. LoRa needs a separate receiving-link interpretation, a USB delivery timestamp, and a graph that advances while the survey remains open. The implementation reuses the camera renderer, local receiver journal and existing single USB owner. Positions denote places where the handset received a delivery from the radio. A radio's packet-origin identifier and its final transmitting relay can differ.

## Operating the candidate

1. On **Home**, tap **LoRa USB**, select the radio, duration and antenna, then **Start survey**. Starting a radio survey opens **LoRa intelligence**. **Home → Mesh workspace** returns to an existing sweep. **Survey controls** leads back to the receiver controls.
2. **Active sweep** follows the current survey even when the historical browser is set to a different node or session. Read the USB state, delivery count, classifications and last receiving-link measurement. The five-minute graph places a dot at each eligible packet time and leaves gaps between transmissions. A local radio packet can increment the delivery count while the RF graph stays empty.
3. Tap **Camera overlay** and grant Camera when prompted. The in-image graph opens on RSSI in dBm. **Graph SNR** switches to dB. During reliable visual tracking, move away and turn back to see a sampled phone position reprojected into the scene. Tap a marker or **Sampled spots** for its median RSSI and sample count. The graph covers final receiving links across the active receiver. Each RF detail identifies the packet origin and the evidence for its route.
4. Open **Inventory → Nearby Wi-Fi access points**. The list starts managed discovery on a supported, enabled adapter. Each BSSID has its own measurement time, SSID when available, frequency, signal and cache status. **Refresh Wi-Fi** requests a platform scan. Android's cooldown and Location prerequisites are shown in this section. An active managed recorder supplies its observations to the same screen. Saved surveys and site reviews remain accessible separately.

## Data and lifecycle

- The native USB owner publishes an in-process notification after the packet transaction commits. The workspace follows the journal by active session from a separate reader. Its count includes every committed packet in that session. It displays the classifications of up to 256 recent deliveries and plots eligible RF points from that tail in a fixed five-minute window. Durable history still supports paging through older evidence. The linked Termux source exposes its available 96-packet receipt and is labeled as such. A stale heartbeat is visible.
- Raw reception time and phone USB delivery time have different meanings. Camera markers require a live native callback, the listening phase, measured RSSI, a qualifying RF transport and radio reception time within 2.5 seconds before phone delivery. The marker uses the phone's monotonic arrival timestamp and neighboring synchronized camera poses. Cached rows, GPS fixes, local radio traffic, MQTT and reopened journal rows alone cannot create a new camera location. Paused tracking, differing clock sources and unverified poses leave the graph available. The local preview is released on leaving the workspace. [ARCore frame camera timestamp](https://developers.google.com/ar/reference/java/com/google/ar/core/Frame#getAndroidCameraTimestamp()) · [Android camera clock source](https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#SENSOR_INFO_TIMESTAMP_SOURCE)
- The graph changes on packet reception and as points age out. Motion changes the screen projection of earlier phone positions. One phone and an ordinary LoRa receiver have no measured bearing or calibrated range to another radio. Visual tracking is local to the camera scene. Phone movement inside a vehicle and the vehicle's movement across terrain are different. Use the existing receiver GPS route outdoors.
- On RC4.15 the older Wi-Fi Inventory route displayed Termux site-review evidence. The normal Inventory tab queried the durable journal. Temporary managed observations therefore could be present in Live and absent from Inventory. The tab now uses the existing managed scanner and the shared live measurements. Its foreground list expires after five minutes by actual AP measurement time, retains cached observations with explicit labels, and deduplicates by BSSID. Selecting another source or leaving Inventory releases the list's scanner. The foreground list does not write temporary measurements to the durable journal.

## Build and verification

Product `c5475e43af1364dec284c3b2597d31b46473325f` on `feature/rc416-live-mesh-camera` builds permanent package `com.digitaldropkick.pocket.internal`, version `0.6.0-rc4.16`, code 20, schema 12. The private unsigned kit and independent build of the archived source produced SHA-256 `642953bd1fcdf96afb182cd89358a1cf9a8b9b1075f14b4a1d84365a7e0f0364`. The Termux backend fingerprint is `df3ef70d0e31ec35fc21e6c8dace4735afe7f5bdc7de24e07efddf12216b8874`.

The Acer ran Gradle `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease`. All 78 JVM tests passed. Android lint reported zero errors and 174 warnings. Four new unit tests covered delivery vs. RF time, excluded classes, expired observations, handshake suppression, and a synchronized single-packet phone marker. The repository shell and backend suites, radar window, PCAP fixtures, and pinned Meshtastic SDK 2.7.11 wire tests passed.

On the disposable Android 13 emulator, the normal Start survey form launched the active sweep and the real receiver foreground service. With USB absent the packet count stayed at zero. The GUI stopped the service and sealed the run. In a separate open synthetic journal, three local/historical/MQTT deliveries stayed off the RF chart. Two fresh fixtures arrived independently; the second updated the already-open camera graph before closure. The chart read the recorded RSSI and SNR. No USB peripheral or measured camera movement was involved. A framework scan on the emulator exposed one virtual AP while Termux was disabled. Selecting it showed BSSID, 2437 MHz, −50 dBm and scan age. The test restores the emulator's previous Termux enablement.

Run the focused check on a disposable emulator with the test Python environment and its debug APK.

```sh
ANDROID_SERIAL=emulator-5592 python tests/mesh_camera_inventory_emulator.py android/app/build/outputs/apk/debug/app-debug.apk
```

The sweep and inventory images contain test data. Camera screenshot capture is disabled by the existing protected window. [Synthetic active sweep](usability-review/rc416-active-sweep.png) · [Android emulator Wi-Fi inventory](usability-review/rc416-wifi-inventory.png)

## Owner signing and handset acceptance

On the Acer use `bash ~/Desktop/DD-Pocket-RC4.16-Owner-Kit/sign-rc4.16.sh`. The wrapper prints the local keystore path and alias before prompting. The operator enters credentials privately. End and save any active recording before an in-place update. Preserve the RC4.15 APK and private exports. A data-preserving rollback uses an owner-signed higher-code build of the prior product with schema 12 support.

The Acer installed the owner-signed code 20 in place on the LE2115, verified the installed APK digest, and compared private registry and journal counts before and after the update. The private GitHub Actions release artifact also matched the two Acer unsigned builds byte for byte. A repeat of the RC4.15 field usability suite passed in the emulator, including the mixed recorder, saved snapshot and enlarged-text layouts. One earlier automated tap timed out on the Overview path; the full rerun passed. [Private CI](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47693796111)

On the signed OnePlus, opening Inventory with normal managed Wi-Fi produced a completed scan at 14:57:40 handset time. The screen listed 24 BSSIDs and reported 17 fresh measurements. A tapped row opened the Wi-Fi observation dialog with BSSID, received signal, frequency and measurement time. The screen returned to Home. These are access-point interface observations, and the two counters have different scopes.

### DDM1 and camera on the signed OnePlus

The operator connected DDM1 and granted USB permission. The first two-minute survey reached **Native USB · listening**. With the survey still open, the camera overlay showed the delivery count increase from one to two. It showed zero receiving-link graph samples and waited for a timed USB reception. The physical camera later reported that tracking needed more light.

| Saved survey | Elapsed | USB evidence | Packet evidence | End receipt |
| --- | ---: | --- | --- | --- |
| First | 120 s | 1 segment, 131 frames, 25,353 bytes | 2 local, 0 fresh incoming RF, 0 historical | `insufficient`, bounded window ended |
| Second | 34 s | Awaiting USB, 0 segments, 0 frames | 0 deliveries | `partial`, critical handset battery, saved at 5% |

The first session's two local deliveries supplied neither RSSI nor SNR. The second had a two-minute limit and reached the existing critical-battery stop before a USB segment opened. A read-only check of the receiver journal confirmed both end receipts and zero open receiver sessions. These runs verify the in-sweep delivery counter, exclusion of local packets from the RF plot, and low-battery preservation on this handset. The evidence does not establish receipt of the operator's test message.

After recharging, open **Home → LoRa USB → Start survey → Camera overlay** with DDM1 attached. Wait for **Native USB · listening** before sending from a second owned radio. Verify a new incoming RF delivery and its RSSI or SNR on the open graph. With visual tracking active in a well-lit area, move the handset, repeat once, and inspect its sampled positions. Reconcile the saved incoming count at the end. Both real RF graph updates and a camera marker tied to a real reception remain pending.

The emulator history regression at `8f6416ced39c57724ea1bf15330b0a020c8f351a` now scrolls to the exact site in an accumulated test inventory. Its rerun preserved at least 69,125 synthetic journal rows and read all six pages of a 132-packet session. The change affects the test harness only. [CI for the test change](https://github.com/DigitalDropkick/dd-pocket/actions/runs/47695516746)
