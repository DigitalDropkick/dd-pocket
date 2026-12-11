# Passive BSSID evidence

A root Wi-Fi sweep listens to public beacons on the selected frequencies. RC4.31 writes the original classic radiotap PCAP in the private Termux survey directory as `<MHz>.beacons.pcap`. The driver and radio guards use the established entry and recovery procedures. A 120-second dwell on each of twelve channels requests 24 minutes of listening plus tuning and recovery time. One receiver hears one tuned channel at a time.

## On the phone

1. Start a root sweep in Pocket. Choose the desired time per channel. During the run, open **Live → Wi-Fi networks and clients → Advertising Wi-Fi**, then tap a row. The same details are available on the native Wi-Fi radar point. Receiver diagnostics in Environmental Overview show decoder backlog in bytes.
2. After recovery, open **Evidence → Root Wi-Fi surveys**, choose the survey and expand a BSSID. The received frequency and advertised primary channel have separate provenance. A hidden name, missing element, partial frame and text-only legacy summary have different meanings.
3. **Analyze BSSID history** runs a second read-only pass over local root survey captures, supported archived radiotap PCAPs and retained older summaries. Each dwell has its own source, sample count, signal statistics where available and dated product claims. Unfinished legacy text and retained SQLite summaries can contribute when the original PCAP is missing. The history report does not search inaccessible exports on other devices.
4. Expand a contributing capture and tap **Inspect original frames**. Expand a frame to see its receiver header, timestamp, signal, management header, original byte offset and information elements in transmission order. Unknown and repeated elements retain their tag, length and original hex. **Next captured frames** follows the cursor. **Save this private field report** exports the current page. A text-only source displays the summary it retained.
5. **Listen on this channel** opens the existing supervised hold configuration. Confirm the frequency and duration there. The targeted archive keeps broadcast beacons from the selected transmitter. The existing hold still counts eligible client-frame metadata and already-transmitted probe responses. No association is needed. Reopen or refresh the history after saving the hold.
6. In **Export complete result** choose metadata for decoded statistics or **Include originals** for byte-preserving PCAPs and checksums. Sweep’s full private session archive includes the original beacon capture. Raw beacons can contain names and vendor-defined fields. Keep the originals on owner-controlled storage.

## What the decoders establish

The live reader tails complete records only, at most 1,024 records per frequency per polling pass. A partial packet waits for its remaining bytes. Final drainage reconciles captured offsets with the journal and reports a corrupt tail. A beacon without a signal measurement can contribute identity evidence. Its strength remains unknown. The older SQLite RSSI inventory counts only beacons with valid strength. The archive and byte-offset journal keep the source record separately.

The history reader works on one exact BSSID at a time, while capture acquisition writes independently. It reads retained original bytes on demand. It shows field variants and their observation times including SSID, security, authentication, primary channel, advertised PHY, country, setup clues and WPS product claims. The offline pass also decodes advertised group and pairwise ciphers, management-frame protection flags, vendor element prefixes and extension IDs. When a BSS Load element exists, it displays the station count and utilization reported by the AP. A handset measurement of channel utilization would require independent receiver support. The displayed element counts identify both understood and opaque top-level elements. A summary view limits product alternatives to four per attribute per dwell and other variants to 32 per field. Additional raw evidence stays in the original file. A source issue is counted even after the 64 displayed diagnostic messages.

The capture snapshot length is 65,535 bytes. Bad-FCS, malformed or off-channel observations do not acquire valid beacon measurements. A PCAP may still have a truncated frame or kernel drops. Transmitters may omit WPS or omit its product description. Even a full WPS product description is a claim made by that transmitter. Equipment ownership, a physical enclosure, a camera stream, distance and intent need independent evidence. One access point can advertise several interfaces. Equal addresses across captures are reviewed as one address history, with dates and source labels. Copied files can contain repeated source observations. Historical evidence never becomes fresh reception on reopening.

Existing one-line sweeps lack the discarded information elements. If the original classic radiotap PCAP survives, Pocket can decode it. Unsupported formats and corrupt captures are indicated separately. Reanalysis neither transmits nor changes observations, registry labels or site baselines.

## Reading an original frame

