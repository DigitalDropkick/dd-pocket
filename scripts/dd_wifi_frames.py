"""Shared classic-PCAP and radiotap metadata readers."""
import struct
import functools
import gzip
from pathlib import Path

MAGIC = {b"\xd4\xc3\xb2\xa1": ("<", 1000000), b"\xa1\xb2\xc3\xd4": (">", 1000000),
         b"\x4d\x3c\xb2\xa1": ("<", 1000000000), b"\xa1\xb2\x3c\x4d": (">", 1000000000)}

def read_exact(f, n):
    b = f.read(n)
    if len(b) != n:
        raise ValueError("Truncated PCAP record")
    return b

def pcap_header(f):
    magic = read_exact(f, 4)
    if magic not in MAGIC:
        raise ValueError("Only classic PCAP is supported (not PCAPNG)")
    endian, scale = MAGIC[magic]
    major, minor, _, _, snaplen, link = struct.unpack(endian+"HHIIII", read_exact(f,20))
    if (major,minor) != (2,4) or (link & 0xffff) != 127:
        raise ValueError("Expected PCAP v2.4 with IEEE802_11_RADIO link type 127")
    if not 1 <= snaplen <= 16*1024*1024:
        raise ValueError("Unsupported snapshot length")
    return endian, scale, snaplen

def packets(f):
    endian, scale, snaplen = pcap_header(f)
    for _, ts, orig, packet in packet_records(f, (endian, scale, snaplen)):
        yield ts, orig, packet


def packet_records(f, fmt, growing=False):
    endian, scale, snaplen = fmt
    while True:
        head = f.read(16)
        if not head:
            return
        if len(head) != 16:
            if growing:
                return
            raise ValueError("Truncated packet header")
        sec, sub, incl, orig = struct.unpack(endian+"IIII", head)
        if sub >= scale or incl > snaplen or incl > orig:
            raise ValueError("Invalid packet header")
        data = f.read(incl)
        if len(data) != incl:
            if growing:
                return
            raise ValueError("Truncated PCAP record")
        yield head, sec + sub/scale, orig, data


def frame_body(packet, offset, original, flags):
    # A snapshot may include zero to four bytes of a trailing FCS.
    end = min(len(packet), max(offset, original - 4)) if flags & 0x10 else len(packet)
    return packet[offset:end], end == (original - 4 if flags & 0x10 else original)


def radio(b):
    if len(b) < 8 or b[0] != 0:
        raise ValueError("Invalid radiotap")
    length = struct.unpack_from("<H",b,2)[0]
    if not 8 <= length <= len(b):
        raise ValueError("Truncated radiotap")
    word = first = struct.unpack_from("<I",b,4)[0]
    off = 8
    while word & (1<<31):
        if off+4 > length:
            raise ValueError("Truncated radiotap bitmap")
        word = struct.unpack_from("<I",b,off)[0]
        off += 4
    meta = {}
    # Parse only standardized initial fields; skip unknown later fields by header length.
    for i, (align,size,key,fmt) in enumerate([
        (8,8,"tsft","<Q"), (1,1,"flags","B"), (1,1,"rate","B"),
        (2,4,"freq","<H"), (2,2,"fhss",None), (1,1,"signal","b"),
        (1,1,"noise","b")]):
        if not first & (1<<i):
            continue
        off = (off+align-1)//align*align
        if off+size > length:
            raise ValueError("Truncated radiotap field")
        if fmt:
            meta[key] = struct.unpack_from(fmt,b,off)[0]
        off += size
    return length,meta


@functools.lru_cache(maxsize=1)
def prefix_table():
    table = {}
    with gzip.open(Path(__file__).with_name("dd_wifi_prefixes.tsv.gz"), "rt", encoding="utf-8") as entries:
        for line in entries:
            prefix, registrant = line.rstrip("\n").split("\t", 1)
            table[prefix] = registrant
    return table


