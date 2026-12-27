"""Check raw low-resolution playback and capture the same frame with and without HDR."""
import os
import re
import time

os.environ['ASTRA_CAPTURE_DIR'] = 'playback'
from smoke import adb, inspect, load_clip, out, pkg, shell, tap


def timestamp(nodes):
    value = next(n.get('text') for n in nodes if re.fullmatch(r'\d+:\d+\.\d+', n.get('text', '')))
    minutes, seconds = value.split(':')
    return int(minutes) * 60 + float(seconds)


def toolbar(nodes, label, direction):
    w, h = map(int, re.findall(r'\d+', shell('wm', 'size'))[-2:])
    for i in range(5):
        if any(n.get('text') == label for n in nodes):
            tap(nodes, '^' + label + '$')
            return
        left, right, y = str(int(.18*w)), str(int(.86*w)), str(int(.96*h))
        if direction == 'left':
            left, right = right, left
        shell('input', 'swipe', left, y, right, y, '400')
        nodes = inspect('tools-' + label + str(i))
    raise AssertionError('Toolbar item missing: ' + label)


try:
    initial = load_clip('astra/playback-144.mp4', 'Portrait144')
    tap(initial, 'Play Control')
    for i in range(3):
        time.sleep(.48)
        (out / f'playing-{i}.png').write_bytes(adb('exec-out', 'screencap', '-p'))
    tap(initial, 'Play Control')
    paused = inspect('raw-paused')
    print('Raw 144p timestamps:', timestamp(initial), timestamp(paused), flush=True)
    tap(paused, '^Move$')
    move = inspect('main-move')
    assert any(n.get('content-desc') == 'Z Position' for n in move)
    tap(move, '^Discard$')
    time.sleep(1)
    w, h = map(int, re.findall(r'\d+', shell('wm', 'size'))[-2:])
    shell('input', 'tap', str(int(w*.1)), str(int(h*.32)))
    toolbar(inspect('all-tracks'), 'Filter', 'left')
    filters = inspect('no-filter')
    tap(filters, '^DARK$|^ROS. HDR$')
    hdr = inspect('rose-hdr')
    time.sleep(1)
    (out / 'hdr-settled.png').write_bytes(adb('exec-out', 'screencap', '-p'))
    tap(hdr, '^Discard$|^Close$')
    tools = inspect('after-filter')
    toolbar(tools, 'Null Camera', 'right')
    panel = inspect('camera-panel')
    tap(panel, 'XYZ & jump')
    side = inspect('camera-side')
    tap(side, r'^\+ Key$')
    tap(side, '^Camera playhead$')
    tap(side, '^Null$')
    parent = inspect('null')
    tap(parent, '^Jump$')
    tap(parent, '^Side')
    top = inspect('null-top')
    assert any('Jump ✓' in n.get('text', '') for n in top)
    tap(top, '^Cancel$')
    assert timestamp(paused) > timestamp(initial), 'Playhead did not advance on raw 144p'
    print('Raw playhead advanced, Main Move, HDR and Camera with a video opened.', flush=True)
finally:
    logs = adb('logcat', '-d', '-b', 'crash', check=False).decode(errors='replace')
    (out / 'playback-crash.log').write_text(logs)
    print(logs[-2600:])
    shell('am', 'force-stop', pkg)
