"""Check raw low-resolution playback and capture the same frame with and without HDR."""
import os
import re
import time

os.environ['ASTRA_CAPTURE_DIR'] = 'playback'
from smoke import adb, depth_slider, inspect, load_clip, out, pkg, shell, tap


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
        # Short drags avoid flinging straight past Filter and Adjustment.
        left, right, y = str(int(.29*w)), str(int(.73*w)), str(int(.96*h))
        if direction == 'left':
            left, right = right, left
        shell('input', 'swipe', left, y, right, y, '590')
        nodes = inspect('tools-' + label + str(i))
    raise AssertionError('Toolbar item missing: ' + label)


try:
    initial = load_clip('astra/playback-144.mp4', 'Portrait144')
    tap(initial, 'Play Control')
    for i in range(2):
        time.sleep(.32)
        (out / f'playing-{i}.png').write_bytes(adb('exec-out', 'screencap', '-p'))
    tap(initial, 'Play Control')
    paused = inspect('raw-paused')
    print('Raw 144p timestamps:', timestamp(initial), timestamp(paused), flush=True)
    tap(paused, '^Move$')
    move = inspect('main-move')
    tap(depth_slider(move), '^Z Position$')
    shifted = inspect('main-depth')
    tap(shifted, '^Discard$')
    time.sleep(1)
    w, h = map(int, re.findall(r'\d+', shell('wm', 'size'))[-2:])
    shell('input', 'tap', str(int(w*.1)), str(int(h*.32)))
    toolbar(inspect('all-tracks'), 'Adjustment', 'left')
    adjustments = inspect('adjustments')
    tap(adjustments, '^Glow$')
    glow = inspect('glow-before')
    # ThinSlider is a custom Compose control. Use its reset icon and hint
    # to locate the rail between the two on different screen densities.
    reset = next(n for n in glow if n.get('content-desc') == 'Reset Glow')
    hint = next(n for n in glow if 'highlight bloom' in n.get('text', '').lower())
    reset_bottom = int(re.findall(r'\d+', reset.get('bounds'))[-1])
    hint_top = int(re.findall(r'\d+', hint.get('bounds'))[1])
    shell('input', 'tap', str(w//2), str((reset_bottom + hint_top)//2))
    time.sleep(1.2)
    boosted = inspect('glow-after')
    tap(boosted, '^Reset Glow$')
    time.sleep(.45)
    tap(boosted, '^HDR$')
    time.sleep(1.2)
    preset = inspect('adjustment-hdr')
    tap(preset, '^Discard Adjustments$')
    time.sleep(1)
    shell('input', 'tap', str(int(w*.1)), str(int(h*.32)))
    toolbar(inspect('after-adjustment'), 'Filter', 'left')
    filters = inspect('no-filter')
    tap(filters, '^DARK$|^ROS. HDR$')
    hdr = inspect('rose-hdr')
    time.sleep(1)
    (out / 'hdr-settled.png').write_bytes(adb('exec-out', 'screencap', '-p'))
    tap(hdr, '^Apply$')
    applied = inspect('after-filter')
    if not any(n.get('content-desc') == 'Play Control' for n in applied):
        tap(applied, '^Apply$')
        inspect('applied')
    shell('input', 'tap', str(int(w*.1)), str(int(h*.32)))
    tools = inspect('unselected')
    toolbar(tools, 'Null Camera', 'right')
    panel = inspect('camera-panel')
    tap(panel, 'XYZ & jump')
    side = inspect('camera-side')
    tap(side, r'^\+ Key$')
    tap(side, '^Camera playhead$')
    time.sleep(.5)
    tap(side, '^Null$')
    parent = inspect('null')
    tap(parent, '^Jump$')
    tap(parent, '^Side')
    top = inspect('null-top')
    assert any('Jump ✓' in n.get('text', '') for n in top)
    tap(top, '^Cancel$')
    assert any(n.get('text') in {'49', '50', '51'} for n in boosted), 'Glow slider did not change'
    assert any(n.get("text") and n.get("text").isdigit() and 950 <= int(n.get("text")) <= 1150
               for n in shifted), "Main depth did not change"
    assert timestamp(paused) > timestamp(initial), 'Playhead did not advance on raw 144p'
    print('Raw playhead advanced, Main Move, HDR and Camera with a video opened.', flush=True)
finally:
    logs = adb('logcat', '-d', '-b', 'crash', check=False).decode(errors='replace')
    (out / 'playback-crash.log').write_text(logs)
    print(logs[-2600:])
    shell('am', 'force-stop', pkg)