@functools.lru_cache(maxsize=4096)
def address_allocation(address):
    if int(address[:2], 16) & 3:
        return {"status": "local or group address"}
    try:
        table = prefix_table()
    except (OSError, ValueError, EOFError):
        return {"status": "registry unavailable"}
    mac = address.replace(":", "").upper()
    for width in (9, 7, 6):
        prefix = mac[:width]
        if prefix in table:
            return {"status": "registered prefix", "prefix": prefix,
                    "bits": 4 * width, "registrant": table[prefix]}
    return {"status": "no published match in the offline registry"}


def authentication_suites(element, oui):
    # RSN/WPA: version, group cipher, pairwise count/list, AKM count/list.
    if len(element) < 10 or element[:2] != b"\x01\x00":
        return []
    offset = 8 + 4 * int.from_bytes(element[6:8], "little")
    if offset + 2 > len(element):
        return []
    count = int.from_bytes(element[offset:offset+2], "little")
    offset += 2
    if not count or offset + 4 * count > len(element):
        return []
    labels = {1:"Enterprise (802.1X)", 2:"Personal (PSK)", 3:"FT 802.1X", 4:"FT PSK",
              5:"802.1X SHA-256", 6:"PSK SHA-256", 8:"SAE", 9:"FT SAE", 18:"Enhanced Open (OWE)"}
    methods = []
    for pos in range(offset, offset+4*count, 4):
        suite = element[pos:pos+4]
        label = labels.get(suite[3]) if suite[:3] == oui else None
        methods.append(label or "Unknown suite " + suite.hex(":"))
    return methods


# Common information-element names. Unrecognized IDs retain their original tag,
# length and contents and can be interpreted by a future decoder.
ELEMENT_NAMES = {0:"Network name (SSID)", 1:"Supported rates", 3:"DS primary channel",
                 5:"Traffic indication map (TIM)", 7:"Country", 11:"BSS load",
                 32:"Power constraint", 35:"Transmit power control report", 37:"Channel switch announcement",
                 42:"ERP information", 45:"HT capabilities", 48:"RSN security", 50:"Extended supported rates",
                 51:"AP channel report",
                 54:"Mobility domain", 59:"Supported operating classes", 60:"Extended channel switch",
                 61:"HT operation", 70:"Radio measurement capabilities", 71:"Multiple BSSID",
                 74:"Overlapping BSS scan parameters", 107:"Interworking", 108:"Advertisement protocol",
                 111:"Roaming consortium", 127:"Extended capabilities", 191:"VHT capabilities",
                 192:"VHT operation", 195:"Transmit power envelope", 199:"Operating mode notification",
                 201:"Reduced neighbor report",
                 221:"Vendor-specific", 240:"Fast initial link setup indication",
                 244:"RSN extension", 255:"Extension"}

# Public 802.11 element assignments. A numeric ID does not establish active operation.
EXTENSION_NAMES = {35:"HE capabilities", 36:"HE operation", 38:"Multi-user EDCA parameters",
                   39:"Spatial reuse parameters", 106:"EHT operation", 107:"Multi-link element",
                   108:"EHT capabilities", 110:"Multi-link traffic indication"}


