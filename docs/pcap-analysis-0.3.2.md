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

The new source and synthetic tests are committed; they have not yet been executed. Validate the offline analyzer against saved monlab captures first. Validate the live streaming path separately against the owned GL.iNet lab. Main and BLE branches are not modified. No actual user capture or network identifiers are committed.

Technical references: https://radiotap.org/fields/defined and https://www.tcpdump.org/manpages/pcap-savefile.5.html
