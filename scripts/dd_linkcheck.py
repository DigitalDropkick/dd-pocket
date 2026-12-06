"""Bound, metadata-free reachability checks after managed restoration. No default remote host."""
import ctypes
import ipaddress
import re
import socket
import ssl
import subprocess
import time

HOST = re.compile(r"(?=.{1,253}$)(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")

def verify(handle, gateway, host):
    if not re.fullmatch(r"[1-9][0-9]{0,19}",handle) or int(handle)>2**64-1:
        raise ValueError("Invalid Android Wi-Fi network handle")
    if host and not HOST.fullmatch(host):
        raise ValueError("Enter just an owned DNS hostname")
    result={"gateway":"unavailable","dns":"not_tested","https":"not_tested","checked_at_ms":int(time.time()*1000)}
    if gateway!="-":
        peer=ipaddress.IPv4Address(gateway)
        if peer.is_multicast or peer.is_unspecified or peer.is_loopback:raise ValueError("Invalid Wi-Fi gateway")
        try:
            probe=subprocess.run(["/system/bin/ping","-I","wlan0","-c","1","-W","2",str(peer)],stdin=subprocess.DEVNULL,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=3)
            result["gateway"]="verified" if probe.returncode==0 else "unverified"
        except (OSError,subprocess.TimeoutExpired):pass
    if not host:return result
    # The Android NDK binds this short-lived Termux child and its resolver to the explicitly supplied
    # Wi-Fi network handle. Failure is terminal; it must never fall through to PAN or a default route.
    try:
        api=ctypes.CDLL("libandroid.so");bind=api.android_setprocnetwork
        bind.argtypes=[ctypes.c_uint64];bind.restype=ctypes.c_int
        if bind(int(handle))!=0:return result|{"dns":"unavailable","https":"unavailable"}
    except (OSError,AttributeError):return result|{"dns":"unavailable","https":"unavailable"}
    try:
        addresses=socket.getaddrinfo(host,443,type=socket.SOCK_STREAM)
        result["dns"]="verified" if addresses else "unverified"
    except OSError:return result|{"dns":"unverified"}
    if not addresses:return result
    # Only a root-path HEAD with a verified system trust store; no redirects or response bodies.
    context=ssl.create_default_context()
    result["https"]="unverified"
    for family,kind,proto,_,address in addresses[:2]:
        try:
            with socket.socket(family,kind,proto) as sock:
                sock.settimeout(2);sock.connect(address)
                with context.wrap_socket(sock,server_hostname=host) as tls:
                    tls.sendall(("HEAD / HTTP/1.1\r\nHost: "+host+"\r\nConnection: close\r\n\r\n").encode("ascii"))
                    with tls.makefile("rb") as reply: line=reply.readline(128)
                    if re.match(rb"HTTP/1\.[01] [1-5][0-9]{2}\b",line):result["https"]="verified";break
        except (ssl.SSLError,OSError):continue
    return result


if __name__=="__main__":
    import json,sys
    print(json.dumps(verify(*sys.argv[1:])))