def inspect_frame(packet, original, row, offset, rx):
    """Explain the bytes of a single eligible AP management frame, including unknown elements."""
    import hashlib
    rt_size = int.from_bytes(packet[2:4], "little")
    frame, complete = frame_body(packet, rt_size, original, rx.get("flags", 0))
    ad = row["advertisement"]
    fields = []
    pos = 36
    while pos < len(frame):
        start = pos
        tag = frame[pos]
        declared = frame[pos+1] if pos+1 < len(frame) else None
        pos = min(len(frame), pos + 2)
        data = frame[pos:pos+(declared or 0)]
        pos += len(data)
        detail = {"id":tag, "label":ELEMENT_NAMES.get(tag, "Unrecognized element"),
                  "offset":rt_size+start, "declared_bytes":declared, "value_hex":data.hex(),
                  "complete":declared is not None and len(data)==declared}
        if tag == 0:
            detail["meaning"] = ad.get("ssid") or ad["ssid_state"]
        elif tag == 3 and len(data)==1:
            detail["meaning"] = "Advertised primary channel " + str(data[0])
        elif tag in (1,50):
            rates = [(octet & 127)/2 for octet in data if (octet & 127) and octet < 248]
            detail["meaning"] = ", ".join(str(rate) for rate in rates) + " Mb/s" if rates else "Membership selectors or unspecified rates"
        elif tag == 5 and len(data)>=4:
            detail["meaning"] = f"DTIM count {data[0]}, period {data[1]} beacon intervals"
        elif tag == 11:
            load = ad["bss_load"]
            if load["state"] == "reported":
                detail["meaning"] = (f"AP reports {load['stations']} stations and utilization "
                    f"{load['utilization_255']}/255 ({load['utilization_percent']:.2f}%), "
                    f"admission {load['admission_32us_per_s']} × 32 µs/s")
            else:
                detail["meaning"] = "BSS load " + load["state"]
        elif tag == 48:
            detail["meaning"] = "; ".join([ad["security"], *ad["advertised_authentication"]])
        elif tag == 221 and len(data)>=3:
            detail["meaning"] = {b"\x00\x50\xf2\x04":"WPS vendor advertisement",
                                 b"\x50\x6f\x9a\x09":"Wi-Fi Direct advertisement"}.get(data[:4],
                                 "Vendor element prefix "+data[:4].hex(":")+"; internal meaning unresolved")
        elif tag == 51:
            if detail["complete"] and len(data) >= 2:
                detail["meaning"] = ("Operating class " + str(data[0]) + " · listed channels " +
                                     ", ".join(map(str, data[1:])) + " · advertised only")
            else:
                detail["meaning"] = "Incomplete channel report"
        elif tag == 255 and data:
            detail["meaning"] = ("Extension ID " + str(data[0]) + " · " +
                                 EXTENSION_NAMES.get(data[0], "Unrecognized extension"))
        fields.append(detail)
    omitted = max(0, original-len(packet))
    words = []
    pointer = 4
    while pointer + 4 <= rt_size:
        bits = int.from_bytes(packet[pointer:pointer+4], "little")
        words.append(f"{bits:08x}")
        pointer += 4
        if not bits & 0x80000000:
            break
    standard_first = int(words[0],16)
    presence = [bit for bit in range(31) if standard_first & (1<<bit)]
    receive = {k:rx[k] for k in ("flags","tsft","freq","signal","noise") if k in rx}
    if "rate" in rx:
        receive["legacy_rate_mbps"] = rx["rate"]/2
    return dict(offset=offset, at=row["at"], frame_kind=row["frame_kind"], bssid=row["bssid"],
                stored_bytes=len(packet), original_bytes=original, missing_bytes=omitted,
                sha256=hashlib.sha256(packet).hexdigest(), receiver=receive, radiotap_words=words,
                initial_radiotap_fields=presence, radiotap_hex=packet[:rt_size].hex(),
                header_hex=frame[:36].hex(), transmitter_clock_us=int.from_bytes(frame[24:32],"little"),
                sequence=int.from_bytes(frame[22:24],"little")>>4, fragment=int.from_bytes(frame[22:24],"little")&15,
                interval_tu=int.from_bytes(frame[32:34],"little"), capability_bits=frame[34:36].hex(),
                element_list_complete=complete and ad["information_elements_complete"],
                fields=fields, trailer_hex=packet[rt_size+len(frame):].hex())


