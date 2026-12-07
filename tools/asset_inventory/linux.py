"""Read configured Linux identities without discovery, radio changes or privilege escalation."""

import datetime
import json
import os
import re
import shutil
import socket
import subprocess
from pathlib import Path


def collect():
    problems = []

    def run(*args):
        if not shutil.which(args[0]):
            return ""
        try:
            proc = subprocess.run(
                args,
                capture_output=True,
                text=True,
                timeout=5,
                errors="replace",
                env=dict(os.environ, LC_ALL="C"),
            )
            return proc.stdout.strip() if proc.returncode == 0 else ""
        except (OSError, subprocess.TimeoutExpired):
            return ""

    def read(path):
        try:
            return Path(path).read_text(errors="replace").strip()
        except OSError:
            return ""

    def rows(*args):
        try:
            return json.loads(run(*args))
        except ValueError:
            return []

    now = datetime.datetime.now(datetime.timezone.utc).isoformat()
    interfaces, peripherals, controllers, usb = [], [], [], []
    for net in sorted(Path("/sys/class/net").iterdir()):
        if net.name == "lo":
            continue
        wireless = (net / "wireless").exists() or (net / "phy80211").exists()
        medium = (
            "wifi"
            if wireless
            else (
                "ethernet"
                if (net / "device").exists() and read(net / "type") == "1"
                else "virtual"
            )
        )
        et = re.search(
            r"Permanent address: ([\da-fA-F:]{17})", run("ethtool", "-P", net.name)
        )
        current = read(net / "address").upper()
        permanent = et.group(1).upper() if et else ""
        if permanent == "00:00:00:00:00:00":
            permanent = ""
        assignment = read(net / "addr_assign_type")
        if not permanent and medium != "virtual" and assignment == "0":
            permanent = current
        ips = [
            ip.get("local")
            for n in rows("ip", "-j", "addr", "show", "dev", net.name)
            for ip in n.get("addr_info", [])
            if ip.get("family") == "inet"
        ]
        item = dict(
            name=net.name,
            medium=medium,
            current=current,
            permanent=permanent,
            assignment=assignment,
            ipv4=ips,
            state=read(net / "operstate"),
        )
        if wireless:
            link = run("iw", "dev", net.name, "link")
            ap = re.search(r"Connected to ([\da-f:]{17})", link, re.I)
            ssid = re.search(r"^\s*SSID: (.+)$", link, re.M)
            if ap:
                item["bssid"] = ap.group(1).upper()
            if ssid:
                item["ssid"] = ssid.group(1)
            if not ap:
                problems.append(
                    net.name + ": associated BSSID unavailable or disconnected"
                )
        interfaces.append(item)

    def info(obj, iface, names):
        import dbus

        props = dbus.Interface(
            bus.get_object("org.bluez", obj, introspect=False),
            "org.freedesktop.DBus.Properties",
        )
        data = {}
        for name in names:
            try:
                value = props.Get("org.bluez." + iface, name, timeout=2)
                if isinstance(value, dbus.Boolean):
                    data[name] = bool(value)
                elif isinstance(value, dbus.Array):
                    data[name] = list(map(str, value))
                else:
                    data[name] = str(value)
            except dbus.DBusException:
                pass
        return data

    def children(path):
        import xml.etree.ElementTree as xml

        import dbus

        obj = bus.get_object("org.bluez", path, introspect=False)
        data = dbus.Interface(obj, "org.freedesktop.DBus.Introspectable").Introspect(
            timeout=3
        )
        return [n.attrib["name"] for n in xml.fromstring(str(data)).findall("node")]

    try:
        import dbus

        bus = dbus.SystemBus()
        for hci in children("/org/bluez"):
            if not re.fullmatch(r"hci\d+", hci):
                continue
            path = "/org/bluez/" + hci
            adapter = info(
                path,
                "Adapter1",
                [
                    "Address",
                    "AddressType",
                    "Name",
                    "Alias",
                    "Powered",
                    "Roles",
                    "UUIDs",
                    "Modalias",
                    "Class",
                ],
            )
            adapter["controller"] = hci
            controllers.append(adapter)
            for leaf in children(path):
                if not re.fullmatch(r"dev_(?:[0-9A-Fa-f]{2}_){5}[0-9A-Fa-f]{2}", leaf):
                    continue
                dev = path + "/" + leaf
                flags = info(dev, "Device1", ["Paired", "Bonded", "Connected"])
                if not any(flags.values()):
                    continue
                flags.update(
                    info(
                        dev,
                        "Device1",
                        [
                            "Address",
                            "AddressType",
                            "Name",
                            "Alias",
                            "UUIDs",
                            "Icon",
                            "Class",
                            "Modalias",
                        ],
                    )
                )
                flags["controller"] = hci
                flags["transport"] = "bluetooth_unspecified"
                peripherals.append(flags)
        if not controllers:
            problems.append("BlueZ reports no controller")
    except Exception as error:
        problems.append("BlueZ property access unavailable: " + type(error).__name__)
        for node in Path("/sys/class/bluetooth").glob("hci*"):
            controllers.append(
                {"controller": node.name, "Address": read(node / "address")}
            )
        # Older BlueZ exposes a paired-devices command. Avoid info output containing raw advertisements.
        listing = run("bluetoothctl", "devices", "Paired") or run(
            "bluetoothctl", "paired-devices"
        )
        for match in re.finditer(
            r"^Device ((?:[\da-fA-F]{2}:){5}[\da-fA-F]{2})(?: (.*))?$", listing, re.M
        ):
            peripherals.append(
                dict(
                    Address=match[1],
                    Alias=match[2] or "",
                    Paired=True,
                    transport="bluetooth_unspecified",
                    source="bluetoothctl",
                )
            )
    for device in sorted(Path("/sys/bus/usb/devices").glob("*")):
        vendor, product = read(device / "idVendor"), read(device / "product")
        if vendor and (
            vendor == "046d"
            or re.search("bluetooth|receiver|meshtastic", product, re.I)
        ):
            usb.append(
                dict(
                    vendor=vendor,
                    product_id=read(device / "idProduct"),
                    product=product,
                    manufacturer=read(device / "manufacturer"),
                )
            )
    neighbors = [
        dict(
            ip=n.get("dst"),
            address=n["lladdr"].upper(),
            interface=n.get("dev"),
            state=n.get("state"),
        )
        for n in rows("ip", "-j", "-4", "neigh")
        if n.get("lladdr")
    ]
    return dict(
        schema="dd-pocket-host-v1",
        collected_at=now,
        hostname=socket.gethostname(),
        configured_name=read("/etc/hostname"),
        os=read("/etc/os-release").split("PRETTY_NAME=")[-1].split("\n")[0].strip('"'),
        manufacturer=read("/sys/class/dmi/id/sys_vendor"),
        model=read("/sys/class/dmi/id/product_name")
        or read("/proc/device-tree/model").rstrip("\0"),
        interfaces=interfaces,
        controllers=controllers,
        peripherals=peripherals,
        usb=usb,
        neighbors=neighbors,
        limitations=problems,
    )


if __name__ == "__main__":
    print(json.dumps(collect(), ensure_ascii=True))
