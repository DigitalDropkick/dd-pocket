# Wi-Fi networks and clients

Open **Live → Around me → Wi-Fi networks and clients**. The three buttons select an evidence source. Each row opens its measurements. The same advertising identity can have an Android scan and an independently timed channel-hold row.

- **Advertising Wi-Fi** shows Android network scan results, quick-survey beacons and channel-hold beacons or probe responses. A hidden or unavailable SSID still has a BSSID row. Open a row and tap **Listen on this channel**. Select 15, 30, 60 or 120 seconds. The RC4.28.2 candidate also offers three and four minutes for an authorized channel hold. For an 80 MHz network select the bonded width on a supported channel. Pocket preselects it when Android reports a matching width and center. Check the backend and root, verify an owned alternate peer, then authorize the hold. **Stop and restore** retains the partial result.
- **Client heard** requires a frame transmitted by the listed address. Pocket accepts uplink data and association requests addressed to the selected AP. Probe requests are labeled as searches and have no AP assignment. Downlink data, receiver addresses, mesh/WDS and ambiguous control frames establish no client transmission. Retries count as received frames. Each role and BSSID pairing has separate first/last timestamps, sample count and transmitter RSSI median. Missing RSSI stays unknown.
- **Connected to my AP** shows exact client/BSSID pairs from the operator's reviewed, timestamped AP station export. Asset coverage uses the existing local inventory preview and document picker. A matching direct row displays the AP snapshot time and source. A snapshot describes that instant. DHCP, ARP, station hostnames, SSID similarity and signal strength confer no membership or ownership. An undisputed, verified registry identity with the same address and role supplies a friendly name.

## Cameras and setup networks

The detail panel shows the measured listen frequency, advertised primary-channel elements, security evidence and any WPS, Wi-Fi Direct or setup-name clues. An AP with no advertised link protection in a complete announcement is labeled “Open advertised”. A truncated announcement with no usable security evidence stays unknown. Seeing a setup name or a WPS element establishes neither an active enrollment window nor access to a camera stream. An owned device can use separate AP and station addresses. The operator can independently verify and enroll each role.

## What is saved

The existing five-second beacon profiles, recovery lock, alternate-path probe and independent watchdog continue to operate. A channel hold uses the existing survey directory and recorder. Capture readiness starts its monotonic clock. Radio frames pass through a local pipe. Only decoded transmitter metadata is saved. Every accepted frame has a matching radiotap frequency. Requested width is recorded separately. The snapshot reports kernel drops when available and has a 4,096-row identity/role/BSSID limit with explicit capacity exclusions. Screen refresh samples the latest atomic report every 2.5 seconds while the panel is open. The raw timed hold completes independently of navigation.

The saved viewer and export use the existing monitor-export v1 envelope. New holds include a versioned `channel_hold` object. Older beacon reports retain their original measurements and receive an explicit scope label. **Open this survey’s measurements** opens the saved result. **Export complete result** in Saved results includes the metadata file, recovery and SHA-256 manifest. The real-time panel requires read-only access to the single Termux reports folder. An unlinked folder is identified in the panel.

## AP snapshot import

Use the existing private inventory configuration with an infrastructure source whose format is `stations`. Supply the station list's observation time in ISO 8601 with an offset and the name of the AP as the source. The source file is a local JSON array of exact client and AP radio addresses. The preview carries only source, snapshot time, client address and BSSID into this panel. Import the refreshed `registry-preview.json` using **Asset coverage → Review inventory file → Review selection → Save reviewed**. Zero assignments can be selected. A DHCP/ARP-only refresh preserves the last reviewed station snapshot and its original time. If the AP's UI omits the radio BSSID, corroborate it independently or leave the association pending.

