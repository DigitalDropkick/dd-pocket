"""Exact, role-aware joins for owner-reviewed inventories."""

import datetime as dt
import ipaddress
import re
import uuid
from collections import defaultdict

MAC = re.compile(r"(?:[0-9A-F]{2}:){5}[0-9A-F]{2}")
SCHEMA = "dd-pocket-asset-inventory-v1"


def bluetooth_address(value):
    value = str(value or "").strip().replace("-", ":").upper()
    if (
        not MAC.fullmatch(value)
        or value in ("00:00:00:00:00:00", "02:00:00:00:00:00", "FF:FF:FF:FF:FF:FF")
    ):
        return ""
    return value


def mac(value):
    """A unicast LAN address. The Ethernet group bit does not apply to Bluetooth."""
    value = bluetooth_address(value)
    return value if value and not int(value[:2], 16) & 1 else ""


def timestamp(iso):
    return int(dt.datetime.fromisoformat(iso.replace("Z", "+00:00")).timestamp() * 1000)


def appliance(text):
    d = dict(
        schema="dd-pocket-host-v1",
        interfaces=[],
        neighbors=[],
        controllers=[],
        peripherals=[],
        usb=[],
        limitations=[],
    )
    for line in text.splitlines():
        kind, *f = line.split("\t")
        if kind == "time":
            d["collected_at"] = f[0]
        elif kind == "host":
            d.update(
                hostname=f[0],
                os=f[1] + " " + f[4],
                configured_name=f[0],
                manufacturer=f[2],
                model=f[3],
            )
        elif kind == "iface":
            d["interfaces"].append(
                dict(
                    name=f[0],
                    medium=f[1],
                    current=mac(f[2]),
                    permanent=mac(f[3]),
                    assignment=f[4],
                    ipv4=[f[5]] if f[5] else [],
                    state=f[6],
                )
            )
        elif kind == "wifi" and mac(f[1]):
            d.setdefault("associated_wifi", []).append(
                dict(ssid=f[0], bssid=mac(f[1]), current=mac(f[2]), ip=f[3])
            )
        elif kind == "neighbor":
            d["neighbors"].append(
                dict(ip=f[0], address=f[1], interface=f[2], state=f[3])
            )
        elif kind == "usb":
            d["usb"].append(dict(vendor=f[0], product_id=f[1], product=f[2]))
        elif kind == "limit":
            d["limitations"].append(f[0])
    return d


def infrastructure(text, source, observed):
    """Read FortiOS LAN tables. Only explicitly internal interfaces enter inventory."""
    records, table = [], ""
    for line in text.splitlines():
        if "execute dhcp lease-list" in line:
            table = "dhcp"
        elif "get system arp" in line:
            table = "arp"
        elif table == "dhcp" and line.strip() and len(line.split()) == 1:
            table = "dhcp" if line.strip() == "internal" else "other"
        elif table == "other" and line.strip() == "internal":
            table = "dhcp"
        fields = line.strip().split()
        if len(fields) < 2 or not re.fullmatch(r"[0-9.]+", fields[0]):
            continue
        ipaddress.IPv4Address(fields[0])
        data = dict(kind=table, ip=fields[0], source=source, observed=observed)
        if table == "dhcp" and mac(fields[1]):
            data.update(
                address=mac(fields[1]),
                hostname=fields[2]
                if len(fields) > 2 and fields[2] not in ("udhcp", "android-dhcp-13")
                else "",
            )
        elif (
            table == "arp"
            and len(fields) >= 4
            and fields[3] == "internal"
            and mac(fields[2])
        ):
            data.update(
                address=mac(fields[2]), age_minutes=int(fields[1]), interface=fields[3]
            )
        else:
            continue
        records.append(data)
    return records


def stable(name):
    return str(
        uuid.uuid5(uuid.NAMESPACE_URL, "dd-pocket:personal-inventory:v1:" + name)
    )


