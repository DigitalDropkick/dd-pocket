#!/usr/bin/env python3
"""Read-only field activity screen. Authorize the socket's Tailscale peer before serving any route."""
import configparser
import contextlib
from collections import OrderedDict
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import ipaddress
import json
import math
from pathlib import Path
import re
import sqlite3
import subprocess
import threading
import time
from urllib.parse import parse_qs, urlsplit
from phone_activity import sample
from pocket_sync import Phone, SyncError

HERE = Path(__file__).resolve().parent
STATUS = Path.home() / ".local/state/dd-pocket-sync/status.json"
POCKET = "station:dd-pocket"
WINDOWS = {"15m":900, "1h":3600, "6h":21600, "24h":86400, "7d":604800, "all":None}
ASSETS = {"/":("index.html","text/html; charset=utf-8"),
          "/screen.css":("screen.css","text/css; charset=utf-8"),
          "/screen.js":("screen.js","application/javascript; charset=utf-8")}
NODE = re.compile(r"![0-9a-fA-F]{8}")
BUCKETS = 48


def num(v):
    return v if type(v) in (float, int) and math.isfinite(v) else None


def unpack(raw):
    try:
        result = json.loads(raw or "{}")
        return result if isinstance(result, dict) else {}
    except (TypeError, ValueError):
        return {}


def public_row(r):
    """Explicit fields only. Never send position coordinates or message content to this view."""
    scope, node, kind, observed, received, measured, raw_m, raw_e, ident = r
    m,e = unpack(raw_m),unpack(raw_e)
    packet_id = m.get("packet_id", e.get("packet_id"))
    radio = scope.removeprefix("radio:")
    return dict(source="pocket" if scope == POCKET else "radio", kind=kind, node=node if NODE.fullmatch(node or "") else None,
                receiver=None if scope==POCKET else radio if NODE.fullmatch(radio) else None,
                time=observed, ingested=received, measurement_time=num(measured),
                rssi=num(m.get("rssi",e.get("rssi"))), snr=num(m.get("snr",e.get("snr"))),
                packet_id=packet_id if type(packet_id) is int else None,
                path=m.get("path") if m.get("path") in ("relayed","unknown","no_hop_decrement","direct") else None,
                hop_start=num(e.get("hop_start")),hop_limit=num(e.get("hop_limit")), relay=num(e.get("relay_node")),
                next_hop=num(e.get("next_hop")), via_mqtt=e.get("via_mqtt") is True,
                paired=bool(m.get("receiver_position_id")), accuracy=num(m.get("accuracy_m")),
                position_ref=m.get("receiver_position_id") if scope==POCKET else None,
                row_key=ident if scope==POCKET else None)


def archive_activity(state, start, end):
    """Group complete archives by their completion time. Count each session's accepted version once."""
    groups = {}
    sessions = records = pending = 0
    for pointer in (state / "sessions").glob("*.json"):
        try:
            sha = json.loads(pointer.read_bytes())["sha256"]
            if not isinstance(sha, str) or not re.fullmatch("[0-9a-f]{64}", sha):
                raise ValueError()
            entry = json.loads((state / "field-summaries" / (sha + ".json")).read_bytes())
            if entry["version"] != 1 or entry["sha256"] != sha or entry["records"] != sum(g["records"] for g in entry["groups"].values()):
                raise ValueError()
            if (start is not None and entry["ended"] < start) or entry["ended"] > end:
                continue
            sessions += 1
            records += entry["records"]
            for name, g in entry["groups"].items():
                total = groups.setdefault(name, {"records": 0, "rssi_count": 0})
                total["records"] += g["records"]
                if g.get("rssi_count"):
                    total["rssi_count"] += g["rssi_count"]
                    total["rssi_min"] = min(total.get("rssi_min", g["rssi_min"]), g["rssi_min"])
                    total["rssi_max"] = max(total.get("rssi_max", g["rssi_max"]), g["rssi_max"])
        except (OSError, ValueError, KeyError, TypeError):
            pending += 1
    return dict(sessions=sessions, records=records, groups=groups, pending=pending)


