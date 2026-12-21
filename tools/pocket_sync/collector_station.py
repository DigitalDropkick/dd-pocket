"""Bounded private intake. It runs separately from the read-only observatory and radio daemon."""

import argparse
import fcntl
import ipaddress
import json
import os
import shutil
import sqlite3
import ssl
import subprocess
import tempfile
import zipfile
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

import collector_store as store

PORT = 8744
ROUTE = "/pocket/v1/managed"
NET = ipaddress.ip_network("100.64.0.0/10")
FREE = 2 << 30


def node(ip):
    who = subprocess.run(
        ["tailscale", "whois", "--json", ip], check=True, capture_output=True, timeout=5
    )
    return json.loads(who.stdout)["Node"]["StableID"]


def verified(config):
    listen = config["listen"]
    if ipaddress.ip_address(listen) not in NET:
        raise ValueError("Use the dedicated Tailscale address")
    devices = config["receivers"]
    if not 1 <= len(devices) <= 8:
        raise ValueError("Enroll the receivers first")
    for field in ("name", "ip", "node", "installation"):
        if len({v[field] for v in devices}) != len(devices):
            raise ValueError("Repeated receiver identity")
    for v in devices:
        if (
            not store.SLUG.fullmatch(v["name"])
            or v["ip"] == listen
            or ipaddress.ip_address(v["ip"]) not in NET
            or not v["model"]
            or not v["installation"]
            or not v["node"]
        ):
            raise ValueError("Invalid dedicated receiver")
    return {v["ip"]: v for v in devices}


def consume(stream, headers, folder, identity):
    def single(k):
        candidates = headers.get_all(k, [])
        if len(candidates) != 1:
            raise ValueError("Missing or repeated transfer header")
        return candidates[0]

    def size(k):
        v = single(k)
        if not v.isascii() or not v.isdecimal() or len(v) > 9:
            raise ValueError("Invalid length")
        return int(v)

    if single("Content-Type") != "application/octet-stream" or any(
        k in headers for k in ("Transfer-Encoding", "Content-Encoding", "Expect")
    ):
        raise ValueError("Unsupported encoding")
    length, first = size("Content-Length"), size("X-Run-Length")
    run, sealed = single("X-Run-SHA256"), single("X-Sweep-SHA256")
    if not (0 < first <= store.MAX_FILE and 0 < length - first <= store.MAX_FILE):
        raise ValueError("File size outside limit")
    if shutil.disk_usage(folder).free < FREE + length * 6:
        raise OSError("Station reserve reached")
    with tempfile.TemporaryDirectory(dir=folder, prefix=".receiving-") as t:
        z1, z2 = Path(t) / "run.zip", Path(t) / "sweep.zip"
        store.receive(stream, z1, first, run)
        store.receive(stream, z2, length - first, sealed)
        return store.ingest(folder, identity, z1, z2, run, sealed)


class Handler(BaseHTTPRequestHandler):
    server_version = "Pocket"
    sys_version = ""

    def log_message(self, fmt, *args):
        # Never put a URL, address, header, digest or exception payload in the journal.
        return

    def do_POST(self):
        if self.path != ROUTE:
            self.send_error(404)
            return
        try:
            receipt = consume(
                self.rfile,
                self.headers,
                self.server.folder,
                self.server.devices[self.client_address[0]],
            )
        except (
            KeyError,
            ValueError,
            TypeError,
            IndexError,
            zipfile.BadZipFile,
            EOFError,
            OverflowError,
        ):
            print("Upload declined during validation", flush=True)
            self.send_error(422)
            return
        except (OSError, sqlite3.Error):
            print("Station busy or storage unavailable", flush=True)
            self.send_error(503)
            return
        body = json.dumps(receipt, separators=(",", ":")).encode()
        self.send_response(200)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
        print("Verified", receipt["rows"], "rows, added", receipt["added"], flush=True)


class Intake(HTTPServer):
    """One bounded writer. Check the exact tailnet peer before accepting HTTP headers."""

    request_queue_size = 8

    def __init__(self, address, folder, devices, tls):
        self.folder = folder
        self.devices = devices
        self.tls = tls
        super().__init__(address, Handler)

    def verify_request(self, request, client_address):
        ip = client_address[0]
        if ip not in self.devices:
            return False
        try:
            return node(ip) == self.devices[ip]["node"]
        except (OSError, subprocess.SubprocessError, ValueError, TypeError, KeyError):
            print("Peer verification unavailable", flush=True)
            return False

    def process_request(self, request, client_address):
        request.settimeout(20)
        try:
            with self.tls.wrap_socket(request, server_side=True) as conn:
                self.finish_request(conn, client_address)
        except OSError:
            print("Connection interrupted", flush=True)

    def handle_error(self, request, client_address):
        print("Intake failed, no acknowledgement sent", flush=True)


def serve(path):
    os.umask(0o077)
    config = json.loads(path.read_text())
    devices = verified(config)
    directory = store.private(path.parent)
    folder = store.private(config["history"])
    if folder.name != "receivers" or folder == directory:
        raise ValueError("Dedicated station directory required")
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(directory / "station.crt", directory / "station.key")
    with (folder / ".writer.lock").open("ab") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        with Intake((config["listen"], PORT), folder, devices, tls) as server:
            print("Ready for", len(devices), "enrolled receivers", flush=True)
            server.serve_forever()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("config", type=Path)
    serve(parser.parse_args().config.resolve())
