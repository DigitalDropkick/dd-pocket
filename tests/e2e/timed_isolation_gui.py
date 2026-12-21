"""Exercise the real 120/60/60 s timer using only the selected debug AVD and virtual BLE."""

from contextlib import contextmanager
import io
import json
import zipfile
from pathlib import Path
import re
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import saved_document, wait_for
from verify_analysis import verify
from live_radar_emulator import (
    adb,
    enable_live_ui,
    launch,
    pkg,
    serial,
    shell,
    sql,
    tap,
)


@contextmanager
def virtual(address):
    helper = Path(sys.modules["live_radar_emulator"].__file__).with_name(
        "guided_beacon_emulator.py"
    )
    with subprocess.Popen(
        [sys.executable, str(helper), "--emulator-transmitter", address],
        text=True,
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
    ) as tx:
        assert tx.stdout.readline().strip() == "ready"
        try:
            tx.stdin.write("on\n")
            tx.stdin.flush()
            assert tx.stdout.readline().strip() == "on"
            yield
        finally:
            if tx.poll() is None:
                tx.stdin.write("exit\n")
                tx.stdin.flush()


def verify_private_export(ui, final):
    tap("Home tab")
    tap("Export time window", scroll=True)
    wait_for(lambda: ui(text="Save 24 hours ZIP").exists)

    def select(text):
        sel = {"textMatches": "(?i)" + re.escape(text)}
        if not ui(**sel).wait(timeout=0.6):
            ui(scrollable=True).scroll.to(**sel)
        ui(**sel).click(timeout=5)
        time.sleep(0.3)

    select("Full private fields")
    linked = "Linked Termux surveys and diagnostics"
    if ui(text=linked).exists and ui(text=linked).info["checked"]:
        select(linked)
    select("Complete · retained evidence")
    select("Create analysis ZIP")
    name = ui(className="android.widget.EditText").get_text(timeout=9)
    assert name.startswith("DD-Pocket-analysis-")
    ui(textMatches="(?i)save").click(timeout=6)
    path = saved_document(name if name.endswith(".zip") else name + ".zip")
    assert ui(textContains="Local export verified").wait(timeout=15) or ui(
        scrollable=True
    ).scroll.to(textContains="Local export verified")
    data = subprocess.check_output(["adb", "-s", serial, "exec-out", "cat", path])
    meta = verify(io.BytesIO(data))
    assert meta["mode"] == "complete" and meta["privacy_mask"] == 31
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        with archive.open("context/receipt.jsonl") as stream:
            rows = [
                json.loads(r["row"])
                for r in map(json.loads, stream)
                if r.get("name") == "isolation/v1/" + final["id"]
            ]
    assert rows == [final]
    print("PASS private export matches original marks, cue delays and corrections")