def feed(path, status_path, receiver, source, window, *, current=None, until=None):
    current = current or time.time()
    if source not in ("all","pocket","radio") or window not in WINDOWS:
        raise ValueError("invalid filter")
    if until is not None and (type(until) is not int or until<=0 or until>current or WINDOWS[window] is None):
        raise ValueError("invalid history end")
    end = current if until is None else until
    with contextlib.closing(sqlite3.connect(path.absolute().as_uri()+"?mode=ro",uri=True,timeout=2)) as db:
        db.execute("PRAGMA query_only=ON")
        db.execute("BEGIN")
        # Only publish locally received RF from radio scopes. MQTT and local events stay out of the live screen.
        scopes = [r[0] for r in db.execute("SELECT DISTINCT scope FROM network_observations WHERE scope GLOB 'radio:*'")]
        def selector(name):
            if name == "pocket":
                return "scope=?", [POCKET]
            if not scopes:
                return "0", []
            marks=','.join('?' for _ in scopes)
            return (f"scope IN ({marks}) AND kind IN ('packet','telemetry','position','ack','user','neighborinfo','traceroute','message') "
                    "AND node<>substr(scope,7) AND coalesce(json_extract(evidence,'$.simulated'),0)=0 "
                    "AND coalesce(json_extract(evidence,'$.via_mqtt'),0)=0 "
                    "AND (coalesce(json_extract(evidence,'$.transport'),0) BETWEEN 1 AND 4 "
                    "OR json_type(measurements,'$.rssi') IN ('integer','real') OR json_type(evidence,'$.rssi') IN ('integer','real'))",
                    scopes)
        newest={}
        for key in ("pocket","radio"):
            clause,args=selector(key)
            # First use the scope/time index per receiver; avoid a full-history scan merely for source health.
            if key=="radio":
                values=[]
                for scope in scopes:
                    value=db.execute("SELECT observed FROM network_observations WHERE scope=? AND "+clause+
                                     " AND observed<=? ORDER BY observed DESC LIMIT 1",[scope,*args,current]).fetchone()
                    if value: values.append(value[0])
                newest[key]=max(values,default=None)
            else:
                newest[key]=db.execute("SELECT max(observed) FROM network_observations WHERE scope=? AND observed<=?",(POCKET,current)).fetchone()[0]
        chosen=["radio","pocket"] if source=="all" else [source]
        if WINDOWS[window] is None:
            lows=[]
            for name in chosen:
                clause,args=selector(name)
                val=db.execute("SELECT min(observed) FROM network_observations WHERE "+clause+" AND observed<=?",[*args,current]).fetchone()[0]
                if val is not None:lows.append(val)
            start=min(lows,default=current-900)
        else:start=end-WINDOWS[window]
        span=max(end-start,1); width=span/BUCKETS
        buckets={s:[0]*BUCKETS for s in ("radio","pocket")}
        totals={}; signals=[]; recent=[]; matched_positions={}
        for name in chosen:
            clause,args=selector(name)
            where=clause+" AND observed>=? AND observed"+("<?" if until is not None else "<=?");params=[*args,start,end]
            for idx,n in db.execute("SELECT min(?,cast((observed-?)/? AS INTEGER)), count(*) FROM network_observations WHERE "+where+" GROUP BY 1",[BUCKETS-1,start,width,*params]):
                buckets[name][max(0,idx)]=n
            totals[name]=sum(buckets[name])
            fields="scope,node,kind,observed,ingested,measurement_time,measurements,evidence,ident"
            recent.extend(public_row(r) for r in db.execute("SELECT "+fields+" FROM network_observations WHERE "+where+" ORDER BY observed DESC,ident DESC LIMIT 60",params))
            # Actual measured samples. A display bound is explicit and independent of the full activity counts.
            query=("SELECT "+fields+" FROM network_observations WHERE "+where
                   +" AND (json_type(measurements,'$.rssi') IN ('integer','real') OR json_type(evidence,'$.rssi') IN ('integer','real')) "
                    "ORDER BY observed DESC,ident DESC LIMIT 96")
            signals.extend(public_row(r) for r in db.execute(query,params))
        recent=sorted(recent,key=lambda r:r["time"],reverse=True)[:60]
        for event in recent:
            if event["source"]=="pocket":
                event["receiver"]=receiver
                ref=event.pop("position_ref")
                if ref:
                    if ref not in matched_positions:
                        point=db.execute("SELECT node,measurements FROM network_observations WHERE scope=? AND ident=? AND kind='position'",(POCKET,ref)).fetchone()
                        valid=bool(point and point[0]==receiver)
                        matched_positions[ref]=(valid,num(unpack(point[1]).get("accuracy_m")) if valid else None)
                    event["paired"],event["accuracy"]=matched_positions[ref]
            event.pop("row_key",None);event.pop("position_ref",None)
        for r in signals:
            r.pop("row_key",None);r.pop("position_ref",None)
        try: sync=json.loads(status_path.read_text())
        except (OSError,ValueError):sync={}
        status={k:sync.get(k) for k in ("last_success","checked_at","result","archives_verified","journal_records","receiver_surveys","packets","positions","error")}
        return dict(generated=current,start=start,end=end,history=until is not None,window=window,source=source,newest=newest,
                    totals=totals,buckets=buckets,events=recent,
                    signals=[{k:r[k] for k in ("source","time","rssi","snr")} for r in sorted(signals,key=lambda r:r["time"])],
                    archive=archive_activity(status_path.parent, None if window=="all" else start,
                                             math.nextafter(end,-math.inf) if until is not None else end),sync=status,receiver=receiver)


