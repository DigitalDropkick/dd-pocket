# DD Pocket 0.3.2-dev: wireless diagnostics

Install only after the synthetic test passes:
    
    bash tests/monpcap.sh
    bash install.sh --check
    bash install.sh --apply

## Offline analysis

    monpcap /path/to/capture.pcap
    monpcap /path/to/*.pcap
    monpcap /path/to/capture.pcap --json-out /path/to/new-report.json

Use authorized captures. The analyzer reads classic libpcap version 2.4, link type 127 (radiotap); not PCAPNG. It supports little/big endian, micro/nanosecond timestamps and initial standardized radiotap fields. Unknown later radiotap fields are skipped, not decoded. It summarizes each capture separately. Existing monlab files contain only beacons. No root, radio changes, networking, payload decoding, or client address export is needed for analysis. The source capture itself is not redacted or modified.

Frame counts, signal summaries, reported noise, legacy rate distributions, management subtypes, data directions, retry/protection flags, beacon interval, and observed privacy/RSN/WPA information are available. The absence of an information element in a truncated beacon is not proof it was absent on air. Retry percentages are fractions of captured data frames, not the true network retry rate. Reported noise is driver supplied. Ten-second UTC-aligned bins count observed frames; empty bins are omitted. Neither frame counts nor legacy rates measure throughput or channel utilization. An observed management event is not proof of an attack.

## Longer observation

    monobserve --authorized 5200 60
    monobserve --authorized 2412 180

Uses only the configured local lab BSSID for the selected frequency and requires explicit authorization. Initial duration bounds: 15-300 seconds. Normal Wi-Fi temporarily disconnects. Bluetooth internet is optional, not guaranteed by this command. Shared lock and checked recovery are inherited from existing radio utilities. Ctrl+C stops the session; after the lock releases, wifiup is available; normal reboot is fallback.

The capture is streamed in classic PCAP format through the parser with a 256-byte snapshot limit. A portion of a frame body may exist transiently in the stream, but the parser never decodes application data or exports it. No raw PCAP is retained by monobserve; local JSON aggregates and tcpdump diagnostic counts are stored under ~/.local/share/dd-pocket/pcap-reports/. It includes only the selected AP in the report, and independently validates the BSSID. No individual client addresses, credentials, or payload data are exported. No transmission, decryption, or active interference.

## Validation boundary

Run `bash tests/monpcap.sh` on the Acer with Python, Bash and tcpdump available. The suite generates synthetic captures and uses tcpdump's offline reader. It compares both byte orders with both timestamp units, file/stream results, a known timestamp, signal, frequency and the original bytes. Malformed records, unsupported link types and PCAPNG must fail. The driver-specific and live streaming paths need separate authorized physical checks.

Each capture in `dd-pocket-pcap-metadata-v1` now includes `observation_status` and `observation_reason`. A usable in-scope frame yields `observed` and a null reason. A valid header with zero records yields `insufficient_observations` and `empty_capture`. Records present but entirely excluded or undecodable yield `insufficient_observations` and `no_usable_frames`. The existing counters explain the exclusions. One observed frame establishes reception only for that sample.

Valid insufficient captures still produce a report and exit 0. A malformed input returns an error before the requested JSON is created. In multi-file reports the status applies to each individual capture. Readers of older v1 reports can fall back to the AP array and record counts. The streaming radio wrapper continues to require actual frames at the expected frequency for success.

Technical references: https://radiotap.org/fields/defined and https://www.tcpdump.org/manpages/pcap-savefile.5.html
