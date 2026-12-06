# Camera locator on the OnePlus

From **Live**, tap an owned Bluetooth LE observation, choose **Open signal locator**, then **Camera locator**. Allow the camera while using the app. Point the rear camera at a well-lit textured area and keep a clear walking path. **Done** returns to the same meter. **Classify device** and **Site baseline** use the same explicit exact-identity editors as the meter.

A numbered spot marks a place where the phone received advertisements. Tap the number or open **Sampled spots** for the most recent visit's median dBm, sample count and age. Hold for at least five distinct advertisements. Walk at least one metre horizontally to a second spot and wait for five more. Return to the stronger spot. A repeat advantage of at least 6 dB allows an arrow back to that measured receiver position. Body shielding, reflections and advertising gaps can reverse a comparison. The arrow estimates neither the transmitter's bearing nor its distance.

The app matches the original BLE monotonic measurement timestamp to bracketing camera poses. It accepts only the selected address and a camera reporting the Android realtime clock, within 500 ms of receipt. A gap over 200 ms or tracking loss clears the trail. Old signal, nearly vertical viewing angles and insufficient comparisons suppress the arrow. Points expire after five minutes and the camera closes on backgrounding. The camera session is local and transient. The app has no Internet permission and saves no images or camera positions. Google Play Services for AR provides optional local tracking. [Camera timestamp](https://developers.google.com/ar/reference/java/com/google/ar/core/Frame#getAndroidCameraTimestamp()) · [Android camera clock](https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#SENSOR_INFO_TIMESTAMP_SOURCE) · [AR optional apps](https://developers.google.com/ar/develop/java/enable-arcore)

## Acceptance

The Acer ran 62 JVM tests, including 10 camera-trail tests, and two byte-identical unsigned release builds. The disposable API 33 emulator exercised both permission outcomes, the missing-AR fallback, the exact BLE classification editor inside Camera locator, returning to the meter and loss of fresh signal. The OnePlus preflight found RC4.10, Android 13, and Google Play Services for AR 1.57.262640293. These checks leave the physical AR view and walking trial open.

Use one owned, stationary BLE advertiser. Compare the ordinary meter with camera assistance at three different placements, alternating which view goes first. Record time to find the owned item, any misleading arrow, and whether returning to the indicated spot repeated the stronger median. Verify screen rotation, **Done**, background camera release, a stale signal, and classification without changing an unrelated identity. Keep field notes local and omit camera imagery and private identifiers from the repository.

| Placement | First view | Meter time | Camera time | Repeat advantage | Misleading arrow |
| --- | --- | --- | --- | --- | --- |
| 1 | Meter | Pending | Pending | Pending | Pending |
| 2 | Camera | Pending | Pending | Pending | Pending |
| 3 | Meter | Pending | Pending | Pending | Pending |

The existing meter remains available at the previous navigation step. For a binary rollback retaining app data, build the RC4.10 source with its schema 7 reader and a higher version code, then owner-sign and update in place. [Owner signing](../internal-signing.md)