class FieldServer(ThreadingHTTPServer):
    daemon_threads=True
    def __init__(self, cfg):
        self.cfg=cfg
        self.ids=set(cfg["allowed_ids"].split(","))
        self.cache=OrderedDict(); self.peers={}; self.mutex=threading.Lock()
        self.phone=Phone(cfg); self.phone_lock=threading.Lock()
        self.handset_cache=None
        self.slots=threading.BoundedSemaphore(10)
        super().__init__((cfg["bind"],cfg.getint("view_port")),Handler)

    def verified_peer(self, addr):
        t=time.monotonic()
        if self.peers.get(addr,0)>t:return True
        try:
            ip=ipaddress.ip_address(addr)
            if ip not in ipaddress.ip_network("100.64.0.0/10"):return False
            p=subprocess.run(["/usr/bin/tailscale","whois","--json",str(ip)],capture_output=True,timeout=2,check=True)
            sid=json.loads(p.stdout)["Node"]["StableID"]
        except (KeyError,ValueError,OSError,subprocess.SubprocessError):return False
        if sid not in self.ids:return False
        self.peers[addr]=t+20
        return True

    def current(self, source, window, until=None):
        with self.mutex:
            key=(source,window,until); item=self.cache.get(key)
            if item and time.monotonic()<item[0]:return item[1]
            obj=feed(Path(self.cfg["database"]).expanduser(),STATUS,self.cfg["receiver"],source,window,until=until)
            data=json.dumps(obj,separators=(",",":"),allow_nan=False).encode()
            self.cache[key]=(time.monotonic() + (3 if window not in ("all","7d") else 12),data)
            self.cache.move_to_end(key)
            if len(self.cache)>24:self.cache.popitem(last=False)
            return data


    def handset(self):
        with self.phone_lock:
            t=time.monotonic()
            if self.handset_cache and t<self.handset_cache[0]:
                return self.handset_cache[1]
            try:
                result=sample(self.phone)
            except (SyncError,OSError,ValueError,UnicodeError):
                result={"result":"unavailable","checked":time.time()}
            data=json.dumps(result,allow_nan=False,separators=(",",":")).encode()
            self.handset_cache=(time.monotonic()+8,data)
            return data


class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass  # No URLs, addresses, query details or identifiers in the journal.

    def setup(self):
        super().setup()
        self.connection.settimeout(8)

    def answer(self,code,data,content):
        self.send_response(code)
        for k,v in {"Content-Type":content,"Content-Length":str(len(data)),"Cache-Control":"no-store",
                    "X-Content-Type-Options":"nosniff","X-Frame-Options":"DENY","Referrer-Policy":"no-referrer",
                    "Content-Security-Policy":"default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'"}.items():
            self.send_header(k,v)
        self.end_headers()
        try:self.wfile.write(data)
        except (BrokenPipeError,ConnectionResetError):pass

    def do_GET(self):
        if not self.server.slots.acquire(blocking=False):
            return self.answer(503,b"Busy","text/plain")
        try:
            expected=self.server.cfg["bind"]+":"+self.server.cfg["view_port"]
            if self.headers.get("Host","") != expected or not self.server.verified_peer(self.client_address[0]):
                return self.answer(403,b"Private station screen","text/plain")
            url=urlsplit(self.path)
            if url.path in ASSETS and not url.query:
                f,mime=ASSETS[url.path];return self.answer(200,(HERE/f).read_bytes(),mime)
            if url.path=="/api/handset" and not url.query:
                return self.answer(200,self.server.handset(),"application/json")
            if url.path!="/api/activity":return self.answer(404,b"Not found","text/plain")
            args=parse_qs(url.query,keep_blank_values=True,max_num_fields=3)
            if set(args)-{"source","window","until"} or any(len(v)!=1 for v in args.values()):
                raise ValueError("Invalid filter")
            source=args.get("source",["all"])[0];window=args.get("window",["15m"])[0]
            if source not in ("all","radio","pocket") or window not in WINDOWS:raise ValueError("Invalid filter")
            until=int(args["until"][0]) if "until" in args else None
            return self.answer(200,self.server.current(source,window,until),"application/json")
        except ValueError:self.answer(400,b"Invalid filters","text/plain")
        except (OSError,sqlite3.Error):self.answer(503,b"Station database unavailable","text/plain")
        finally:self.server.slots.release()


if __name__=="__main__":
    cfg=configparser.ConfigParser(interpolation=None)
    with (Path.home()/".config/dd-pocket-sync/config.ini").open() as f:cfg.read_file(f)
    c=cfg["sync"]
    if ipaddress.ip_address(c["bind"]) not in ipaddress.ip_network("100.64.0.0/10"):
        raise SystemExit("Use the local Tailscale IPv4 address")
    FieldServer(c).serve_forever()