def run(apk):
    assert re.fullmatch(r"emulator-\d+", serial) and pkg.endswith(".debug")
    assert (
        shell("getprop", "ro.kernel.qemu") == "1"
        and shell("getprop", "ro.build.version.sdk") == "33"
    )
    assert "Success" in adb("install", "-r", str(Path(apk).resolve()))
    ui = enable_live_ui()
    for p in (
        "BLUETOOTH_SCAN",
        "BLUETOOTH_CONNECT",
        "POST_NOTIFICATIONS",
        "ACCESS_COARSE_LOCATION",
        "ACCESS_FINE_LOCATION",
    ):
        shell("pm", "grant", pkg, "android.permission." + p)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    assert ui(description="Home tab").wait(timeout=22)
    time.sleep(1)
    assert sql("select count(*) from field_run where ended is null") == "0"
    assert sql("select count(*) from receiver_run where ended is null") == "0"
    assert sql("select count(*) from receipt where name glob 'isolation/v1/*'") == "0"
    enrollment = sql("select count(*) from asset_identity")

    def click(**sel):
        if not ui(**sel).wait(timeout=2):
            ui(scrollable=True, className="android.widget.ScrollView").scroll.to(**sel)
        ui(**sel).click(timeout=8)

    def record():
        data = sql(
            "select row from receipt where name glob 'isolation/v1/*' order by rowid desc limit 1"
        )
        return json.loads(data) if data else {}

    a, b = "C2:00:5E:00:53:71", "C2:00:5E:00:53:72"
    tap("Home tab")
    tap("Bluetooth LE", scroll=True)
    ui(description="Duration", className="android.widget.Spinner").click(timeout=8)
    ui(text="5 minutes", resourceId="android:id/text1").click(timeout=8)
    assert ui(description="Duration").child(text="5 minutes").wait(timeout=5)
    for option in ("Record receiver movement hints", "Request Mesh message and beacon filters"):
        if not ui(text=option).exists:
            ui(scrollable=True).scroll.to(text=option)
        assert not ui(text=option).info["checked"]
        click(text=option)
        assert ui(text=option).info["checked"]
    with virtual(a), virtual(b):
        click(textMatches="(?i)^start collection$")
        wait_for(
            lambda: (
                sql(
                    "select count(*) from field_run where ended is null and sources='Bluetooth LE' and duration=300"
                )
                == "1"
            )
        )
        sid = sql("select id from field_run where ended is null")
        assert re.fullmatch("[0-9a-f-]+", sid)

        def observed():
            return int(
                sql(
                    f"select count(*) from observation where sid='{sid}' and category='advertisement'"
                )
            )

        wait_for(lambda: observed() > 6)
        print("Recording started", flush=True)
        tap("Live tab")
        tap("BLE isolation and saved comparisons", scroll=True)
        click(textMatches="(?i)^collecting · .*300s$")
        assert ui(text="Hands-free timed prompts").wait(timeout=7)
        ui(className="android.widget.EditText").set_text("Bench")
        if "mInputShown=true" in shell("dumpsys", "input_method"):
            ui.press("back")
        click(text="Hands-free timed prompts")
        click(text="Select test addresses")
        click(description="Test address for Bench")
        click(textContains=a)
        click(text="Use selections")
        click(className="android.widget.CheckBox", textContains=b)
        click(text="Start baseline")
        wait_for(lambda: record().get("timed"))
        first = record()
        assert (
            first["targets"] == {"0": a}
            and first["references"] == [b]
            and first["session"] == sid
        )
        print(
            "One virtual item, one independent virtual reference. Plan started.",
            flush=True,
        )
        click(text="Receiver moved")
        wait_for(lambda: len(record()["marks"]) == 2)
        ticks = record()["marks"]
        assert ticks[-1]["kind"] == "receiver" and ticks[0]["step"] == ticks[-1]["step"]
        now = int(shell("date", "+%s%3N"))
        began = time.monotonic() - (now - first["started"]) / 1000
        for step, delay in enumerate((120, 180, 240), 1):
            time.sleep(max(0, began + delay + 1.5 - time.monotonic()))
            wait_for(lambda: record()["step"] >= step, 8)
            value = record()
            last = value["marks"][-1]
            assert (
                last["basis"] == "planned"
                and last["at"] == last["planned_at"] == first["started"] + delay * 1000
            )
            assert 0 <= last["cue_at"] - last["at"] <= 3000
            print(
                "Scheduled step",
                step,
                "cue lag ms",
                last["cue_at"] - last["at"],
                "received",
                observed(),
                flush=True,
            )
        assert value["ended"] == first["started"] + 240000 and len(value["marks"]) == 5
        assert not value.get("edits")
        assert ui(textContains="Receiver moved. Repeat").wait(timeout=10)
        initial = observed()
        for count, action in enumerate(
            ("Mark step missed", "Undo review · restore original"), 1
        ):
            click(text="Review or correct steps")
            assert ui(text="Review actual movements").wait(timeout=6)
            ui(resourceId="android:id/text1", textContains="Bench")[0].click(timeout=8)
            click(text=action)
            wait_for(lambda: len(record()["edits"]) == count, 6)
        final = record()
        assert final["marks"] == value["marks"]
        assert [e["action"] for e in final["edits"]] == ["missed", "undo"]
        assert (
            observed() > initial
            and sql("select count(*) from asset_identity") == enrollment
        )
        print(
            "PASS planned marks, receiver annotation, missed step, undo, continued recording, no enrollment",
            flush=True,
        )
        wait_for(
            lambda: sql(f"select state from field_run where id='{sid}'") == "complete",
            80,
        )
    contexts = [json.loads(line).get("receiver_context") for line in sql(
        f"SELECT row FROM session_event WHERE sid='{sid}' AND kind='receipt'"
    ).splitlines()]
    contexts = [v for v in contexts if v]
    assert len(contexts) >= 6
    assert all(v["position"] == "not_requested" and not {"lat","lon","x","y","z"} & v.keys()
               for v in contexts)
    print("PASS opt-in private motion summaries",len(contexts),sum(v["samples"] for v in contexts))
    shell("am", "force-stop", pkg)
    launch()
    assert ui(description="Home tab").wait(timeout=15)
    assert record() == final
    verify_private_export(ui, final)
    print(
        "PASS retained marks and edits after cold start. No physical movement or acoustic output tested."
    )


if __name__ == "__main__":
    run(sys.argv[1])
