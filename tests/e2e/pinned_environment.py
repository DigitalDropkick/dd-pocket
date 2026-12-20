"""Follow one selected measurement through the overview, radar and cold restart on an AVD."""
import json
from pathlib import Path
import re
import sys
import time
import uuid
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql
from asset_registry_emulator import wait_for


def run():
    ui = enable_live_ui()
    assert shell("getprop", "ro.build.version.sdk") == "33" and pkg.endswith(".debug")
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    assert sql("SELECT count(*) FROM receiver_run WHERE ended IS NULL") == "0"
    token = uuid.uuid4().hex[:10]
    addr = "02:00:5E:" + ":".join(token[i:i+2] for i in (0,2,4)).upper()
    name = "Bench pinned " + token
    expected = "wifi|" + addr

    def pref():
        raw = shell("run-as", pkg, "sh", "-c",
                    "if test -f shared_prefs/live-awareness.xml; then cat shared_prefs/live-awareness.xml; fi")
        if not raw:
            return ""
        return next((p.text or "" for p in ET.fromstring(raw) if p.get("name") == "pin"), "")

    def action(label):
        selector = {"textMatches": "(?i)" + re.escape(label)}
        for _ in range(5):
            # Home refreshes its recorder cards. Read and tap the same accessibility snapshot.
            for n in ET.fromstring(ui.dump_hierarchy()).iter("node"):
                if n.get("text","").casefold()!=label.casefold():continue
                x,y,r,b=map(int,re.findall(r"\d+",n.get("bounds","")))
                if r>x and b>y:
                    ui.click((x+r)//2,(y+b)//2)
                    return
            scroller=ui(scrollable=True)
            if scroller.wait(timeout=1):scroller.scroll.to(**selector)
        raise AssertionError("Missing "+label+" in "+ui.app_current()["activity"])

    def overview():
        shell("am", "force-stop", pkg)
        launch()
        assert ui(description="Home tab").wait(timeout=10)
        ui(description="Home tab").click()
        action("Open overview")
        wait_for(lambda: ui.app_current()["activity"].endswith(".AwarenessActivity"),12)
        if not ui(text="Search or pin").wait(timeout=1):
            ui(scrollable=True).scroll.to(text="Search or pin")
        assert ui(text="Search or pin").wait(timeout=8), "Overview search is missing"

    def select():
        action("Search or pin")
        query = ui(className="android.widget.EditText")
        assert query.wait(timeout=5)
        query.set_text(addr)
        # The keyboard can resize the dialog between two accessibility snapshots.
        ui(resourceId="android:id/button1").click(timeout=6)
        assert ui(text="Observed identities").wait(timeout=6)
        target = ui(resourceId="android:id/text1", textContains=name)
        assert target.wait(timeout=8), "Retained Wi-Fi reading absent from exact address search"
        target.click(timeout=6)

    at = int(shell("date", "+%s")) * 1000 - 1000
    raw = {"src":"Android Wi-Fi", "addr":addr, "name":name, "key":token, "at":at,
           "mhz":2412, "rssi":-59, "samples":1, "class":"platform_update"}
    fields = [raw["src"], token, raw["src"]+"|"+addr+"||2412", at, json.dumps(raw),
              "synthetic-pin", "platform_update", -59, addr]
    sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES(" +
        ",".join("'" + str(v).replace("'", "''") + "'" for v in fields) + ")")
    # Load this retained record through a real cold projection, alongside the current receivers.
    overview()
    select()
    ui(resourceId="android:id/button3",textMatches="(?i)^pin$").click(timeout=6)
    wait_for(lambda: pref() == expected, 5)
    action("Signal radar")
    radar = {"descriptionStartsWith": "Radar point · Android Wi-Fi · " + addr}
    if not ui(**radar).wait(timeout=2):
        ui(scrollable=True,className="android.widget.ScrollView").scroll.to(descriptionStartsWith=radar["descriptionStartsWith"])
    assert ui(**radar).wait(timeout=8), "Selected Wi-Fi measurement missing on radar"
    overview()
    assert pref() == expected
    action("Open pinned signal")
    # Public evidence now precedes the registry actions. Verify the actual button after scroll.
    assert ui(text="Raw observation").wait(timeout=8)
    if not ui(text="Unpin identity").exists:
        ui(scrollable=True,className="android.widget.ScrollView").scroll.to(text="Unpin identity")
    assert ui(text="Unpin identity").wait(timeout=8), "Reopened detail lost its pinned state"
    assert ui(textContains=addr).exists, "Pinned detail did not identify the selected address"
    action("Back to radar")
    select()
    ui(resourceId="android:id/button3",textMatches="(?i)^unpin$").click(timeout=6)
    wait_for(lambda: pref() == "", 5)
    assert sql("SELECT count(*) FROM observation WHERE k='" + token + "'") == "1"
    print("Searched, pinned, inspected on the radar and reopened pinned evidence after restart; reversible pin retained the original row.")


if __name__ == "__main__":
    run()
