# DD Pocket RC4 operator review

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
