"""Exercise both operator shortcuts and an unplugged USB receiver using a disposable Android 13 AVD."""
import re
import time
import xml.etree.ElementTree as ET
from sweep_gui import COMP, PKG, SERIAL, SWEEP, await_value, shell, sql
import uiautomator2 as u2


def run():
    assert re.fullmatch(r'emulator-\d+', SERIAL)
    assert shell('getprop', 'ro.kernel.qemu') == '1' and shell('getprop', 'ro.build.version.sdk') == '33'
    assert sql('SELECT count(*) FROM receiver_run WHERE ended IS NULL') == '0'
    before = sql('SELECT count(*) FROM receiver_run')
    ui = u2.connect(SERIAL)
    shell('input', 'keyevent', 'KEYCODE_WAKEUP'); shell('wm', 'dismiss-keyguard')

    def button(label):
        return ui(textMatches='(?i)^' + re.escape(label) + '$')

    def wait_screen():
        assert ui(textContains='Android sees no external USB device').wait(timeout=15)
        assert ui(textContains='Waiting for a USB receiver').wait(timeout=12)
        assert not button('Start survey').info['enabled']
        assert sql('SELECT count(*) FROM receiver_run') == before

    def prefs():
        xml = shell('run-as', PKG, 'cat', 'shared_prefs/home-receiver.xml')
        return {e.get('name'): e.get('value', e.text) for e in ET.fromstring(xml)}

    shell('am', 'force-stop', SWEEP); shell('am', 'force-stop', PKG)
    shell('am', 'start', '-n', COMP)
    assert button('Start collection').wait(timeout=18)
    await_value(lambda: button('Start collection').info['enabled'])
    button('LoRa survey').click(timeout=10); wait_screen()
    first = prefs()['request']
    button('Recheck USB').click(timeout=5)
    assert prefs()['request'] == first
    shell('settings', 'put', 'system', 'accelerometer_rotation', '0')
    try:
        shell('settings', 'put', 'system', 'user_rotation', '1')
        wait_screen(); assert prefs()['request'] == first
        ui.press('home'); time.sleep(1)
        assert sql('SELECT count(*) FROM receiver_run') == before
        shell('am', 'start', '-n', COMP); button('LoRa survey').click(timeout=12)
        wait_screen(); assert prefs()['request'] == first
        button('Cancel USB request').click(timeout=8)
        assert button('USB request canceled.').wait(timeout=5)
        assert 'request' not in prefs()
    finally:
        shell('settings', 'put', 'system', 'user_rotation', '0')

    shell('am', 'force-stop', PKG)
    shell('am', 'start', '-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.LAUNCHER',
          '-n', PKG+'/com.digitaldropkick.pocket.DashboardActivity')
    assert ui(description='Home tab').wait(timeout=28)
    ui.wait_activity('com.digitaldropkick.pocket.CommandActivity', timeout=12)
    assert ui(text='Field surveys').wait(timeout=8)
    ui.jsonrpc.waitForIdle(1500)
    button('Start LoRa + GPS').click(timeout=10); wait_screen()
    assert prefs()['request'] != first
    # Let the real deadline elapse. No new USB grant or empty journal entry may survive it.
    assert ui(textContains='USB wait expired').wait(timeout=130)
    assert button('Start survey').info['enabled'] and 'request' not in prefs()
    assert sql('SELECT count(*) FROM receiver_run') == before
    button('Start survey').click(timeout=8); wait_screen()
    ui.press('back'); assert ui(description='Home tab').wait(timeout=8)
    assert 'request' not in prefs() and sql('SELECT count(*) FROM receiver_run') == before
    print('PASS API 33 · Sweep and Home quick starts, recheck, rotation, background/return, cancellation, elapsed 120 s expiry, retry, and zero empty receiver runs.')


if __name__ == '__main__':
    run()
