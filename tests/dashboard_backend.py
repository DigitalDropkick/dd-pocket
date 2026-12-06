"""Check the installed command guard and the real FieldKit menu in a disposable prefix."""

import json
import os
import subprocess
import tempfile
from pathlib import Path

repo = Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory() as temporary:
    base = Path(temporary)
    home, prefix = base / "home", base / "prefix"
    bin_dir = prefix / "bin"
    bin_dir.mkdir(parents=True)
    home.mkdir()
    env = {**os.environ, "HOME": str(home), "PREFIX": str(prefix), "TERM": "dumb"}

    def run(*args, success=True, input_text=None, environment=env):
        result = subprocess.run(args, input=input_text, env=environment, capture_output=True,
                                text=True, timeout=12)
        assert (result.returncode == 0) == success, (args, result.stdout, result.stderr)
        return result.stdout

    run("bash", repo / "install.sh", "--check")
    assert not list(home.iterdir()) and not list(bin_dir.iterdir())
    run("bash", repo / "install.sh", "--apply")
    helper = bin_dir / "dd-pocket-backend"
    source_id = run("bash", repo / "scripts/dd-pocket-backend", "source-id").strip()
    assert run("bash", helper, "status").strip() == "dd-pocket-backend-v1 " + source_id
    assert set(run("bash", helper, "list-tools").splitlines()) == {p.name for p in bin_dir.iterdir()}

    # Unknown text cannot become shell input, even with an exact fingerprint.
    marker = base / "unexpected"
    run("bash", helper, "run", source_id, "monreport; touch " + str(marker), success=False)
    assert not marker.exists()
    database = home / ".local/share/dd-pocket/inventory.sqlite3"
    run("bash", helper, "run", "0" * 64, "moninventory history home", success=False)
    assert not database.exists()
    run("bash", helper, "run", source_id, "moninventory history home")
    assert database.exists()

    # A receipt copied before a changed installation cannot authorize a later command.
    inventory = bin_dir / "moninventory"
    original = inventory.read_bytes()
    inventory.write_bytes(b"#!/bin/sh\ntouch " + os.fsencode(marker) + b"\n")
    assert source_id not in run("bash", helper, "status")
    run("bash", helper, "run", source_id, "moninventory history home", success=False)
    assert not marker.exists()
    inventory.write_bytes(original)
    pcap_tool = bin_dir / "monpcap"
    pcap_tool.rename(base / "original-monpcap")
    assert "unavailable" in run("bash", helper, "status", success=False)
    pcap_tool.symlink_to(base / "original-monpcap")
    assert "unavailable" in run("bash", helper, "status", success=False)
    pcap_tool.unlink()
    (base / "original-monpcap").rename(pcap_tool)
    pcap_tool.chmod(0o644)
    assert "unavailable" in run("bash", helper, "status", success=False)
    pcap_tool.chmod(0o755)
    assert source_id in run("bash", helper, "status")

    # Select the actual menu option. Only the offline parser is replaced by a recorder.
    mock = base / "mock-bin"
    mock.mkdir()
    (mock / "monpcap").write_text('#!/bin/sh\nprintf "%s\\n" "$@" > "$HOME/selected"\n')
    (mock / "monpcap").chmod(0o755)
    fixture = base / "selected fixture.pcap"
    fixture.touch()
    menu = run("bash", bin_dir / "fieldkit", input_text=f"13\n{fixture}\n\n0\n",
               environment={**env, "PATH": f"{mock}:{env['PATH']}"})
    assert "[13] Analyze an existing radiotap PCAP file" in menu
    assert (home / "selected").read_text().splitlines() == [str(fixture)]
    listed=home/"fieldcaptures/bench/saved fixture.pcap"
    listed.parent.mkdir(parents=True)
    listed.touch()
    menu=run("bash", bin_dir/"fieldkit", input_text="13\n1\n\n0\n", environment={**env,"PATH":f"{mock}:{env['PATH']}"})
    assert "[1]" in menu and (home/"selected").read_text().splitlines()==[str(listed)]

print("PASS: staged installer, fixed commands, changed or missing backend, and FieldKit option 13")

with tempfile.TemporaryDirectory() as temporary:
    base=Path(temporary);home=base/"home";prefix=base/"prefix"
    home.mkdir();(prefix/"bin").mkdir(parents=True)
    env={**os.environ,"HOME":str(home),"PREFIX":str(prefix)}
    run("bash",repo/"install.sh","--apply",environment=env)
    guard=prefix/"bin/dd-pocket-backend"
    fingerprint=run("bash",guard,"source-id",environment=env).strip()
    for args in (["field","0"*64,"review","fixture"],["field",fingerprint,"review","fixture;exit"],
                 ["field",fingerprint,"review","fixture","quiet","-1"],["field",fingerprint,"reference","fixture","quiet","4","2"],
                 ["field",fingerprint,"series","fixture","4","30","105;echo"],["field",fingerprint,"unknown","fixture"]):
        run("bash",guard,*args,success=False,environment=env)
    for args in (["lora","0"*64,"start","a"*32,"30","Bench","0"],["lora",fingerprint,"start","../invalid","30","Bench","0"],
                 ["lora",fingerprint,"start","a"*32,"9999","Bench","0"],["lora",fingerprint,"start","a"*32,"30","A;exit","0"],
                 ["lora",fingerprint,"start","a"*32,"30","Bench","2"],["lora",fingerprint,"other","a"*32]):
        run("bash",guard,*args,success=False,environment=env)
    assert not (home/".local/share/dd-pocket/lora-rc3").exists()
    receipts=home/"DD-Pocket-Reports"
    assert [p.name for p in receipts.iterdir()] == ["backend-install.json"]
    installed=json.loads((receipts/"backend-install.json").read_text())
    assert installed["schema"] == "dd-pocket-backend-install-v1" and installed["fingerprint"] == fingerprint
    assert installed["external_policy"] == "default_disabled" and not (home/".termux/termux.properties").exists()
    run("bash",guard,"field",fingerprint,"review","fixture",environment=env)
    doc=json.loads((home/"DD-Pocket-Reports/site-review.json").read_text())
    assert doc["status"]=="no_imports" and not (home/".local/share/dd-pocket/inventory.sqlite3").exists()
print("PASS: typed dashboard action guard, invalid arguments, mismatched fingerprint and offline review")