def reconcile(hosts, statuses, pocket, owner_registry, config, infra):
    by_id = {a["id"]: dict(a, identities=[]) for a in pocket.get("assets", [])}
    if "scope_asset_ids" in config:
        scoped = set(config["scope_asset_ids"])
        by_id = {i: a for i, a in by_id.items() if i in scoped}
    present = {}
    for m in pocket.get("identities", []):
        if m["asset_id"] not in by_id:
            continue
        asset = by_id[m["asset_id"]]
        ident = dict(
            protocol=m["protocol"],
            address=m["addr"].upper(),
            confidence=m["confidence"],
            evidence=m.get("evidence", {}),
        )
        asset["identities"].append(ident)
        present[(ident["protocol"], ident["address"])] = asset["id"]
    sources, candidates, conflicts, draft, network, controllers, paired, usb = (
        [],
        [],
        [],
        {},
        [],
        [],
        [],
        [],
    )
    obs = defaultdict(list)
    for row in pocket.get("observations", []):
        obs[(row["role"], row["address"])].append(row)
    infra_by_mac = defaultdict(list)
    for row in infra:
        infra_by_mac[row["address"]].append(row)

    def propose(asset, ident):
        role, addr = ident["protocol"], ident["address"]
        prior = present.get((role, addr))
        if prior and prior != asset["id"]:
            conflicts.append(
                dict(
                    reason="Different asset claims the same radio role and exact address",
                    role=role,
                    address=addr,
                    existing=by_id[prior]["name"],
                    candidate=asset["name"],
                )
            )
            return
        if prior:
            return
        key = (role, addr)
        if key in draft and draft[key]["asset_id"] != asset["id"]:
            conflicts.append(
                dict(
                    reason="Two proposed assets claim one exact interface",
                    role=role,
                    address=addr,
                    existing=draft[key]["asset_name"],
                    candidate=asset["name"],
                )
            )
            draft[key]["blocked"] = True
            return
        if key not in draft:
            draft[key] = dict(
                asset_id=asset["id"], asset_name=asset["name"], identity=ident
            )

    for a in owner_registry.get("assets", []):
        if "scope_asset_ids" in config and a["id"] not in scoped:
            continue
        if a["id"] not in by_id:
            # An existing asset with the same label must be explicitly mapped by the owner.
            if any(b["name"] == a["name"] for b in by_id.values()):
                candidates.append(
                    dict(
                        asset=a["name"],
                        reason="Different registry IDs share this name; review mapping",
                        role="registry",
                    )
                )
                continue
            by_id[a["id"]] = dict(id=a["id"], name=a["name"], identities=[])
        for i in a["identities"]:
            if (
                i["protocol"] == "network_client"
                and mac(i["address"])
                and i.get("confidence") == "verified"
            ):
                propose(by_id[a["id"]], i)
    for key, d in hosts.items():
        opt = config["hosts"][key]
        asset_id = opt.get("asset_id")
        a = by_id.get(asset_id)
        if not a:
            a = dict(
                id=asset_id or stable("host:" + key),
                name=opt.get("label", d["hostname"]),
                identities=[],
            )
            by_id[a["id"]] = a
        at = timestamp(d["collected_at"])
        for n in d["interfaces"]:
            n = dict(n, host=key, asset_id=a["id"], collected_at=d["collected_at"])
            n.update(current=mac(n.get("current")), permanent=mac(n.get("permanent")))
            network.append(n)
            for addr in dict.fromkeys((n["permanent"], n["current"])):
                if not addr or n["medium"] not in ("wifi", "ethernet"):
                    continue
                is_current = addr == n["current"]
                ips = [ip for ip in n.get("ipv4", []) if ip and is_current]
                note = (
                    "Authenticated host interface "
                    + n["name"]
                    + (
                        "; permanent address"
                        if addr == n["permanent"]
                        else "; current interface address only"
                    )
                )
                proof = dict(
                    note=note,
                    confirmed_at=at,
                    label=n["name"],
                    medium=n["medium"],
                    allowed=False,
                    source_registry="Authenticated host inventory",
                    address_role="permanent" if addr == n["permanent"] else "current",
                )
                if ips:
                    proof["recorded_ip"] = ips[0]
                if n.get("ssid") and is_current:
                    proof["network"] = n["ssid"][:32]
                propose(
                    a,
                    dict(
                        protocol="network_client",
                        address=addr,
                        confidence="verified",
                        hostname=d["hostname"],
                        evidence=proof,
                    ),
                )
        for c in d["controllers"]:
            c = dict(c, host=key, asset_id=a["id"], collected_at=d["collected_at"])
            controllers.append(c)
            address = bluetooth_address(c.get("Address"))
            if address:
                propose(
                    a,
                    dict(
                        protocol="bt_controller",
                        address=address,
                        confidence="verified",
                        hostname="",
                        evidence=dict(
                            confirmed_at=at,
                            note="Authenticated host reports a local Bluetooth controller",
                            label=c.get("Alias")
                            or c.get("Name")
                            or c.get("controller", ""),
                            source_registry="Local controller",
                        ),
                    ),
                )
        for record in d["peripherals"]:
            addr = bluetooth_address(record.get("Address"))
            if not addr:
                continue
            role = record.get("transport", "bluetooth_unspecified")
            same = [
                (r, len(obs.get((r, addr), [])))
                for r in ("ble", "classic")
                if r == role or role == "bluetooth_unspecified"
            ]
            paired.append(
                dict(record, host=key, collected_at=d["collected_at"], Address=addr)
            )
            candidates.append(
                dict(
                    asset=record.get("Alias")
                    or record.get("Name")
                    or "Unnamed peripheral",
                    address=addr,
                    role=role,
                    host=key,
                    source=record.get("source", "BlueZ Device1"),
                    paired=record.get("Paired"),
                    bonded=record.get("Bonded"),
                    connected=record.get("Connected"),
                    observed_roles=[r for r, n in same if n],
                    address_type=record.get("AddressType"),
                    service_uuids=record.get("UUIDs", []),
                    last_verified_host_record=d["collected_at"],
                    last_observed_ms=max(
                        (o["last"] for r, n in same for o in obs.get((r, addr), [])),
                        default=None,
                    ),
                    reason="Host peripheral record. Confirm the physical accessory and slot.",
                )
            )
        usb.extend(dict(x, host=key) for x in d["usb"])
        sources.append(
            dict(
                host=key,
                at=d["collected_at"],
                status=statuses[key]["state"],
                limitations=d["limitations"],
            )
        )
    for (role, addr), owner in present.items():
        if role != "wifi":
            continue
        rows = obs.get((role, addr), [])
        if rows and owner in config.get("client_only_asset_ids", []):
            conflicts.append(
                dict(
                    reason="Asset declared client-only has an access-point BSSID assignment with observed network names",
                    asset_id=owner,
                    existing=by_id[owner]["name"],
                    role=role,
                    address=addr,
                    names=sorted({n for r in rows for n in r["names"]}),
                    sources=sorted({r["source"] for r in rows}),
                    journal_rows=sum(r["rows"] for r in rows),
                    last_ms=max(r["last"] for r in rows),
                )
            )
    # Only an explicit owner mapping of a named, exact host pairing can promote a peripheral.
    for rule in config.get("confirmed_peripherals", []):
        addr = bluetooth_address(rule["address"])
        host = rule["host"]
        role = rule["role"]
        if (
            role not in ("ble", "classic", "bt_pairing")
            or not addr
            or not rule.get("note")
        ):
            raise ValueError("Invalid manual pairing confirmation")
        records = [x for x in paired if x["host"] == host and x["Address"] == addr]
        if not records:
            continue
        if (
            role != "bt_pairing"
            and not any(x.get("transport") == role for x in records)
            and not obs.get((role, addr))
        ):
            raise ValueError(
                "Radio role needs an OS transport record or an exact same-role observation"
            )
        a = by_id.setdefault(
            rule["asset_id"],
            dict(id=rule["asset_id"], name=rule["asset"], identities=[]),
        )
        proof = dict(
            confirmed_at=timestamp(rule["confirmed_at"]),
            note=rule["note"],
            source_registry="Owner and host pairing record",
            host=host,
        )
        if rule.get("slot"):
            proof["slot"] = rule["slot"]
        propose(
            a,
            dict(
                protocol=role,
                address=addr,
                confidence="verified",
                hostname="",
                evidence=proof,
            ),
        )
    for i in network:
        i["lan_records"] = len(infra_by_mac[i["current"]])
    grouped = {}
    for d in draft.values():
        if d.get("blocked"):
            continue
        a = grouped.setdefault(
            d["asset_id"], dict(id=d["asset_id"], name=d["asset_name"], identities=[])
        )
        a["identities"].append(d["identity"])
    for a in by_id.values():
        for i in a["identities"]:
            rows = obs.get((i["protocol"], i["address"]), [])
            i["last_observed_ms"] = max((r["last"] for r in rows), default=None)
            i["journal_rows"] = sum(r["rows"] for r in rows)
            i["lan_records"] = (
                len(infra_by_mac.get(i["address"], []))
                if i["protocol"] == "network_client"
                else 0
            )
    station_rows = [
        {key: row[key] for key in ("source", "observed", "address", "bssid")}
        for row in infra if row["kind"] == "associated_client"
    ]
    preview = dict(schema=SCHEMA, assets=list(grouped.values()), sources=list(statuses.values()),
                   conflicts=conflicts, candidates=candidates, dates=pocket.get("dates", {}))
    # A general inventory refresh can carry no AP station evidence at all.
    # Omit that field so it cannot supersede a previously reviewed snapshot.
    if station_rows:
        preview["station_snapshots"] = station_rows
    return dict(
        hosts=hosts,
        statuses=statuses,
        assets=list(by_id.values()),
        interfaces=network,
        controllers=controllers,
        peripherals=paired,
        usb=usb,
        candidates=candidates,
        conflicts=conflicts,
        infrastructure=infra,
        observations=pocket.get("observations", []),
        sources=sources,
        preview=preview,
    )