def archival_elements(frame, complete=True):
    """Additional public fields decoded from an original AP advertisement on a history read."""
    vendors, extensions, protection = set(), set(), set()
    loads = []
    pos = 36
    ciphers = {0:"use group", 1:"WEP-40", 2:"TKIP", 4:"CCMP-128", 5:"WEP-104",
               6:"BIP-CMAC-128", 8:"GCMP-128", 9:"GCMP-256", 10:"CCMP-256"}
    def cipher(selector):
        if selector[:3] == b"\x00\x0f\xac" and selector[3] in ciphers:
            return ciphers[selector[3]]
        return selector.hex(":")
    while pos + 2 <= len(frame):
        tag, size = frame[pos:pos+2]
        pos += 2
        if pos + size > len(frame):
            complete = False
            break
        value = frame[pos:pos+size]
        pos += size
        if tag == 11:
            loads.append(value)
        elif tag == 221 and size >= 3:
            vendors.add(value[:4].hex(":"))
        elif tag == 255 and size:
            extensions.add(value[0])
        elif tag == 48 and size >= 8 and value[:2] == b"\x01\x00":
            protection.add("Group cipher " + cipher(value[2:6]))
            pair_end = 8 + 4 * int.from_bytes(value[6:8], "little")
            if pair_end > size:
                continue
            for off in range(8, pair_end, 4):
                protection.add("Pairwise cipher " + cipher(value[off:off+4]))
            if pair_end + 2 > size:
                continue
            cap = pair_end + 2 + 4 * int.from_bytes(value[pair_end:pair_end+2], "little")
            if cap + 2 <= size:
                bits = (int.from_bytes(value[cap:cap+2], "little") >> 6) & 3
                protection.add("Protected management frames " +
                               ("not advertised as capable", "inconsistent required/capable bits",
                                "capable", "required")[bits])
    report = bss_load(loads, complete and pos == len(frame))
    load = ({k: report[k] for k in ("stations", "utilization_255", "admission_32us_per_s")}
            if report["state"] == "reported" else None)
    return {"vendor_element_prefixes": sorted(vendors), "extension_ids": sorted(extensions),
            "security_details": sorted(protection), "ap_load": load}


TYPE_VERSION = "wps-type/1"
# WSC Primary Device Type, big-endian category, namespace, subcategory.
# https://github.com/wireshark/wireshark/blob/master/epan/dissectors/packet-wps.c
WPS_CLASSES = {1:"Computer", 2:"Input device", 3:"Printer", 4:"Camera", 5:"Storage",
               6:"Network infrastructure", 7:"Display", 8:"Multimedia", 9:"Gaming", 10:"Telephone", 11:"Audio"}
WPS_TYPES = {(3, 1):"Printer or print server", (3, 2):"Scanner", (3, 3):"Fax",
             (3, 4):"Copier", (3, 5):"All-in-one printer",
             (4, 1):"Digital still camera", (4, 2):"Video camera", (4, 3):"Web camera",
             (4, 4):"Security camera", (6, 1):"Access point", (6, 2):"Router", (6, 3):"Switch",
             (6, 4):"Gateway", (6, 5):"Bridge", (7, 1):"Television", (7, 2):"Picture frame",
             (7, 3):"Projector", (7, 4):"Monitor"}


def product_attributes(chunks, profile, complete=True):
    """Keep the original product summary. Only the separate, validated claim can supply a class."""
    data = b"".join(chunks)
    keys = {0x1021: "manufacturer", 0x1023: "model_name", 0x1024: "model_number"}
    pos = 0
    types = set()
    malformed = False
    while pos + 4 <= len(data):
        kind, length = struct.unpack_from(">HH", data, pos)
        pos += 4
        if pos + length > len(data):
            malformed = True
            break
        value = data[pos:pos+length]
        pos += length
        if kind == 0x1054:
            if length != 8:
                malformed = True
                continue
            types.add(value)
            if value[2:6] == bytes.fromhex("0050f204"):
                category, subtype = struct.unpack(">H4xH", value)
                # Keep the previous decoder's wording for existing consumers.
                legacy = (category, subtype) in ((4,4), (6,1), (6,2), (6,4), (6,5), (7,1))
                label = WPS_TYPES[category, subtype] if legacy else WPS_CLASSES.get(category, "Unlisted category")
                profile["device_type"] = f"{label} ({category}/{subtype})"
        if kind in keys and 0 < length <= 64:
            label = "".join(c for c in value.decode("utf-8", "replace") if c.isprintable()).strip()
            if label:
                profile[keys[kind]] = label
    result = {"revision": TYPE_VERSION, "state": "absent"}
    if not complete:
        result["state"] = "incomplete"
    elif malformed or pos != len(data):
        result["state"] = "malformed"
    elif len(types) > 1:
        result["state"] = "conflict"
    elif types:
        category, namespace, subtype = struct.unpack(">H4sH", next(iter(types)))
        if namespace != bytes.fromhex("0050f204") or category not in WPS_CLASSES:
            result["state"] = "unknown"
        else:
            result.update(state="reported", category=category, subtype=subtype,
                          label=WPS_TYPES.get((category, subtype), WPS_CLASSES[category]))
    return result


