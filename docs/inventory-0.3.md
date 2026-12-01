# DD Pocket 0.3.0-dev: local inventory

The first native survey on December 1, 2026 reported 66 BSSID/frequency pairs and 1,715 valid beacons, with verified observations on 11 of 12 selected frequencies. Normal Wi-Fi association and an IP address were verified afterward.

The new inventory utility imports explicit survey directories into a private SQLite database under ~/.local/share/dd-pocket/inventory.sqlite3. It does not access the network, invoke root, change Wi-Fi, or upload anything. Site labels separate surveys of authorized locations. No addresses or coordinates are required.

Usage:
    
    moninventory import home /path/to/original-survey-directory
    moninventory sites
    moninventory history home
    moninventory compare home
    moninventory label home 02:00:00:00:00:01 "My lab AP"

Import is explicit to avoid silently assigning a survey to the wrong site. Reimporting the same source path and unchanged report is idempotent; a changed report or different site assignment at that path is rejected. Source report bytes are hashed, and sample totals must reconcile with reported channel coverage. Survey order uses the local timestamp encoded in the original survey directory name, not UTC or the time of import.

Comparison uses the latest two imported surveys of a site. Previously observed frequencies and frequencies without verified observations are handled separately. Labels attach to BSSIDs within a site; they do not establish physical identity. A newly observed AP is not necessarily new to the location; absence is not proof of departure. Channel coverage is incomplete and RSSI varies with conditions.

Deployment: run bash tests/moninventory.sh before installer apply. Tests use synthetic observations and a temporary HOME, not operational data. The new test suite and device integration have not yet been executed. Existing captures, survey files and private configuration are preserved. Keep inventory.sqlite3 and operational data out of Git. Main is unchanged.
