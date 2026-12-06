"""Exercise normal GUI recording against a duplicate key and a rejected write in the emulator DB."""
import time
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql, tap
from asset_registry_emulator import wait_for


def main():
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    ui=enable_live_ui()
    launch()
    ui(description="Home tab").click()
    assert sql("SELECT count(*) FROM field_run WHERE state='collecting'")=="0"
    for permission in ("ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION","BLUETOOTH_SCAN","BLUETOOTH_CONNECT","POST_NOTIFICATIONS"):
        shell("pm","grant",pkg,"android.permission."+permission)
    def run(fault):
        before=int(sql("SELECT coalesce(max(rowid),0) FROM field_run"))
        name="ddp_test_rejected" if fault else "ddp_test_duplicate"
        try:
            # These triggers only affect the debug SQLite database on this disposable device.
            if fault:
                sql("CREATE TRIGGER "+name+" BEFORE INSERT ON observation BEGIN SELECT RAISE(IGNORE); END")
            else:
                # The fixture pre-commits the exact key. The production insert sees a genuine primary-key conflict.
                cols="src,k,identity,t,row,sid,category,nickname,signal,screen,radio_addr"
                values=",".join("NEW."+col for col in cols.split(","))
                sql("CREATE TRIGGER "+name+" BEFORE INSERT ON observation WHEN NOT EXISTS(SELECT 1 FROM observation WHERE src=NEW.src AND k=NEW.k) BEGIN INSERT INTO observation("+cols+") VALUES("+values+"); END")
            # New receipts can move the Home controls between discovering and tapping a button.
            # Retry only while Home is still visible; collection starts at the separate confirmation.
            for _ in range(3):
                tap("BLE + Wi-Fi", scroll=True)
                if ui(text="Android observation session").wait(timeout=3):
                    break
                assert ui(description="Home tab").exists, "Unexpected screen while opening the recorder"
            assert ui(text="Android observation session").exists
            ui(description="Duration",className="android.widget.Spinner").click(timeout=5)
            tap("30 seconds")
            for label in ("Bluetooth LE advertisements","Managed Android Wi-Fi discovery"):
                if not ui(text=label).info["checked"]:ui(text=label).click()
            tap("Start")
            wait_for(lambda:sql("SELECT count(*) FROM field_run WHERE rowid>"+str(before))=="2")
            if fault:
                wait_for(lambda:int(sql("SELECT count(*) FROM field_run WHERE rowid>"+str(before)+" AND state='partial'"))>=1,35)
            wait_for(lambda:sql("SELECT count(*) FROM field_run WHERE rowid>"+str(before)+" AND state='collecting'")=="0",45)
            q=("SELECT state,received,inserted,duplicates,failed,(SELECT count(*) FROM observation WHERE sid=f.id) FROM field_run f JOIN write_health w ON f.id=w.sid WHERE f.rowid>"+str(before))
            rows=[ln.split("|") for ln in sql(q).splitlines()]
            assert rows
            for state,got,added,duplicates,failed,actual in rows:
                assert int(got)==int(added)+int(duplicates)+int(failed)
                assert int(actual)==int(added)+(0 if fault else int(duplicates))
                if int(failed)>0:assert state=="partial"
            if fault:assert any(int(v[4])>0 for v in rows)
            else:assert any(int(v[3])>0 for v in rows)
            print(("Injected storage fault" if fault else "Duplicate-key fixture"),rows,flush=True)
        finally:
            sql("DROP TRIGGER IF EXISTS "+name)
    run(False)
    run(True)
    assert sql("PRAGMA integrity_check")=="ok"

if __name__=="__main__":main()