def remember_advertisement(row, ad, at, kind):
    """One representative frame and independently dated, explicitly advertised WPS clues."""
    old = row.get("advertisement")
    rank = lambda value: (bool(value.get("information_elements_complete")), len(value.get("element_ids", [])))
    if old is None or (rank(ad), at) >= (rank(old), row.get("advertisement_at_ms", 0)):
        row.update(advertisement=ad, advertisement_at_ms=at, advertisement_frame=kind)
    for key, text in ad.get("wps_product", {}).items():
        evidence = row.setdefault("product_evidence", {}).setdefault(key, [])
        match = next((e for e in evidence if e["value"] == text), None)
        if match:
            match["first_ms"] = min(match["first_ms"], at)
            match["last_ms"] = max(match["last_ms"], at)
            match["samples"] += 1
        elif len(evidence) < 4:
            evidence.append(dict(value=text, first_ms=at, last_ms=at, frame=kind, samples=1))
        else:
            row["additional_product_values"] = row.get("additional_product_values", 0) + 1



ADMISSION_VERSION = "ap-association/1"


def association_policy(elements, complete):
    """Multi-band operation attribute 4. Silence never proves a radio accepts clients."""
    result = {"revision": ADMISSION_VERSION, "state": "absent"}
    if not complete:
        result["state"] = "incomplete"
        return result
    reasons = set()
    for value in elements:
        pos = 0
        while pos < len(value):
            if len(value)-pos < 2:
                return dict(result, state="malformed")
            field, length = value[pos:pos+2]
            pos += 2
            if pos+length > len(value) or field == 4 and length != 1:
                return dict(result, state="malformed")
            if field == 4:
                reasons.add(value[pos])
            pos += length
    if len(reasons) > 1:
        return dict(result, state="conflict")
    if reasons:
        reason = next(iter(reasons))
        return dict(result, state="disallowed" if 1 <= reason <= 5 else "unknown", reason=reason)
    if elements:
        result["state"] = "unspecified"
    return result


LOAD_VERSION = "bss-load/1"


def bss_load(values, complete):
    """IEEE 802.11 element 11. Never synthesize zeros or choose between advertisements."""
    result = {"version": LOAD_VERSION}
    if len(values) > 1:
        result["state"] = "ambiguous"
    elif not complete:
        result["state"] = "truncated"
    elif not values:
        result["state"] = "absent"
    elif len(values[0]) != 5:
        result["state"] = "malformed"
    else:
        stations, busy, admission = struct.unpack("<HBH", values[0])
        if admission > 31250:
            result["state"] = "malformed"
        else:
            result.update(state="reported", stations=stations, utilization_255=busy,
                          utilization_percent=round(busy * 100 / 255, 2),
                          admission_32us_per_s=admission)
    return result


def reported_neighbors(elements):
    """Count advertised 6 GHz references only. No neighbor addresses leave the decoder."""
    peers = set()
    for value in elements:
        pos = 0
        while pos < len(value):
            if len(value) - pos < 4:
                return {"state": "truncated"}
            header, width, op, channel = value[pos:pos+4]
            pos += 4
            count = (header >> 4) + 1
            if not width or pos + count * width > len(value):
                return {"state": "truncated"}
            if 131 <= op <= 135:
                if header & 3 or width not in (7, 8, 9, 11, 12, 13, 16) or not 1 <= channel <= 233:
                    return {"state": "unknown"}
                for i in range(pos, pos + count * width, width):
                    bssid = value[i+1:i+7]
                    if not any(bssid) or bssid[0] & 1:
                        return {"state": "malformed"}
                    peers.add(bssid)
            pos += count * width
    return {"state": "reported", "six_ghz_references": len(peers)}


