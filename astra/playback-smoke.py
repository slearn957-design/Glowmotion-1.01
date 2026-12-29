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
        if all(any(label.casefold() in (n.get('text','').casefold(),n.get('content-desc','').casefold())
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
    # The paused test clip may be past halfway on a slow emulator.
    if timestamp(tools)>0:
        tap(tools,'^Previous Point')
        tools=inspect('start-of-shot')
    toolbar(tools, 'Camera', 'right')
    panel=wait_for_panel('video-camera','Move','Delete','Duplicate','Trim')
    tap(panel,'^Move$')
    side=wait_for_panel('camera-move','+ Key','Timeline','Apply')
    def camera_time(nodes):
        value=next(n.get("text") for n in nodes if re.match(r"^\d+\.\d+s",n.get("text","")))
        return float(value.split("s")[0])
    video_bottom=max(int(re.findall(r'\d+',n.get('bounds'))[-1]) for n in panel
                     if n.get("content-desc") in ("Main Video Preview Frame","Fullscreen Toggle Button"))
    dock_top=next(int(re.findall(r'\d+',n.get('bounds'))[1]) for n in side if n.get("text")=="Apply")
    print("Preview bottom and visible dock top",video_bottom,dock_top,flush=True)
    assert dock_top>=video_bottom,"Dock covers the canvas"
    tap(side,r'^\+ Key$')
    side=wait_for_panel('camera-key','− Key','Timeline')
    tap(side,'^Timeline$')
    middle_panel=wait_for_panel('camera-scrub','Timeline','▶','◀')
    middle=camera_time(middle_panel)
    assert abs(middle-3)<.08, "Camera slider missed the midpoint"
    tap(middle_panel,"^▶$")
    forward=wait_for_panel("camera-forward","Timeline")
    assert camera_time(forward)>middle,"Forward button did not move time"
    tap(forward,"^◀$")
    back=wait_for_panel("camera-back","Timeline")
    assert abs(camera_time(back)-middle)<.025,"Back did not restore time"
    tap(back,'^Apply$')
    selected=wait_for_panel('saved-video-camera','Trim','Move')
    tap(selected,'^Trim$')
    cut=wait_for_panel('trim','Start here','End here','Split')
    if camera_time(side)>2.89:
        tap(cut,'^Start seconds$')
        shell('input','keyevent','123',*['67']*8,'7')
        tap(cut,'^Apply$')
        edited=wait_for_panel('extended','Trim','Move')
        tap(edited,'^Trim$')
        cut=wait_for_panel('trim-extended','Start here','End here','Split')
    tap(cut,'^Split$')
    second=wait_for_panel('cut','Camera 2 track','Camera track')
    shell('input','tap',str(int(w*.1)),str(int(h*.32)))
    toolbar(inspect('camera-unselected'),'Null','right')
    grouped=wait_for_panel('group','Move','Layers','Delete')
    tap(grouped,'^Layers$')
    members=wait_for_panel('members','Apply','Cancel')
    tap(members,'^Main 1')
    tap(members,'^Apply$')
    attached=wait_for_panel('attached','Layers','Move')
    tap(attached,'^Move$')
    parent=wait_for_panel('null-move','Timeline','▶','◀')
    tap(parent,'^Timeline$')
    parent=wait_for_panel('parent-seek','Timeline')
    tap(parent,'^▶$')
    forward=wait_for_panel('parent-forward','Timeline')
    assert camera_time(forward)>camera_time(parent)
    tap(forward,'^Apply$')
    shell('input','tap',str(int(w*.1)),str(int(h*.32)))
    toolbar(inspect('null-unselected'),'Null','right')
    grouped=wait_for_panel('null-2','Layers','Move')
    tap(grouped,'^Layers$')
    owners=wait_for_panel('exclusive','Apply','Cancel')
    assert any('Main 1' in n.get('text','') and 'Null' in n.get('text','') and n.get('enabled')=='false' for n in owners)
    tap(owners,'^Cancel$')
    assert shell("pidof",pkg)
    print("Camera cuts, seek, linked video, overlapping Nulls and exclusive ownership passed.",flush=True)
    assert any(n.get('text') in {'49', '50', '51'} for n in boosted), 'Glow slider did not change'
    assert any(n.get("text") and re.fullmatch(r"7\.[0-9]{2}",n.get("text")) and 7.6 <= float(n.get("text")) <= 7.90
               for n in shifted), "Main depth did not change"
    assert timestamp(paused) > timestamp(initial), 'Playhead did not advance on raw 144p'
    print('Raw playhead advanced, Main Move, HDR and Camera with a video opened.', flush=True)
finally:
    logs = adb('logcat', '-d', '-b', 'crash', check=False).decode(errors='replace')
    (out / 'playback-crash.log').write_text(logs)
    print(logs[-2600:])
    shell('am', 'force-stop', pkg)
