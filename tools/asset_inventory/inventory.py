#!/usr/bin/env python3
"""Refresh a private owner-scoped DD Pocket inventory using pinned existing SSH routes."""

import argparse
import datetime as dt
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import uuid
from collections import Counter, defaultdict
from pathlib import Path

from reconcile import appliance, bluetooth_address, infrastructure, mac, reconcile

HERE = Path(__file__).resolve().parent
SSH = [
    "ssh",
    "-T",
    "-oBatchMode=yes",
    "-oStrictHostKeyChecking=yes",
    "-oUpdateHostKeys=no",
    "-oClearAllForwardings=yes",
    "-oForwardAgent=no",
    "-oConnectTimeout=5",
    "-oConnectionAttempts=1",
    "-oControlMaster=no",
    "-oControlPath=none",
    "-oLogLevel=ERROR",
]
WINDOWS = 'powershell.exe -NoLogo -NoProfile -NonInteractive -Command "$s=[Console]::In.ReadToEnd(); & ([ScriptBlock]::Create($s))"'
FIELDS = ["interfaces", "controllers", "peripherals", "usb", "neighbors", "limitations"]


def read(path):
    return json.loads(Path(path).expanduser().read_text(encoding="utf-8-sig"))


def save(path, val):
    value = (
        val
        if isinstance(val, str)
        else json.dumps(val, indent=2, ensure_ascii=False) + "\n"
    )
    with tempfile.NamedTemporaryFile(
        "w", dir=path.parent, encoding="utf8", delete=False
    ) as f:
        f.write(value)
        tmp = f.name
    os.replace(tmp, path)


def validate(doc, expected):
    if (
        doc.get("schema") != "dd-pocket-host-v1"
        or not doc.get("hostname")
        or not doc.get("collected_at")
    ):
        raise ValueError("Missing host identity or timestamp")
    if expected and doc["hostname"].casefold() not in {
        name.casefold() for name in expected
    }:
        raise ValueError("Authenticated source reported a different hostname")
    dt.datetime.fromisoformat(doc["collected_at"].replace("Z", "+00:00"))
    if not all(isinstance(doc.get(k), list) for k in FIELDS):
        raise ValueError("Invalid host collections")
    if (
        dt.datetime.fromisoformat(doc["collected_at"].replace("Z", "+00:00")).tzinfo
        is None
    ):
        raise ValueError("Host collection time requires a timezone")
    for key in FIELDS:
        if key == "limitations":
            continue
        if len(doc[key]) > 8192 or not all(isinstance(item, dict) for item in doc[key]):
            raise ValueError("Invalid host collection entries")
    if any(
        not isinstance(item.get("name"), str)
        or item.get("medium") not in ("wifi", "ethernet", "virtual", "other")
        or not isinstance(item.get("ipv4", []), list)
        for item in doc["interfaces"]
    ):
        raise ValueError("Invalid interface metadata")
    return doc


def peer_map():
    try:
        run = subprocess.run(
            ["tailscale", "status", "--json"],
            capture_output=True,
            check=True,
            timeout=8,
        )
        d = json.loads(run.stdout)
        return [d["Self"], *d.get("Peer", {}).values()]
    except (OSError, ValueError, KeyError, subprocess.SubprocessError):
        return []


def route(opt, peer):
    if opt["platform"] == "local":
        return ["/usr/bin/python3", "-"]
    alias = opt["destination"]
    if not re.fullmatch(
        r"(?:[A-Za-z0-9_.-]+@)?[A-Za-z0-9][A-Za-z0-9._:-]*", alias
    ) or alias.startswith("-"):
        raise ValueError("Invalid configured SSH destination")
    cmd = list(SSH)
    if opt.get("port"):
        cmd += ["-p", str(int(opt["port"]))]
    if opt.get("known_hosts"):
        cmd += [
            "-oUserKnownHostsFile=" + opt["known_hosts"],
            "-oGlobalKnownHostsFile=/dev/null",
            "-oHostKeyAlgorithms=ssh-ed25519",
        ]
    if opt.get("identity_file"):
        cmd += ["-oIdentitiesOnly=yes", "-i", opt["identity_file"]]
    # Ensure the resolved SSH alias terminates at the selected Tailscale peer.
    if peer:
        g = subprocess.run(
            ["ssh", "-G", alias], capture_output=True, text=True, timeout=3, check=True
        )
        effective = next(
            s.split(" ", 1)[1]
            for s in g.stdout.splitlines()
            if s.startswith("hostname ")
        )
        allowed = {
            *peer.get("TailscaleIPs", []),
            peer.get("DNSName", "").rstrip("."),
            peer.get("DNSName", "").split(".")[0],
        }
        if effective.rstrip(".").casefold() not in {v.casefold() for v in allowed}:
            raise ValueError("SSH target and current Tailscale peer disagree")
    return cmd + [
        alias,
        {
            "linux": "/usr/bin/python3 -",
            "windows": WINDOWS,
            "appliance": "sh -s",
            "android": "sh -s",
        }[opt["platform"]],
    ]


