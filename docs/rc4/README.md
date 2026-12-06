# DD Pocket RC4 operator review

The verified release on the OnePlus is RC4.14, code 18. [Current operator walkthrough](field-intelligence.md) · [Installed APK verification](../../DEVICE.md) · [Function and usability review](field-usability-plan.md)

RC4.13 introduced the shared environment state, bulk site membership editing and mesh workspace. [RC4.13 workflows](operational-state.md)

RC4.12 introduced the collection engine. Its field guide covers the environmental overview, durable recordings, writer receipts, local exports and hardware acceptance. [Collection engine](collection-engine.md)

[Owner signing and field acceptance](acceptance.md) · [Current OnePlus results](../../DEVICE.md) · [Engineering status](../../STATUS.md) · [Source review](upstream.md) · [Export and interoperability](interfaces.md)

The first six screens come from the actual DD Pocket debug application on a disposable Android 13 emulator. Its Bluetooth advertisers, Wi-Fi access point and GPS inputs were virtual. The remaining screens use the explicitly labeled training fixture to illustrate receiver evidence and layout at larger text sizes. Every image is synthetic.

| Screen | Operator workflow |
| --- | --- |
| [Home](screens/home.png) | Check collector health, last measurements, power and direct navigation. |
| [Live](screens/live.png) | Watch the relative RSSI scope and recent activity. Source filters, recent row count and mean signal give the plot context. |
| [Inventory](screens/inventory.png) | Inspect advertising identities, measurement times and technical details. Uncalibrated identities are shown as uncertain. |
| [Surveys](screens/surveys.png) | Start bounded receiver, BLE, managed Wi-Fi and GPS surveys independently. |
| [Evidence](screens/evidence.png) | Review the local export destination, export receipts, saved sessions and optional remote receipts. |
| [Receiver map](screens/route.png) | Inspect local receiver fixes and the separate count of RF-correlated positions. |
| [LoRa receiver with training packets](screens/receiver.png) | Compare the USB segments, packet classes, RSSI and SNR histories. |
| [System health in training mode](screens/system.png) | Review individual source states, recovery information and upstream attribution. |
| [Landscape with 130% text](screens/landscape.png) | Operate the Live screen at a larger text size and in a shorter viewport. |

The handset acceptance procedure records aggregate outcomes only. Real radio addresses, messages, GPS and survey records remain on the OnePlus. [Handset procedure](acceptance.md)

## Read the company evidence for one BLE observation

Open **Inventory**, select the observation and tap **Technical evidence**. Under `metadata → companies`, each `id` is the numeric company identifier in that advertisement, and `company` is its offline lookup. For example, 76 (`0x004C`) maps to Apple, Inc. An empty list means the displayed advertisement carried no manufacturer-specific data. **Unknown in local reference** means an identifier was present but outside RC4’s 29-entry company table. The adjacent `services` list gives separate advertised service identifiers and available interpretations.

The company registration identifies the organization assigned that advertising code. A precise device model or ownership attribution needs corroboration. The Inventory label applies only to the exact observed identity, and rotating private addresses remain separate. [Pinned assignments and coverage](../bluetooth-validation.md)
