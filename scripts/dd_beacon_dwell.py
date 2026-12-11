#!/data/data/com.termux/files/usr/bin/python
"""Operator-selected beacon dwell plan and a cancellable, timed tcpdump dwell."""
import os
from pathlib import Path
import re
import selectors
import shlex
import shutil
import signal
import subprocess
import sys
import time

sys.dont_write_bytecode = True
from dd_beacon import publish

FREQUENCIES = (2412, 2427, 2437, 2462, 5180, 5200, 5220, 5240, 5745, 5765, 5785, 5805)
MAX_DWELL = 900
MAX_LISTENING = 7200


def enough_storage(folder):
    return shutil.disk_usage(folder).free >= 128 * 1024 * 1024


def parse_plan(profile):
    fields = profile.split('-')
    if len(fields) != len(FREQUENCIES) + 1 or fields[0] != 'custom':
        raise ValueError('Select times for the twelve supported beacon channels.')
    plan = {}
    for frequency, value in zip(FREQUENCIES, fields[1:]):
        if not re.fullmatch(r'0|[1-9][0-9]{0,2}', value):
            raise ValueError('Channel times must be whole seconds.')
        seconds = int(value)
        if seconds and not 5 <= seconds <= MAX_DWELL:
            raise ValueError('Choose 5–900 seconds per selected channel, or zero to skip.')
        if seconds:
            plan[frequency] = seconds
    if not 0 < sum(plan.values()) <= MAX_LISTENING:
        raise ValueError('Select at least one channel and at most 120 minutes of listening.')
    return plan


def deadline(plan):
    # Allow for mode entry, tuning, bounded radio queries and inter-channel receipts.
    return max(300, sum(plan.values()) + 120 + 15 * len(plan))


# EOF arrives when the controller closes its pipe or dies. The outer timeout also stops
# an orphaned privileged capture if the reader or the control channel is damaged.
CAPTURE = """
exec 3<&0
"$1" -i wlan0 -nn -s 65535 -U -w - 'type mgt subtype beacon' </dev/null 3<&- &
cap=$!
(
    IFS= read -r stop <&3
    kill -INT "$cap" 2>/dev/null || exit
    sleep 2
    kill -TERM "$cap" 2>/dev/null || exit
    sleep 1
    kill -KILL "$cap" 2>/dev/null
) >/dev/null 2>&1 &
watch=$!
wait "$cap"; code=$?
kill "$watch" 2>/dev/null
wait "$watch" 2>/dev/null
exit "$code"
"""


def listen(folder, frequency, seconds, stop_file=None):
    if frequency not in FREQUENCIES or not 5 <= seconds <= MAX_DWELL:
        raise ValueError('Invalid beacon dwell')
    interrupted = False

    def stop(*_):
        nonlocal interrupted
        interrupted = True

    for sig in (signal.SIGTERM, signal.SIGHUP, signal.SIGINT):
        signal.signal(sig, stop)
    target = folder / f'{frequency}.dwell.json'
    requested = {'frequency_mhz': frequency, 'requested_seconds': seconds}
    start = time.monotonic()
    began = end = None
    state = 'capture_failed'
    ready = b''
    began_utc = None
    cmd = [shutil.which('timeout'), '-k', '2', str(seconds + 15), '/system/bin/sh', '-c',
           CAPTURE, 'pocket-beacons', shutil.which('tcpdump')]
    cancel = Path(stop_file) if stop_file else None
    owner = int(os.environ.get('DD_DWELL_OWNER', os.getppid()))
    next_space_check = start
    if os.getppid() != owner:
        return 130
    # Capture bytes enter the private on-disk decoder queue before any interpretation.
    with (folder / f'{frequency}.log').open('xb') as log, (folder / f'{frequency}.beacons.pcap').open('xb') as raw:
        with subprocess.Popen(['su', '-c', shlex.join(cmd)], stdin=subprocess.PIPE,
                              stdout=raw, stderr=subprocess.PIPE) as proc:
            try:
                with selectors.DefaultSelector() as reader:
                    reader.register(proc.stderr, selectors.EVENT_READ)
                    while True:
                        now = time.monotonic()
                        if interrupted or os.getppid() != owner or (cancel and cancel.is_file()):
                            state = 'cancelled'
                            break
                        if now >= next_space_check:
                            if not enough_storage(folder):
                                state = 'low_storage'
                                break
                            next_space_check = now + 2
                        if proc.poll() is not None:
                            break
                        if began is not None and now - began >= seconds:
                            state = 'complete'
                            break
                        if began is None and now - start >= 9:
                            break
                        for _ in reader.select(.2):
                            data = os.read(proc.stderr.fileno(), 4096)
                            if not data:
                                reader.unregister(proc.stderr)
                                continue
                            if began is None:
                                ready = (ready + data)[-8192:]
                                if b'listening on wlan0' in ready:
                                    began = time.monotonic()
                                    began_utc = round(time.time()*1000)
                                    publish(target, dict(requested, state='listening',
                                                         started_ms=began_utc))
            finally:
                end = time.monotonic()
                proc.stdin.close()
                # Termux root capture exits on control-pipe EOF. Its own timeout remains
                # authoritative if tcpdump stalls. Do not release the radio lock early.
                diagnostics = proc.stderr.read()
                rc = proc.wait()
                # Kernel drop totals are also consumed by the existing streaming reader.
                for line in diagnostics.splitlines():
                    if re.fullmatch(rb'[0-9]+ packets? dropped by kernel', line):
                        log.write(line + b'\n')
                if rc and state == 'complete':
                    state = 'capture_failed'
                duration = max(0, round(1000 * (end - began))) if began is not None else 0
                result = dict(requested, state=state, listening_ms=duration)
                if began_utc is not None:
                    result['started_ms'] = began_utc
                publish(target, result)
    return 0 if state == 'complete' else 130 if state == 'cancelled' else 1


if __name__ == '__main__':
    try:
        if len(sys.argv) == 3 and sys.argv[1] == 'plan':
            selected = parse_plan(sys.argv[2])
            print(deadline(selected))
            for freq, duration in selected.items():
                print(freq, duration)
        elif len(sys.argv) == 5 and sys.argv[1] == 'listen':
            sys.exit(listen(Path(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4]),
                            os.environ.get('DD_HOLD_STOP')))
        else:
            sys.exit(2)
    except (OSError, ValueError) as exc:
        sys.exit(str(exc))