def refresh(opt, peer):
    command = route(opt, peer)
    kind = opt["platform"]
    payload = (
        HERE
        / {
            "local": "linux.py",
            "linux": "linux.py",
            "windows": "windows.ps1",
            "android": "appliance.sh",
            "appliance": "appliance.sh",
        }[kind]
    ).read_bytes()
    p = subprocess.run(command, input=payload, capture_output=True, timeout=65)
    if p.returncode:
        err = p.stderr.decode(errors="replace")
        for word, detail in [
            ("Permission denied", "existing login declined"),
            ("Host key verification failed", "host key unverified"),
            ("No route", "no route"),
            ("timed out", "connection timed out"),
            ("changed", "host identity changed"),
        ]:
            if word.casefold() in err.casefold():
                raise ValueError(detail)
        raise ValueError("Collector exited with code " + str(p.returncode))
    text = p.stdout.decode("utf-8-sig")
    return validate(
        appliance(text) if kind in ("appliance", "android") else json.loads(text),
        opt["hostnames"],
    )


def site_visits(config):
    sites = defaultdict(lambda: defaultdict(list))
    seen = set()
    for item in config.get("site_surveys", []):
        path = Path(item["path"]).expanduser()
        raw = path.read_bytes()
        digest = hashlib.sha256(raw).hexdigest()
        key = (item["site"], digest)
        if key in seen:
            continue
        seen.add(key)
        report = json.loads(raw)
        if report.get("schema") not in ("dd-pocket-ble-v1", "dd-pocket-ble-v2"):
            raise ValueError("Site input is not a supported BLE survey")
        for o in report["observations"]:
            addr = bluetooth_address(o.get("address"))
            if addr:
                sites[item["site"]]["ble|" + addr].append(
                    dict(
                        survey=digest,
                        first=o.get("first_seen_utc"),
                        last=o.get("last_seen_utc"),
                        samples=o.get("samples"),
                        outcome=report.get("outcome"),
                        truncated=report.get("truncated"),
                        session_started=report.get("started_utc"),
                    )
                )
    for source in config.get("site_wifi_summaries", []):
        raw = Path(source["path"]).read_bytes()
        digest = hashlib.sha256(raw).hexdigest()
        site = source["site"]
        if (site, digest) in seen:
            continue
        seen.add((site, digest))
        for row in json.loads(raw)["observed_bssids"]:
            addr = mac(row.get("bssid"))
            count = row.get("surveys_observed")
            if isinstance(count, list) and all(type(v) in (int, str) for v in count):
                count = len(set(count))
            if not addr or type(count) is not int or count < 1:
                raise ValueError("Invalid aggregate AP survey count")
            sites[site]["wifi|" + addr].append(
                dict(
                    summary=digest,
                    reported_survey_count=count,
                    ssid=row.get("ssid"),
                    frequency_mhz=row.get("capture_frequency_mhz"),
                    beacons=row.get("beacons_on_bssid_and_frequency"),
                )
            )
    # Summaries can cover overlapping surveys. Use the largest reported count as a lower bound.
    return {
        site: {
            key: {
                "visits": max(
                    sum("survey" in item for item in v),
                    max(
                        (item.get("reported_survey_count", 0) for item in v), default=0
                    ),
                ),
                "records": v,
            }
            for key, v in ids.items()
        }
        for site, ids in sites.items()
    }


def snapshot(state):
    return {
        (key, idkey, addr)
        for key, d in state.items()
        for n in d["interfaces"]
        for idkey in ("current", "permanent")
        for addr in [mac(n.get(idkey))]
        if addr and n["medium"] in ("ethernet", "wifi")
    }


