# Collect a quiet-home reference

This is one condition at one site. Keep the phone at the same location and note which owned devices are powered on. Use local time for all four rounds. Keep device names, addresses, screenshots and reports on your own equipment.

| When | What to record |
| --- | --- |
| Before each phone survey | Refresh the home access point's **currently associated wireless clients**. Record the time, wireless total, expected and still unidentified counts. If a page combines wired, wireless or offline entries, use its actual label and record which counts are unknown. An edge router's DHCP leases can corroborate addressing. A lease may persist after departure. |
| Round 1, then about +20 and +45 minutes | Run one bounded Wi-Fi survey per round and verify recovery before the next. Optionally use the installed dashboard's 30-second BLE scan with Bluetooth already enabled. Record BLE outcome, observed address count and truncation separately. |
| After reviewing and freezing rounds 1–3, about +70 minutes | Take a fourth survey under the same conditions and compare with the frozen reference. If the reference is still under review, retain the observations and keep the fourth sample out of the proposed training set. |

On a Nighthawk in AP mode, look for **Attached Devices** and the wireless connection type or band if the model exposes it. Count only current wireless rows for the relevant SSID. When the FortiGate provides DHCP, its optional read-only `execute dhcp lease-list <home-interface>` shows leases on the named interface. The wireless association list belongs to the device serving Wi-Fi. [NETGEAR attached devices](https://kb.netgear.com/24230/How-do-I-view-the-devices-on-my-network-from-my-Nighthawk-router) · [FortiOS DHCP CLI](https://docs.fortinet.com/document/fortigate/7.6.3/cli-reference/329164585/execute-dhcp)

## Collect at the handset

Use local Termux with the phone in hand and connected to the expected home Wi-Fi. The command temporarily interrupts the OnePlus Wi-Fi, listens for AP beacons on 12 selected frequencies, restores managed Wi-Fi and imports a successful survey. Keep the same site label through the four rounds. A different label keeps this condition separate from an existing `home` baseline.

```sh
site="home_quiet_$(date +%Y%m%d)"
command -v monscan monreport moninventory monbaseline wifiup
monscan --authorized --site "$site"
```

Run once per round. Confirm the recovery message, local return to the expected SSID and successful site import. If the installed version rejects the site option, tuning fails or recovery is unverified, stop and retain the partial result. The recovery helper checks association and an IP address. Check the intended network on the handset. Record verified frequencies, gaps and the AP/frequency count. The Wi-Fi survey sees AP announcements. A regular client phone or laptop need not advertise any AP. [Survey implementation](../scripts/monscan)

## Freeze before collecting the fourth sample

After three successful imports, inspect their timestamps and preview the exact membership in local Termux.

```sh
moninventory history "$site"
monbaseline create "$site" quiet_session --count 3
```

The reviewed version prints coverage for each selected survey and the number of surveys that heard beacons on each frequency. Check that the intended home AP frequencies were observed in at least two of the three rounds. A time window with zero usable observations deserves another measurement. On an older installation that lists only timestamps, the following optional local check reads the last three imports for this site and prints coverage only. It opens the existing database read-only. [Reviewed baseline source](https://github.com/DigitalDropkick/dd-pocket/blob/ef26b396b7ea07199d30cb6cce4c5d45f36831dc/scripts/monbaseline)

```sh
python - "$site" <<'PY'
import sqlite3, sys
from collections import Counter
from pathlib import Path
database = Path.home() / ".local/share/dd-pocket/inventory.sqlite3"
with sqlite3.connect(database.as_uri() + "?mode=ro", uri=True) as db:
    surveys = db.execute("SELECT id,captured FROM surveys WHERE site=? ORDER BY captured DESC,id DESC LIMIT 3", (sys.argv[1],)).fetchall()
    totals = Counter()
    for sid, timestamp in reversed(surveys):
        rows = db.execute("SELECT frequency,status,valid_beacons FROM coverage WHERE survey_id=? ORDER BY frequency", (sid,)).fetchall()
        heard = [f for f, status, n in rows if status == "observed" and n > 0]
        totals.update(heard)
        print(timestamp, f"{len(heard)}/{len(rows)} verified", *heard)
    print("MHz verified in two or more surveys:", sorted(f for f, n in totals.items() if n >= 2))
PY
```

Once you have reviewed the selected dates and coverage, use interactive confirmation **before importing round 4**. Creation selects the most recent three surveys for this site. If you need to collect round 4 before approval, run just `monscan --authorized` locally and retain its exact survey directory. After approving the intended first three and verifying round 4 recovery and coverage, import that directory with `moninventory import "$site" "$survey_dir"` for the comparison.

```sh
monbaseline create "$site" quiet_session --count 3 --confirm
```

After the fourth successful survey, run `monbaseline check "$site" quiet_session`. Record the coverage and the number of changes needing review. A new AP can be nearby equipment. Investigate unexplained network membership against the AP's association records. Investigate suspected system access against that system's own successful session or action records. Revisit the reference later under normal household conditions with a distinct label.
