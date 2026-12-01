# DD Pocket internal security milestone: 0.3.3-dev

DD Pocket is a private, internal-use protective diagnostic instrument for Digital Dropkick's authorized household and workspace environments. It is not a commercial product or a certification of absence of surveillance equipment. Prioritize reliable local tools and recovery over dashboard styling. No decryption, private communications inspection, or remote identifier uploads are required.

## First validate the PCAP analyzer

    bash tests/monpcap.sh
    bash tests/monbaseline.sh
    bash install.sh --check
    bash install.sh --apply

Use existing authorized lab PCAPs with monpcap. This release does not change live radio control. Hardware validation of the streaming monobserve path remains outstanding. Test it independently for 60 seconds on the configured owned AP and verify recovery.

## Frozen Wi-Fi reference

Use at least three reviewed surveys taken during ordinary conditions, preferably at different normal times. Existing imported surveys count. A reference is a record of observations, not a list of approved hardware. Label known APs independently using moninventory label.

    moninventory history home
    monbaseline create home normal --count 3 --confirm
    monbaseline show home normal
    monbaseline check home normal

The reference stores exact database survey IDs, timestamps and recorded source digests. It depends on the retained SQLite inventory and never automatically incorporates subsequent scans. Interactive approval confirms the exact selected survey set. Use a distinct name for an explicitly revised reference. FieldKit options 15 and 16 expose creation and comparison. No automated schedule or notifications yet.

The check compares the latest later imported survey with the union of baseline observations. New AP/frequency pairs with at least five samples on a frequency observed in at least two reference surveys enter a review queue; weaker evidence is shown separately. These cutoffs are initial heuristics, not validated threat probabilities. Missing labeled APs are distinguished from missing coverage. Signal range checks apply only to labeled APs with repeated reference observations and sufficient current samples. RSSI varies even for stationary equipment. A changed address/frequency does not establish device identity, arrival or location.

All reports and references remain local. No new device is automatically trusted, blocked, or labeled malicious. A negative result is not evidence that offline or silent recording devices are absent. The feature does not collect new traffic or require root. The new fixture tests and deployment remain to be executed; do not claim hardware validation until results are available.

Existing data and main are unchanged.