def run(args):
    os.umask(0o077)
    conf = read(args.config)
    targets = conf["hosts"]
    selected = args.host or list(targets)
    if set(selected) - set(targets):
        raise ValueError("Unknown host selection")
    if args.incremental_hours < 0:
        raise ValueError("Incremental age must be nonnegative")
    if args.dry_run:
        for key in selected:
            print(
                key, targets[key]["platform"], targets[key].get("destination", "local")
            )
        return
    root = Path(args.output).expanduser().resolve()
    root.mkdir(mode=0o700, parents=True, exist_ok=True)
    if root.stat().st_mode & 0o077:
        raise ValueError("Use an owner-only output directory (mode 0700)")
    import fcntl

    with (root / ".refresh.lock").open("a") as guard:
        try:
            fcntl.flock(guard, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise ValueError("Another inventory refresh is active")
        collect_run(args, conf, targets, selected, root)


def collect_run(args, conf, targets, selected, root):
    previous = (
        (root / "latest").read_text().strip() if (root / "latest").is_file() else None
    )
    before = read(root / "runs" / previous / "hosts.json") if previous else {}
    history = read(root / "runs" / previous / "source-status.json") if previous else {}
    hosts = {key: d for key, d in before.items() if key in targets}
    statuses = {
        key: dict(v, state="not_requested", previous_state=v["state"])
        for key, v in history.items()
        if key in targets
    }
    peers = peer_map()
    imports = {}
    for pair in args.import_host:
        k, sep, path = pair.partition("=")
        if not sep or k not in selected:
            raise ValueError("Use --import-host CONFIGURED_KEY=JSON")
        imports[k] = path
    now = dt.datetime.now(dt.timezone.utc)
    for key in selected:
        opt = targets[key]
        peer = next((p for p in peers if p.get("ID") == opt.get("peer_id")), None)
        stat = dict(
            host=key,
            state="unavailable",
            checked_at=now.isoformat(),
            last_success=history.get(key, {}).get("last_success"),
        )
        try:
            if key in imports:
                d = validate(read(imports[key]), opt["hostnames"])
                state = "owner_import"
            elif (
                args.incremental_hours
                and key in hosts
                and history.get(key, {}).get("state")
                in ("collected", "owner_import", "retained")
                and (
                    now
                    - dt.datetime.fromisoformat(
                        hosts[key]["collected_at"].replace("Z", "+00:00")
                    )
                ).total_seconds()
                < args.incremental_hours * 3600
            ):
                d = hosts[key]
                state = "retained"
            else:
                if (
                    opt.get("peer_id")
                    and (not peer or not peer.get("Online"))
                    and opt["platform"] != "local"
                ):
                    raise ValueError("Configured Tailscale peer unavailable or offline")
                d = refresh(opt, peer)
                state = "collected"
            if peer:
                d["tailscale"] = {
                    k: peer.get(k)
                    for k in ("HostName", "DNSName", "TailscaleIPs", "ID", "Online")
                }
            hosts[key] = d
            stat.update(state=state, last_success=d["collected_at"])
        except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
            stat.update(reason=str(error)[:240], retained_previous=key in hosts)
        statuses[key] = stat
    pocket = read(conf["pocket_source"]) if conf.get("pocket_source") else {}
    owner = read(conf["owner_registry"]) if conf.get("owner_registry") else {}
    if conf.get("current_registry"):
        # A newer operator export supersedes only the identity snapshot. Original dated
        # observations and their checksums still come from the journal index.
        current = read(conf["current_registry"])
        if current.get("schema") not in {f"dd-pocket-personal-registry-v{v}" for v in (1, 2, 3)}:
            raise ValueError("Invalid current registry schema")
        assets, identities, ids, assigned = [], [], set(), set()
        for a in current["assets"]:
            asset_id = str(uuid.UUID(a["id"]))
            if asset_id in ids or not isinstance(a["name"], str) or not a["name"].strip():
                raise ValueError("Duplicate or invalid current asset")
            ids.add(asset_id)
            assets.append({"id": asset_id, "name": a["name"]})
            for i in a["identities"]:
                role = i["protocol"]
                addr = i["address"].upper()
                if role == "lora":
                    valid = re.fullmatch(r"![0-9A-F]{8}", addr)
                elif role in {"wifi", "network_client"}:
                    valid = mac(addr)
                elif role in {"ble", "classic", "bt_controller", "bt_pairing"}:
                    valid = bluetooth_address(addr)
                else:
                    valid = False
                if not valid or (role, addr) in assigned or i["confidence"] not in (
                    "verified", "probable", "unclassified"
                ):
                    raise ValueError("Duplicate or invalid current registry identity")
                assigned.add((role, addr))
                identities.append(dict(asset_id=asset_id, protocol=role, addr=addr,
                                       confidence=i["confidence"], evidence=i["evidence"]))
        pocket = dict(pocket, assets=assets, identities=identities)
    infra = []
    for inp in conf.get("infrastructure", []):
        if inp.get("format") == "stations":
            for x in read(inp["path"]):
                addr, bssid = mac(x.get("address")), mac(x.get("bssid"))
                if not addr or not bssid:
                    raise ValueError(
                        "Station row requires an exact client MAC and AP BSSID"
                    )
                infra.append(
                    dict(
                        kind="associated_client",
                        source=inp["source"],
                        observed=inp["observed"],
                        address=addr,
                        bssid=bssid,
                        ip=x.get("ip"),
                        hostname=x.get("hostname", ""),
                    )
                )
        else:
            infra += infrastructure(
                Path(inp["path"]).read_text(), inp["source"], inp["observed"]
            )
    res = reconcile(hosts, statuses, pocket, owner, conf, infra)
    visits = site_visits(conf)
    res["preview"]["site_visits"] = {
        s: {k: v["visits"] for k, v in ids.items()} for s, ids in visits.items()
    }
    rid = now.strftime("%Y%m%dT%H%M%SZ") + "-" + uuid.uuid4().hex[:8]
    res["preview"].update(run_id=rid, collected_at=now.isoformat())
    outputs = {
        "hosts": hosts,
        "source-status": statuses,
        "network-interfaces": res["interfaces"],
        "bluetooth-controllers": res["controllers"],
        "paired-peripherals": res["peripherals"],
        "usb-receivers": res["usb"],
        "assets": res["assets"],
        "identity-candidates": res["candidates"],
        "conflicts": res["conflicts"],
        "infrastructure": infra,
        "journal-index": res["observations"],
        "site-visits": visits,
        "registry-preview": res["preview"],
    }
    delta = dict(
        previous_run=previous,
        added_interfaces=sorted(snapshot(hosts) - snapshot(before)),
        no_longer_reported_interfaces=sorted(snapshot(before) - snapshot(hosts)),
    )
    outputs["changes"] = delta
    run_dir = root / "runs" / rid
    run_dir.mkdir(parents=True, mode=0o700)
    for name, doc in outputs.items():
        save(run_dir / (name + ".json"), doc)
    lines = [
        "# Owner-private equipment inventory",
        "",
        f"Run {rid}. Source times are UTC.",
        "",
        "| Source | Result | Last successful observation |",
        "|---|---|---|",
    ]
    lines += [
        f"| {k} | {s['state']} {s.get('reason', '')} | {s.get('last_success') or 'unavailable'} |"
        for k, s in statuses.items()
    ]
    lines += [
        "",
        "## Physical host interfaces",
        "",
        "| Host | Interface | Medium | Permanent | Current |",
        "|---|---|---|---|---|",
    ]
    lines += [
        f"| {i['host']} | {i['name']} | {i['medium']} | {i['permanent']} | {i['current']} |"
        for i in res["interfaces"]
        if i["medium"] in ("wifi", "ethernet")
    ]
    lines += [
        "",
        "## Host Bluetooth evidence",
        "",
        "| Host | Peripheral | Address | Source | Connected |",
        "|---|---|---|---|---|",
    ]
    lines += [
        f"| {i['host']} | {i.get('Alias') or i.get('Name', '')} | {i['Address']} | {i.get('source', 'BlueZ Device1')} | {i.get('Connected', 'unavailable')} |"
        for i in res["peripherals"]
    ]
    lines += ["", "## Assignments requiring review", ""] + [
        f"- {c['reason']} · {c.get('existing', '')} · {c.get('address', '')} · {', '.join(c.get('names', []))}"
        for c in res["conflicts"]
    ]
    lines += [
        "",
        "## Coverage",
        "",
        f"Historical journal rows by UTC date: {pocket.get('dates', {})}.",
        f"Access-point station-list rows {sum(x['kind'] == 'associated_client' for x in infra)}. DHCP and ARP records {sum(x['kind'] in ('dhcp', 'arp') for x in infra)}.",
        f"Explicitly site-tagged radio identities: { {s: len(ids) for s, ids in visits.items()} }. Repetition describes familiarity only.",
        "Current host interfaces, controller records, exact registry proposals and operator-reviewed conflicts are in their respective JSON files.",
    ]
    save(run_dir / "collection-report.md", "\n".join(lines) + "\n")
    save(
        run_dir / "engineering-ledger.md",
        f"# Refresh {rid}\n\nPrevious run {previous or 'none'}. Host states {dict(Counter(v['state'] for v in statuses.values()))}. All assignments await explicit review in Pocket.\n",
    )
    save(
        run_dir / "SHA256SUMS",
        "".join(
            hashlib.sha256(path.read_bytes()).hexdigest() + "  " + path.name + "\n"
            for path in sorted(run_dir.iterdir())
        ),
    )
    save(root / "latest", rid + "\n")
    print(run_dir)
    for k in selected:
        print(k, statuses[k]["state"], statuses[k].get("reason", ""))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", required=True)
    parser.add_argument("--output", required=True)
    selection = parser.add_mutually_exclusive_group()
    selection.add_argument("--host", action="append")
    selection.add_argument("--all", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--incremental-hours", type=float, default=0)
    parser.add_argument("--import-host", action="append", default=[])
    try:
        run(parser.parse_args())
    except (OSError, ValueError, KeyError, TypeError) as error:
        sys.exit(str(error))
