# Capture, classify and export in RC4.10

## Record from Home

| Home control | Next action |
| --- | --- |
| **Bluetooth LE** or **Managed Wi-Fi** | Keep the preferred duration or choose another, then tap **Start collection**. Tap the same Home control during collection for **Stop and save**. |
| **BLE + Wi-Fi** | Choose the sources and duration for an Android observation session. |
| **BLE report** | Tap **Start observation** for the bounded Bluetooth report and its archive. |
| **LoRa USB** or **GPS route** | Choose duration and settings, then **Start survey**. When a receiver session is already active, the shortcut opens its controls. Approve the Android USB prompt when required. |
| **Bluetooth Classic** | Review PAN availability and confirm discovery only when Bluetooth connections can tolerate it. |
| **Root Wi-Fi preflight** | Check the backend and recovery path with managed Wi-Fi still up. Choose a profile and optional site. Tap **Start beacon survey** and review **Start authorized survey**. A fresh verified alternate interface and owned peer are required. **Stop and restore** and **Emergency Wi-Fi restoration** are on that screen. |

Android can request permissions the first time a recorder is used. Ordinary Bluetooth and Android Wi-Fi record independently of Termux. With the OnePlus held sideways, scroll down within Home for the lower controls and **Export all**. [Home on Android 13](capture-controls/capture-home.png)

## Classify from the signal locator

1. From **Live**, tap a point and choose **Open signal locator**. The expanded radar opens the same meter.
2. Tap **Classify device**. Choose **Familiar**, **My device**, **Family device** or **Device I manage**. An optional private label identifies the equipment for you. Tap **Save classification**. When you have independent evidence, **Add to existing device** and **Register as new device** use the equipment registry.
3. To expect this exact wireless identity at a site, tap **Site baseline**. Choose the reference, or use **Change site**, and confirm **Add to baseline**. The meter shows its saved status immediately. **Done** returns you to the updated radar.

Each mark applies to the selected protocol and address. A family label expresses what the operator recognizes. Ownership verification requires supporting evidence, and a new rotating address needs its own review. **Clear classification** and **Remove from baseline** undo the two actions independently. A site expectation changes only that reference’s local identity list. Its original frozen survey measurements stay available. [Locator showing a saved family label and site](capture-controls/locator.png)

## Pull all saved captures

Open **Home → Export all → Create ZIP**, choose a local folder, then tap **Save**. Wait for **Local export verified with SHA-256**. Stored sessions, observations, snapshots, archived BLE reports and any recorded GPS are included. The copy is independent of the original phone records.

| Export option | Effect |
| --- | --- |
| **Include Termux results** | Selected when the scoped connection is available. Includes cataloged results, retained beacon logs, coverage, recovery receipts, PCAP analysis and available linked LoRa journals. With the option unavailable, **Home → Saved results → Connect saved Termux results** opens setup. |
| **Include original PCAP files** | Select this explicitly to include the source packet files retained by Termux. A beacon-only run contributes its retained logs and coverage. |
| **Include private device and site labels** | Select this explicitly to include the structured local registry, relationship marks and site expectations. Source observations and reports can already contain advertised names, coordinates and site labels. |

The ZIP and its nested Termux bundle each include a manifest and per-file checksums. Inspect reported coverage and limitations before drawing conclusions. Live readings that were never recorded and measurements a collector never received cannot be recovered from an export. [Export options on Android 13](capture-controls/export.png)

## Acceptance and rollback

Use a noncritical owned identity and a separate test baseline on the OnePlus. Save a label and a site expectation, check the live point, reopen the app, then remove each independently. Save a combined ZIP to local storage and verify its readback. A separate supervised root capture requires a verified recovery peer and an idle radio. Check both recovery and the saved coverage.

RC4.10 adds two columns to the private database (schema 7). To restore earlier UI behavior in place, build a higher-version owner-signed APK that retains a schema 7 reader. Keep the installed package, original records and any independent previews. [Signing and update procedure](../internal-signing.md)