Source timestamps distinguish the measurement time, the transmitter’s own clock, and any receiver clock supplied in radiotap. The driver determines which receiver fields it reports. The inspector shows presence masks, available signal and noise, the original header and the complete captured frame contents. Each information element has its ordered ID, length, field name when known, available interpretation and exact bytes. A private JSON page also carries a SHA-256 hash of each stored frame. Partial records, absent fields, and undecoded vendor values remain visible. The parser can read eight matching advertisements or 4,096 capture records in a page. The next cursor continues at the next complete record. One page is a view, while **Include originals** exports the complete capture. The decoder currently supports classic radiotap PCAPs and the instrument’s 65,535-byte frame limit. [Radiotap fields](https://radiotap.org/fields/defined) · [Wireshark 802.11 field reference](https://www.wireshark.org/docs/dfref/w/wlan.html)

Future decoder coverage can be measured on an owned AP by comparing the same original PCAP with Wireshark. Record the driver-provided fields and the recurring unexplained element IDs and vendor prefixes. Implement a new meaning from a public specification or manufacturer documentation, test it against saved bytes, then reopen the original to recover the new evidence. A longer dwell or a later targeted listen can reveal intermittent fields. Silence and opaque vendor bytes leave those meanings unresolved.

## Offline address registry

The packaged lookup contains 51,885 public assignment prefixes from the Acer's `ieee-data` package version `20240722build1`. It matches 36, 28 and 24 bits in that order. Duplicate prefixes retain distinct registrants. Locally administered addresses receive no manufacturer attribution. The prefix holder can be a radio module supplier. WPS manufacturer and model claims have separate provenance. Lookup requires no network, and no observed address is submitted to an external service.

Rebuild the deterministic local mirror with `python3 tools/build_wifi_prefixes.py /usr/share/ieee-data scripts/dd_wifi_prefixes.tsv.gz`. The input SHA-256 digests are listed below. Only organization names and assignment prefixes are distributed. [IEEE Registration Authority](https://standards.ieee.org/products-programs/regauth/) · [OUI public listing redistribution notice](https://sources.debian.org/src/ieee-data/20240722/debian/copyright/) · [WPS public attribute definitions](https://w1.fi/wpa_supplicant/devel/wps__defs_8h_source.html)

| Public registry | SHA-256 |
| --- | --- |
| MA-L | `10eb44aeb98ae829a1fb85e772c268a94c14ba437b7663545109405f639379d2` |
| MA-M | `b875206fa5b2ccd229bc61da781ea838df56c34511465f620c22a1a284a5618c` |
| MA-S | `07ee8fb2324a46282fbe8b5aaf99b7567514e174c02ab3794cb1c6124e018ce1` |
| IAB | `2432ca5b287e2734f9930209e17b70edc6cb784e5ffddefe37e924c976b99737` |

## Bench validation

Product `44a1f35415c48dc699d0244cfa89d05318a492d4`. Both unsigned packages reproduced byte for byte in a separate clean checkout and the installer verified its tool fingerprint in a disposable ordinary-user prefix. Android unit and lint tasks passed. The four classic-PCAP variants agreed with offline tcpdump. Wireshark’s independent tshark decoder read the synthetic receiver frequency at 2,412 MHz, advertised primary channel 6, both cipher selectors 4 (CCMP), AKM selector 8 (SAE), both WPS product strings and AP-reported station count 2 and utilization 128/255.

A regression kept a model clue from one beacon across the following 100 beacons that omitted it. It carried a later, different advertised model as separate evidence. Ten paged synthetic packets reconstructed byte-for-byte from the ordered inspector fields, including duplicate unknown elements and the trailing FCS bytes. Tests covered a missing RSSI, truncated elements, unfinalized legacy logs, SQLite-only imports, protocol filters, damaged tails, hash-preserving original export and rejection of invalid source selectors. On API 33, 21 events appeared before the terminal receipt and all 1,080 original offsets, timestamps and signal measurements matched after restart. This is synthetic RF evidence.

## Handset acceptance

Finish any existing survey and verify its managed Wi-Fi recovery before installing the owner-signed APKs and matching backend. Use one owned access point and a short supervised sweep. Check that a beacon appears in Live before completion, the decoder backlog drains, and the measured RSSI, channel and advertised fields agree in the saved original and UI. Reopen the BSSID history, run a short targeted hold and repeat the history check. Cancel a second dwell and inspect the saved prefix, recovery receipt, association and IP. Export metadata and then originals, check SHA-256 and compare a captured beacon with an independent offline decoder. Physical acceptance of this candidate remains open until recorded.

## Rollback

The previous checkpoint is `e87bfde48fbd5f19240ee2367484908df77c56af`. Android schema 13 is unchanged. Retain the previous owner-signed releases, matching backend, private application backup, complete survey directories and the Termux installer backup. For a return to the prior application logic use an owner-signed forward recovery build with higher version codes and its matching backend. Reinstall the reviewed earlier backend while idle. Do not uninstall either app or clear its data. Old versions can read their earlier reports but lack the new PCAP decoder and history view.
