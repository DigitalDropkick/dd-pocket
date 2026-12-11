"""Read a sealed receiver outcome through Home, the saved library and the reopened detail."""
import json
import sys
import time
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql


def run():
    assert shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == "33"
    launch()
    ui = enable_live_ui()
    now = int(shell("date", "+%s"))
    sid = uuid.uuid4().hex
    row = dict(id=sid, started=now-34, ended=now, radio=True, state="partial",
               detail="Critical handset battery · survey saved", packets=0)
    sql("INSERT INTO receiver_run VALUES('%s',%d,%d,'%s')" %
        (sid, (now-34)*1000, now*1000, json.dumps(row)))
    for _ in range(2):
        shell("am","force-stop",pkg)
        launch()
        assert ui(description="Home tab").wait(timeout=8)
        saved = ui(text="Saved results", clickable=True)
        if not saved.exists:
            ui(scrollable=True).scroll.to(text="Saved results", clickable=True)
        assert saved.wait(timeout=6)
        # Activate the current accessible control; stale absolute bounds can hit Equipment map.
        saved.click(timeout=8)
        assert ui(text="All saved results").wait(timeout=8)
        published = ui(textMatches="(?is).*USB / GPS.*partial.*")
        if not published.exists:
            ui(scrollable=True).scroll.to(textMatches="(?is).*partial.*")
        assert published.wait(timeout=5), "Missing saved partial outcome in library"
        published.click()
        assert ui(textContains="Critical handset battery").wait(timeout=5), "Missing original end receipt"
        assert ui(textContains="0 retained rows").exists
    print("Partial receiver outcome and critical-battery reason opened twice after cold restart.")


if __name__ == "__main__":
    run()
