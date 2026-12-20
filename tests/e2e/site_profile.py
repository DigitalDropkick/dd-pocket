"""Save a canonical site note and verify both its identity and readback after a cold launch."""
from pathlib import Path
import re
import sys
import time
import xml.etree.ElementTree as ET
import uuid
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import wait_for
from live_radar_emulator import enable_live_ui,launch,pkg,selected_site,shell,sql


def run():
    assert pkg.endswith('.debug') and shell('getprop','ro.kernel.qemu')=='1'
    ui=enable_live_ui()
    def button(label):
        q={'textMatches':'(?i)^'+re.escape(label)+'$'}
        if not ui(**q).wait(timeout=1):ui(scrollable=True).scroll.to(**q)
        for _ in range(15):
            for item in ET.fromstring(ui.dump_hierarchy()).iter('node'):
                if item.attrib.get('text','').casefold()==label.casefold():
                    bounds=list(map(int,re.findall(r'\d+',item.attrib['bounds'])))
                    if len(bounds)==4 and bounds[3]>bounds[1]:
                        ui.click((bounds[0]+bounds[2])//2,(bounds[1]+bounds[3])//2)
                        return
            time.sleep(.15)
        raise AssertionError('Control is unavailable: '+label)
    def home():
        shell('am','force-stop',pkg);launch()
        assert ui(description='Home tab').wait(timeout=25)
    def details():
        home();button('Open overview')
        wait_for(lambda:ui.app_current()['activity'].endswith('AwarenessActivity'),secs=22)
        button('Frozen revisions and notes');assert ui(text='Site profile').wait(timeout=10)
    home();button('Baseline Manager');button('Select site')
    assert ui(text='Select site baseline').wait(timeout=12)
    chooser=ui(resourceId='android:id/select_dialog_listview')
    assert chooser.wait(timeout=8)
    for place in ('Home','Car','Brightview'):assert chooser.child(text=place).wait(timeout=8)
    ref=int(sql("SELECT id FROM site_reference WHERE site='home' AND origin='canonical'"))
    chooser.child(text='Home').click(timeout=10)
    assert chooser.wait_gone(timeout=8)
    # Wait for SharedPreferences.apply() to reach disk before deliberately killing the app.
    wait_for(lambda:selected_site()==ref,8)
    details()
    assert ui(description='Site name').get_text()=='Home'
    assert not ui(description='Site name').info['enabled'] and not ui(description='Baseline name').info['enabled']
    note='Synthetic site note '+uuid.uuid4().hex[:10]
    ui(className='android.widget.EditText',instance=2).set_text(note)
    button('Save profile')
    wait_for(lambda:sql("SELECT note FROM site_note JOIN site_reference ON site_reference.id=site_note.ref WHERE site='home' AND origin='canonical'")==note)
    details()
    assert ui(className='android.widget.EditText',instance=2).get_text()==note
    button('Close')
    print('Verified three active sites, protected canonical names and persisted editable notes after cold launch.')
if __name__=='__main__':run()
