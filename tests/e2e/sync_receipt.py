"""Verify a locally presented, synthetic station acknowledgement through Android Files."""
import base64
import hashlib
import json
from pathlib import Path
import sys
import uuid

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import choose_file, local_document, wait_for
from live_radar_emulator import enable_live_ui, pkg, shell, sql, tap


def run():
    ui = enable_live_ui()
    assert shell("getprop", "ro.build.version.sdk") == "33" and pkg.endswith(".debug")
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    assert sql("SELECT count(*) FROM receiver_run WHERE ended IS NULL") == "0"
    sid = uuid.uuid4().hex
    timestamp = int(shell("date", "+%s"))
    start = (timestamp - 31) * 1000
    addr = "02:00:5E:00:53:0A"
    row = json.dumps({"src":"Bluetooth LE","addr":addr,"at":start,"session":sid,
                      "rssi":-67,"class":"advertisement","samples":1})
    sql(f"""BEGIN;
        INSERT INTO field_run VALUES('{sid}',{start},30,'Bluetooth LE','complete',{start+30000},1);
        INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES
          ('Bluetooth LE','{sid}','Bluetooth LE|{addr}||0',{start},'{row}','{sid}','advertisement',-67,'{addr}');
        INSERT INTO export_job(id,kind,target,updated) VALUES('{sid}','android','downloads',{start+30000});
        COMMIT;""")
    job = " FROM export_job WHERE id='" + sid + "'"
    ack = " FROM sync_ack WHERE id='" + sid + "'"
    def evidence():
        shell("input", "keyevent", "KEYCODE_WAKEUP")
        shell("wm", "dismiss-keyguard")
        if ui.app_current()["package"] == "com.android.documentsui":
            ui.press("back")
        shell("am", "force-stop", pkg)
        shell("am", "start", "-W", "--activity-clear-task",
              "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
              "-n", pkg + "/com.digitaldropkick.pocket.DashboardActivity")
        assert ui(description="Evidence tab").wait(timeout=10)
        tap("Evidence tab")
        assert ui(text="Saved surveys, local exports and comparisons").wait(timeout=8)
    def control(caption):
        if not ui(text=caption).exists:
            ui(scrollable=True).scroll.to(text=caption)
        ui(text=caption).click(timeout=8)
    def document(action, name):
        title = ui(text="Offline remote receipts")
        for _ in range(2):
            if title.exists:
                break
            control("Remote synchronization receipts")
            if title.wait(timeout=8):
                break
        assert title.exists, ("Receipt workspace did not open from Evidence", ui.app_current())
        ui(textMatches="(?i)" + action).click()
        drawer = ui(descriptionMatches="(?i)show roots|open navigation drawer")
        assert drawer.wait(timeout=8)
        choose_file(name)

    evidence()
    control("Retry pending")
    wait_for(lambda: sql("SELECT state"+job) == "exported", 45)
    digest = sql("SELECT sha"+job)
    filename = f"/sdcard/Download/DDK-Surveys/dd-pocket-android-{sid}-{digest[:16]}.zip"
    assert shell("sha256sum", filename).split()[0] == digest
    assert sql("SELECT count(*)"+ack) == "0"

    # This in-memory fixture signs no APK and only its public key is sent to the AVD.
    key = ec.generate_private_key(ec.SECP256R1())
    public = key.public_key()
    fingerprint = hashlib.sha256(public.public_bytes(serialization.Encoding.DER,
                                serialization.PublicFormat.SubjectPublicKeyInfo)).hexdigest()
    prefix = "ddp-" + sid[:7]
    keyfile, bad, good = prefix + "-key.txt", prefix + "-bad.json", prefix + "-good.json"
    local_document(keyfile, public.public_bytes(serialization.Encoding.PEM,
                   serialization.PublicFormat.SubjectPublicKeyInfo), "text/plain")
    def receipt(bundle):
        schema, station = "dd-pocket-sync-receipt-v1", "EmulatorBench"
        signed = f"{schema}\n{sid}\n{bundle}\n{station}\n{timestamp}\n".encode("ascii")
        signature = key.sign(signed, ec.ECDSA(hashes.SHA256()))
        return json.dumps({"schema":schema,"session":sid,"sha256":bundle,"station":station,
                           "verified_at":timestamp,"signature":base64.b64encode(signature).decode("ascii")}).encode()
    local_document(bad, receipt("0"*64), "application/json")
    local_document(good, receipt(digest), "application/json")
    document("trust public key", keyfile)
    assert ui(textContains=fingerprint).wait(timeout=6)
    ui(textMatches="(?i)fingerprint matches").click()
    document("import receipt", bad)
    assert ui(textStartsWith="Verification failed").wait(timeout=6)
    assert sql("SELECT state"+job) == "exported" and sql("SELECT count(*)"+ack) == "0"
    for _ in range(2):
        document("import receipt", good)
        assert ui(textStartsWith="Signed receipt verified").wait(timeout=8)
        assert sql("SELECT state"+job) == "synchronized"
        assert sql("SELECT station||'|'||key_sha"+ack) == "EmulatorBench|" + fingerprint
        assert sql("SELECT count(*)"+ack) == "1"
        evidence()
    assert shell("sha256sum", filename).split()[0] == digest
    assert sql("SELECT count(*) FROM observation WHERE sid='" + sid + "'") == "1"
    print("Local-only export, mismatched digest rejection, verified acknowledgement, idempotent re-import and cold readback passed.")


if __name__ == "__main__":
    run()