On a NETGEAR R7400, select **BASIC → Attached Devices → Refresh**. Save the capture time and the Acer row with its connection type and client MAC. Match the band to the independently verified AP radio BSSID. Wired entries remain network inventory. A later snapshot corroborates association at its own time. [NETGEAR R7400 user manual, page 95](https://www.downloads.netgear.com/files/GDC/R7400/R7400_UM_EN.pdf#page=95)

## Hardware acceptance

December 9, 2026. OnePlus 9 LE2115, owner-signed RC4.25 code 34 installed. The candidate native tools ran in a separate private Termux directory. The Acer's USB tether carried SSH independently of managed Wi-Fi. A route-bound probe reached the owned Acer and the recovery executable passed preflight. The prior PAN peer was restored after each test. No raw PCAP was retained by this feature.

| Physical measurement | Completed hold | Operator stop issued by the test |
|---|---:|---:|
| Requested observation time | 15 s | 60 s |
| Actual listening time | 15.214 s | 4.473 s |
| AP advertisements | 156 | 39 |
| Direct uplink frames from the Acer's verified Wi-Fi MAC | 74 | 44 |
| Median transmitter RSSI, AP / Acer | −51 / −35 dBm | −51 / −30.5 dBm |
| Accepted frames / captured records | 1,010 / 1,048 | 306 / 336 |
| Kernel-reported drops | 0 | 0 |

Channel 153 at 5,765 MHz. The Acer reported 80 MHz at center 5,775 MHz and generated ordinary local ICMP traffic through its Wi-Fi interface. The AP's DS Parameter Set and HT Operation both advertised primary channel 153. Its RSN element advertised Personal (PSK). An earlier bonded pair received 143 AP advertisements and 56 Acer uplinks in 15.129 seconds, and 30 advertisements and 38 Acer uplinks in 3.458 seconds on cancellation. In the earlier primary-only trial the phone heard other client uplinks but missed the Acer. The first attempt stopped before recording when Qualcomm omitted the expected tuned-channel text. The correction requires matching per-frame frequency and rejects a contradictory reported tune.

Both final reports reopened on the handset through the retained-results backend. The two saved ZIPs independently verified against the backend's SHA-256 digest, and all six manifest entries in each passed readback. The original metadata, saved detail and monitor export agreed on every observation. The sum of role counts equaled the accepted-frame total in each hold. Driver mode, Android enablement, association and global IP recovered in both runs. The ordinary Termux ping could not bind to wlan0. A narrowly scoped root-bound fallback verified the actual Wi-Fi default gateway for both saved sessions. DNS and HTTPS were untested.

The latest reviewed infrastructure inventory contained DHCP and ARP entries and zero AP station rows. A direct HTTPS request with the owner-authorized, single-host certificate exception reached the AP's sign-in challenge. Chrome's existing login was unavailable to the session. The physical AP-list match and owner-signed candidate GUI test remain open.

## Release evidence

Product commit `2e4805b67b6461e02c67d72be2a09e570435e12f`. The code-36 unsigned internal APK reproduced byte-for-byte from an independent checkout of that commit and passed package, alignment, digest and unsigned-payload verification. Its SHA-256 is `eb002bdfb567d25b3f251d26256ebc90e19609d773bff7e9cb65d3727ec58e2e`. The 27-tool Termux fingerprint is `a072ef02d7fc3edc7ae30d7723a2b5806de9844b7c46b260709462432a17a7e6`. The separate matching archive passed the normal user's read-only installer preflight on the OnePlus. The working installed backend kept its original fingerprint.

All 129 Android JVM tests and Android lint passed. The synthetic native regressions cover PCAP formats, transmitter roles, medians, air-channel validation, authorization, partial saves, recovery and exports. The API 33 emulator exercised the three tabs, row-to-hold navigation, the scoped Termux document grant, timestamped station corroboration, cold restart and export through the Android picker. It also verified that importing a later inventory without station evidence preserves a previously reviewed station entry after restart. The inventory and release gate for this case are in `8e32bff`. Hardware results in the table come from the OnePlus and the Acer.

On December 10 the owner-signed RC4.27 updated the OnePlus in place. The reviewed Netgear snapshot contained 17 wireless rows and 16 distinct client-address/band pairs. Both the wireless and wired lists duplicated the Acer under two IPs. The Acer interface record and a separate router ARP snapshot resolved its wired and wireless interfaces. The Android document picker opened the preview. Saving zero equipment assignments retained all 16 station pairs. The signed Around me client detail showed its direct frame evidence and the timestamped AP station entry together. The AP snapshot and the earlier bounded native capture were taken at different times.