def advertisement(frame, complete):
    """Only public beacon/probe-response elements. Absence in a prefix proves nothing."""
    if len(frame) < 36:
        return {"association_policy": association_policy([], False), "bss_load": bss_load([], False), "security": "Unknown", "ssid_state": "unavailable", "information_elements_complete": False, "clues": []}
    privacy = bool(frame[34] & 16)
    ssid, state, channels, clues, security = None, "unavailable", {}, [], []
    auth = []
    phys, rates, profile = set(), set(), {}
    wps = []
    interval = int.from_bytes(frame[32:34], "little")
    country = None
    dtim_period = None
    ies = set()
    loads, neighbors, mbo = [], [], []
    pos = 36
    while pos + 2 <= len(frame):
        tag, size = frame[pos:pos + 2]
        pos += 2
        if pos + size > len(frame):
            complete = False
            break
        ies.add(tag)
        if tag == 11:
            loads.append(frame[pos:pos+size])
        if tag == 201:
            neighbors.append(frame[pos:pos+size])
        value = frame[pos:pos + size]
        pos += size
        if tag == 0 and size <= 32:
            state = "named" if value.strip(b"\x00") else "hidden"
            ssid = None
            if state == "named":
                try:
                    ssid = value.decode("utf-8")
                    if not ssid.isprintable(): raise ValueError("Non-printable SSID")
                except ValueError:
                    state, ssid = "nontext", None
        elif tag == 3 and size == 1 and value[0]:
            channels["DS Parameter Set"] = value[0]
        elif tag == 61 and size >= 22 and value[0]:
            channels["HT Operation"] = value[0]
        elif tag in (1, 50):
            # Membership selectors are encoded alongside rates.
            rates.update((x & 127) / 2 for x in value if (x & 127) and x < 248)
        elif tag == 7 and size >= 3 and all(65 <= x <= 90 for x in value[:2]):
            country = value[:2].decode("ascii")
        elif tag == 5 and size >= 4 and value[1]:
            dtim_period = value[1]
        elif tag == 45 and size == 26:
            phys.add("HT (802.11n)")
        elif tag == 191 and size == 12:
            phys.add("VHT (802.11ac)")
        elif tag == 255 and size >= 22 and value[0] == 35:
            phys.add("HE (802.11ax)")
        elif tag == 48:
            security.append("RSN element" if value[:2] == b"\x01\x00" else "Unrecognized RSN element")
            auth.extend(authentication_suites(value, bytes.fromhex("000fac")))
        elif tag == 221 and size >= 4:
            vendor = value[:4].hex()
            if vendor == "0050f201":
                security.append("WPA vendor element")
                auth.extend(authentication_suites(value[4:], bytes.fromhex("0050f2")))
            elif vendor == "0050f204":
                clues.append("WPS vendor element")
                wps.append(value[4:])
            elif vendor == "506f9a16":
                mbo.append(value[4:])
            elif vendor == "506f9a09":
                clues.append("Wi-Fi Direct (P2P) vendor element")
    complete = complete and pos == len(frame)
    # Parse only public product strings. Serial numbers, device UUIDs, opaque vendor
    # data and all other WPS attributes are outside the identity summary.
    claim = product_attributes(wps, profile, complete)
    if ssid and ssid.lower().startswith(("tapo_", "tapo-", "direct-")):
        clues.append("SSID prefix suggests setup or Wi-Fi Direct; name only")
    secured = " / ".join(sorted(set(security)))
    suites = sorted(set(auth))
    return {"ssid": ssid, "ssid_state": state, "channel_evidence": channels,
            "bss_load": bss_load(loads, complete),
            "association_policy": association_policy(mbo, complete),
            **({"neighbor_report": reported_neighbors(neighbors)} if neighbors and complete else {}),
            "beacon_interval_tu": interval or None, "country_code": country, "dtim_period": dtim_period,
            "advertised_phy": sorted(phys), "supported_rates_mbps": sorted(rates),
            "wps_type": claim, "wps_product": profile, "element_ids": sorted(ies),
            "advertised_primary_channel": next(iter(channels.values())) if len(set(channels.values())) == 1 else None,
            "security": secured or ("Privacy bit set; scheme unknown" if privacy else
                                    "Open advertised" if complete else "Unknown"),
            "advertised_authentication": suites[:32], "additional_authentication_suites": max(0,len(suites)-32), "privacy_bit": privacy, "information_elements_complete": complete, "clues": sorted(set(clues))}
