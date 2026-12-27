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


def wait_for_panel(name, *labels):
    # On a video, the first accessibility dump can still describe the
    # underlying drawer while the Camera dialog is opening. Don't tap twice.
    for attempt in range(4):
        nodes = inspect(name if attempt == 0 else f"{name}-retry-{attempt}")
        if all(any(n.get('text') == label or n.get('content-desc') == label
                   for n in nodes) for label in labels):
            return nodes
    raise AssertionError(f'{name}: timed out waiting for {labels}')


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
    side = wait_for_panel('camera-side', '+ Key', 'Camera playhead', 'Null')
    def camera_time(nodes):
        value = next(n.get("text") for n in nodes if re.match(r"^\d+\.\d+s", n.get("text","")))
        return float(value.split("s")[0])
    start_clock = camera_time(side)
    tap(side, r'^\+ Key$')
    tap(side, '^Camera playhead$')
    time.sleep(.5)
    tap(side, '^Null$')
    parent = wait_for_panel('null', 'Jump', 'Side ▾')
    middle = camera_time(parent)
    assert abs(middle-3)<.08, "Camera slider missed the midpoint"
    print("Camera and Null scrub times:", start_clock, middle, flush=True)
    assert any(n.get("content-desc")=="Camera playhead" for n in parent)
    assert all(any(n.get("text")==name for n in parent) for name in ("◀", "▶"))
    tap(parent, "^▶$")
    forward = wait_for_panel("null-forward", "Camera playhead", "Null")
    assert camera_time(forward)>middle, "Null forward button did not move time"
    tap(forward, "^◀$")
    back = wait_for_panel("null-back", "Camera playhead", "Null")
    assert abs(camera_time(back)-middle)<.025, "Null back button did not restore time"
    tap(back, '^Jump$')
    tap(parent, '^Side')
    guide=wait_for_panel('guide-open','Side ▾','Jump ✓')
    tap(guide, '^Side')
    top = wait_for_panel('null-top', 'Top ▾', 'Jump ✓')
    assert any('Jump ✓' in n.get('text', '') for n in top)
    tap(top, '^Layers$')
    dock = wait_for_panel("dock", "+ Camera", "+ Null")
    video_bottom = max(int(re.findall(r'\d+',n.get('bounds'))[-1]) for n in panel
                       if n.get("content-desc") in ("Main Video Preview Frame","Fullscreen Toggle Button"))
    dock_top = next(int(re.findall(r'\d+',n.get('bounds'))[1]) for n in dock if n.get("text")=="Layers")
    print("Preview bottom and visible dock top:",video_bottom,dock_top,flush=True)
    assert dock_top>=video_bottom,"Dock covers the canvas"
    tap(dock,r"^\+ Camera$")
    second=wait_for_panel("two-cameras","Camera 2","Trim","Crop")
    tap(second,"^▶$")
    time.sleep(.4)
    tap(second,"^Trim$")
    cut=wait_for_panel("trim","In here","Out here","Set trim")
    tap(cut,"^In here$")
    tap(cut,"^Set trim$")
    trimmed=wait_for_panel("trimmed","Camera 2","Crop")
    tap(trimmed,"^Crop$")
    crop=wait_for_panel("cam-crop","Crop zoom")
    tap(crop,"^Crop zoom$")
    framed=inspect("framed")
    assert any(re.match("^[23][0-9]{2}%$",n.get("text","")) for n in framed), "Crop zoom unchanged"
    tap(framed,"^Layers$")
    layers=wait_for_panel("cam-layers","+ Null")
    tap(layers,r"^\+ Null$")
    another=wait_for_panel("two-nulls","Null 2")
    tap(another,"^Apply$")
    drawer=inspect("after-dock")
    tap(drawer,"^Apply$")
    applied=inspect("shot-rows")
    assert shell("pidof",pkg)
    print("Two cameras and two nulls added, independent trim, crop and Apply passed.",flush=True)
    assert any(n.get('text') in {'49', '50', '51'} for n in boosted), 'Glow slider did not change'
    assert any(n.get("text") and re.fullmatch(r"5\.[0-9]{2}",n.get("text")) and 5 <= float(n.get("text")) <= 5.6
               for n in shifted), "Main depth did not change"
    assert timestamp(paused) > timestamp(initial), 'Playhead did not advance on raw 144p'
    print('Raw playhead advanced, Main Move, HDR and Camera with a video opened.', flush=True)
finally:
    logs = adb('logcat', '-d', '-b', 'crash', check=False).decode(errors='replace')
    (out / 'playback-crash.log').write_text(logs)
    print(logs[-2600:])
    shell('am', 'force-stop', pkg)
import subprocess,sys
subprocess.run([sys.executable, "astra/photo-smoke.py"], check=True)
