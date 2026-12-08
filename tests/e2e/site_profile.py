"""Create and edit a local site through the operator UI, then check the native-reference boundary."""
from pathlib import Path
import re
import sys
import uuid

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import wait_for
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql


def run():
    ui = enable_live_ui()
    assert shell("getprop", "ro.build.version.sdk") == "33" and pkg.endswith(".debug")
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    stamp = uuid.uuid4().hex[:10]
    original = "Site bench " + stamp
    renamed = "Renamed bench " + stamp
    note = "Synthetic site note " + stamp

    def button(text):
        selector = {"textMatches":"(?i)" + re.escape(text)}
        if not ui(**selector).wait(timeout=1):
            ui(scrollable=True).scroll.to(**selector)
        ui(**selector).click(timeout=6)

    def home():
        shell("am", "force-stop", pkg)
        shell("input", "keyevent", "KEYCODE_WAKEUP")
        shell("wm", "dismiss-keyguard")
        launch()
        assert ui(description="Home tab").wait(timeout=10)

    def profile():
        home()
        button("Open overview")
        # A returning overview can retain its scroll position below Search.
        # Its activity is the navigation receipt; the next action scrolls to the control.
        wait_for(lambda: ui.app_current()["activity"].endswith("AwarenessActivity"), secs=15)
        button("Frozen revisions and notes")
        assert ui(text="Site profile").wait(timeout=6)

    home()
    button("Baseline Manager")
    button("Create site")
    assert ui(text="Create local site").wait(timeout=8)
    site_field = ui(resourceId="android:id/custom").child(className="android.widget.EditText")
    site_field.set_text(original)
    assert site_field.get_text() == original
    ui(resourceId="android:id/button1", textMatches="(?i)create").click(timeout=6)
    query = "SELECT id FROM site_reference WHERE site='" + original + "'"
    wait_for(lambda: bool(sql(query)))
    ref = sql(query)
    profile()
    site = ui(description="Site name")
    name = ui(description="Baseline name")
    assert site.get_text() == original
    assert site.info["enabled"] and name.info["enabled"], "Baseline Manager created a site whose name fields are disabled"
    site.set_text(renamed)
    name.set_text("Desk reference")
    ui(className="android.widget.EditText", instance=2).set_text(note)
    button("Save profile")
    where = " FROM site_reference WHERE id=" + ref
    wait_for(lambda: sql("SELECT site||'|'||name" + where) == renamed + "|Desk reference")
    assert sql("SELECT note FROM site_note WHERE ref=" + ref) == note
    assert ui(textContains=renamed).wait(timeout=8), "Overview did not reflect the saved site name"
    profile()
    assert site.get_text() == renamed and name.get_text() == "Desk reference"
    assert ui(className="android.widget.EditText", instance=2).get_text() == note
    button("Close")
    # Insert only a synthetic native receipt reference. Its externally supplied names stay read-only.
    external = "Native bench " + stamp
    sql("INSERT INTO site_reference(site,name,origin) VALUES('" + external + "','Frozen bench','native')")
    home()
    button("Baseline Manager")
    button("Select site")
    ui(textContains=external).click(timeout=8)
    assert ui(textContains=external).wait(timeout=8)
    profile()
    assert site.get_text() == external and name.get_text() == "Frozen bench"
    assert not site.info["enabled"] and not name.info["enabled"]
    assert sql("SELECT count(*) FROM site_expectation WHERE ref=" + ref) == "0"
    print("Created a site from Baseline Manager, renamed the site and reference, and read back its private note after restart. Imported native names remained read-only.")


if __name__ == "__main__":
    run()
