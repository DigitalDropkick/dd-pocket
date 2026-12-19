"""Demand-driven live aggregate from Pocket's durable field journal. No phone writes or radio commands."""
import shlex
import time

DB = "/data/data/com.digitaldropkick.pocket.internal/databases/rf-field-v1.db"
WINDOW = 60
LABELS = {
    ("Bluetooth LE","advertisement"):"BLE advertisements",
    ("Android Wi-Fi","platform_update"):"Wi-Fi scan updates",
    ("Android Wi-Fi","platform_cache"):"Wi-Fi cached rows",
    ("Bluetooth Classic","classic_response"):"Bluetooth Classic responses",
    ("Native Wi-Fi","beacon"):"Native Wi-Fi beacons",
    ("Native Wi-Fi","dwell"):"Native dwell reports",
    ("Phone Bluetooth","local_event"):"Local Bluetooth events",
}
MEASURED = {"BLE advertisements","Wi-Fi scan updates","Bluetooth Classic responses","Native Wi-Fi beacons"}
JOURNAL = {"Receiver fixes","Mesh packet journal rows","Receiver status records"}


class ClockMismatch(ValueError):
    """A handset measurement cannot safely be aged against the station clock."""


def query(now_ms=None, *, recent_native=False):
    """Use ordinary SQL. Android's system sqlite lacks JSON1. Restrict output to fixed labels and totals."""
    labels=" ".join("WHEN src='%s' AND category='%s' THEN '%s'"%(src,cat,label) for (src,cat),label in LABELS.items())
    expr = str(int(now_ms)) if now_ms is not None else "(cast(strftime('%s','now') as integer)*1000+999)"
    active=f"state='collecting' AND ended IS NULL AND started<={expr} AND started+duration*1000+5000>={expr}"
    # BeaconJournal records native sessions independently of Android field_run.
    # The opt-in preview asks for recent measurements, not native run state.
    include = (" OR (f.id IS NULL AND o.src='Native Wi-Fi' AND o.category='beacon' AND o.sid<>'')"
               if recent_native else "")
    return f"""PRAGMA query_only=ON; BEGIN;
    SELECT 'V',user_version FROM pragma_user_version;
    SELECT 'A',count(*) FROM field_run WHERE {active};
    SELECT 'U',count(*) FROM receiver_run WHERE ended IS NULL;
    WITH samples AS (
      SELECT CASE {labels} ELSE 'Other recorded rows' END AS family,t,
        CASE WHEN src IN ('Bluetooth LE','Bluetooth Classic')
             THEN CASE WHEN signal BETWEEN -127 AND 126 THEN signal END
             WHEN signal BETWEEN -160 AND 0 THEN signal END AS valid_rssi
      FROM observation o LEFT JOIN field_run f ON f.id=o.sid
      WHERE (({active}){include}) AND o.t>{expr}-60000 AND o.t<={expr}
    )
    SELECT 'G',family,count(*),max(t),min(valid_rssi),max(valid_rssi)
      FROM samples GROUP BY family;
    SELECT 'E',CASE WHEN e.kind='fix' THEN 'Receiver fixes' WHEN e.kind='packet' THEN 'Mesh packet journal rows'
                   ELSE 'Receiver status records' END,count(*),max(e.t)
      FROM session_event e JOIN receiver_run r ON r.id=e.sid
      WHERE r.ended IS NULL AND e.t>{expr}-60000 AND e.t<={expr} GROUP BY 2;
    COMMIT;"""


def sample(phone, *, recent_native=False):
    # The observation window uses the handset clock. Compare it with the station clock before displaying age.
    script="date +%s; sqlite3 -batch -bail -readonly "+DB+" "+shlex.quote(query(recent_native=recent_native))
    raw=phone.command(script, root=True, timeout=7).decode("ascii").splitlines()
    if not raw or not raw[0].isdigit():raise ValueError("Unrecognized phone clock")
    clock=int(raw[0])
    if abs(clock-time.time())>12:raise ClockMismatch("Station and handset clocks disagree")
    return parse(raw[1:],clock)


def parse(lines, clock):
    groups={};meta={}
    for line in lines:
        fields=line.split("|")
        if fields[0] in meta or (len(fields)>1 and fields[1] in groups):
            raise ValueError("Duplicate handset sample")
        if fields[0] in ("V","A","U") and len(fields)==2:
            meta[fields[0]]=int(fields[1]);continue
        if fields[0]=="G" and len(fields)==6 and fields[1] in set(LABELS.values())|{"Other recorded rows"}:
            name,n,stamp=fields[1:4]
            g={"records":int(n),"last":int(stamp)/1000}
            if name in MEASURED and fields[4] and fields[5]:
                g["min"]=float(fields[4]);g["max"]=float(fields[5])
            groups[name]=g
        elif fields[0]=="E" and len(fields)==4 and fields[1] in JOURNAL:
            groups[fields[1]]={"records":int(fields[2]),"last":int(fields[3])/1000}
        else:raise ValueError("Unexpected live-sample format")
    if meta.get("V")!=13 or "U" not in meta or "A" not in meta:raise ValueError("Unsupported field schema")
    return dict(result="available",checked=clock,window=WINDOW,field_runs=meta["A"],receiver_runs=meta["U"],groups=groups)
