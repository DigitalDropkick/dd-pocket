"""Upgrade a disposable debug installation containing overlapping, explicitly grouped Home history."""
from pathlib import Path
import json
import sys
import re
import time
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb,enable_live_ui,launch,pkg,shell,sql

def run(old,new):
    assert pkg.endswith('.debug') and shell('getprop','ro.kernel.qemu')=='1' and shell('getprop','ro.build.version.sdk')=='33'
    if old == new:
        # The release gate has already installed this APK on the verified disposable AVD.
        assert 'Success' in adb('install','-r',old)
        assert shell('pm','clear',pkg)=='Success'
    else:
        # Downgrade only this disposable debug package to reproduce the existing field schema.
        if 'package:'+pkg in shell('pm','list','packages',pkg).splitlines():assert 'Success' in adb('uninstall',pkg)
        assert 'Success' in adb('install',old)
    launch(); ui=enable_live_ui();assert ui(description='Home tab').wait(timeout=35)
    shell('am','force-stop',pkg)
    if old == new:
        # This release gate has one APK. Recreate only the previous site catalog in the
        # already verified disposable debug app. The two-APK upgrade uses the real predecessor.
        sql("DELETE FROM receipt WHERE name='site-canonical/v1'")
        sql("DELETE FROM site_reference WHERE origin='canonical'")
    refs=[(1,'home','First'),(2,'Acceptance','Keep original'),(3,'home','Second'),(4,'Car','Trip'),(5,'Brightview','Office'),(6,'Review','Unmapped')]
    for n,site,name in refs:sql(f"INSERT INTO site_reference VALUES({n},'{site}','{name}','local')")
    for n in (1,2,3):sql(f"INSERT INTO site_expectation VALUES({n},'ble','02:00:5E:00:00:02',1,{n})")
    stamp=int(time.time()*1000)-120000
    for n in range(1,7):
        site='s'+str(n)
        sql(f"INSERT INTO site_survey VALUES({n},'{site}',1)")
        raw=json.dumps(dict(src='Bluetooth LE',addr='02:00:5E:00:00:02',rssi=-56,at=stamp+n,key=site))
        sql(f"INSERT INTO observation(src,k,identity,t,row,sid,category,radio_addr,signal) VALUES('Bluetooth LE','{site}','BLE|fixture',{stamp+n},'{raw}','{site}','advertisement','02:00:5E:00:00:02',-56)")
    # More than one SQL page at an identical timestamp. Cursor continuation must use
    # the original rowid too, including when all records have the same identity.
    repeat=612
    body=json.dumps(dict(src='Bluetooth LE',addr='02:00:5E:00:00:02',rssi=-54,at=stamp+1))
    sql(f"""WITH RECURSIVE n(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<{repeat})
        INSERT INTO observation(src,k,identity,t,row,sid,category,radio_addr,signal)
        SELECT 'Bluetooth LE','burst-'||i,'BLE|fixture',{stamp+1},'{body}','s1','advertisement','02:00:5E:00:00:02',-54 FROM n""")
    r=dict(revision=1,at=stamp,changes=[dict(kind='location',key='acceptance',before='Acceptance',after='',before_group='',after_group='home')])
    sql("INSERT INTO receipt VALUES('inventory-location/v1/0000000000000001','"+json.dumps(r)+"')")
    assert 'Success' in adb('install','-r',new)
    def tap(label):
        q=dict(textMatches='(?i)^'+re.escape(label)+'$')
        if not ui(**q).wait(timeout=1):ui(scrollable=True).scroll.to(**q)
        ui(**q).click(timeout=12)
    for n in range(2):
        shell('am','force-stop',pkg);launch();assert ui(description='Home tab').wait(timeout=30)
        assert sql("select count(*) from observation")==str(6+repeat)
        m=json.loads(sql("select row from receipt where name='site-canonical/v1'"))
        assert sorted(m['canonical'])==['brightview','car','home'] and set(m['aliases'])=={'1','2','3','4','5'} and len(m['unmapped'])==1
        h=m['canonical']['home']
        assert sql(f'select count(*) from site_expectation where ref={h}')=='1'
        assert sql(f'select count(*) from site_survey where ref={h}')=='3'
        assert sql("select count(*) from site_reference")=='9'
    ui(description='Home tab').click(timeout=10);tap('Start LoRa + GPS')
    assert ui(textContains='Android sees no external USB device').wait(timeout=10)
    tap('Cancel USB request');ui.press('back');assert ui(description='Home tab').wait(timeout=10)
    tap('Start Root Wi-Fi survey');assert ui(text='Start an authorized passive Wi-Fi survey?').wait(timeout=6);tap('Cancel')
    tap('Locations / Baselines');assert ui(text='Select location').wait(timeout=30);tap('Select location');tap('Home')
    assert ui(textMatches='(?i)^Measurements · 615$').wait(timeout=25) or ui(scrollable=True).scroll.to(textMatches='(?i)^Measurements · 615$')
    tap('Original references');assert ui(textContains='Keep original').wait(timeout=10);tap('Done')
    tap('New to this baseline');assert ui(textContains='No matching evidence').wait(timeout=8);tap('Done')
    print('Upgrade and two cold starts preserved 618 original rows including 612 equal-time advertisements, three Home-linked sessions, a deduplicated expectation, an unresolved site and three active baselines. Home missing USB, root cancellation and evidence views passed.')
if __name__=='__main__':run(*sys.argv[1:3])
