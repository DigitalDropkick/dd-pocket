#!/usr/bin/env python3
"""Install two user-owned Termux shortcuts and a local Downloads link on the configured phone."""
import base64
import ipaddress
import json
import shlex
from pathlib import Path

from pocket_sync import Phone, config

HERE = Path(__file__).resolve().parent
INSTALL = """import base64,json,os,sys,tempfile
from pathlib import Path
cfg=json.load(sys.stdin)
home=Path.home()
target={'launcher':Path(os.environ['PREFIX'])/'bin/pocket-field',
        'status':Path(os.environ['PREFIX'])/'bin/pocket-sync-status',
        'url':home/'.config/dd-pocket-sync/view-url',
        'link':Path('/sdcard/Download/DD-Pocket-Sync/Open Field Activity.html')}
payload={k:base64.b64decode(cfg[k],validate=True) for k in target}
for k,p in target.items():
    if p.is_symlink() or p.parent.is_symlink() or (p.exists() and p.read_bytes()!=payload[k]):
        raise SystemExit('Existing phone file differs; review before replacing '+k)
for k,p in target.items():
    if p.exists():continue
    p.parent.mkdir(mode=0o700,parents=True,exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=p.parent,delete=False) as f:
        temp=Path(f.name)
        try:
            f.write(payload[k]);f.flush();os.fsync(f.fileno())
            os.chmod(temp,0o700 if k in ('launcher','status') else 0o600)
            os.replace(temp,p)
        finally:
            temp.unlink(missing_ok=True)
for k,p in target.items():
    assert p.read_bytes()==payload[k]
print('Phone shortcuts and Downloads link verified')
"""


def main():
    cfg=config()
    address=ipaddress.IPv4Address(cfg["bind"])
    port=cfg.getint("view_port")
    if address not in ipaddress.ip_network("100.64.0.0/10") or not 1<=port<=65535:
        raise SystemExit("Invalid station address")
    url=f"http://{address}:{port}/"
    link=f'''<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>DD Pocket Field Activity</title><h1>DD Pocket Field Activity</h1>
<p>Connect Tailscale, then open the station.</p><p><a href="{url}">Open Field Activity</a></p></html>'''
    data={"launcher":(HERE/"pocket-field").read_bytes(),"status":(HERE/"pocket-sync-status").read_bytes(),
          "url":(url+"\n").encode(),"link":link.encode()}
    encoded={k:base64.b64encode(v).decode("ascii") for k,v in data.items()}
    phone=Phone(cfg)
    print(phone.command("python -c "+shlex.quote(INSTALL),data=json.dumps(encoded).encode()).decode().strip())


if __name__=="__main__":
    main()
