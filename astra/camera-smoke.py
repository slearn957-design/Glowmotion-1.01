"""UI checks on the actual installed signed APK using a fresh project."""
import time,re
from smoke import adb, shell, inspect, tap, editor, pkg, out

from key_ui import diamond, quick

def has(nodes, label):
    return any(label.casefold() in (n.get('text','').casefold(), n.get('content-desc','').casefold()) for n in nodes)
def click(nodes,label,name):
    tap(nodes,'^'+re.escape(label)+'$')
    return inspect(name)
def both_directions(nodes,prefix):
    diamond(nodes,False)
    move=click(nodes,'Move',prefix+'-move')
    assert has(move,'+ Key')
    keyed=click(move,'+ Key',prefix+'-key-added')
    assert has(keyed,'− Key')
    away=click(keyed,'▶',prefix+'-next-frame')
    assert has(away,'+ Key')
    assert has(away,'0.017s')
    second=click(away,'▶',prefix+'-two-frames')
    assert has(second,'0.033s'),'Rounding each 60 fps step accumulates a millisecond error'
    away=click(second,'◀',prefix+'-reverse-frame')
    assert has(away,'0.017s') and has(away,'+ Key')
    away=click(away,'Apply',prefix+'-away')
    diamond(away,False)
    move=click(away,'Move',prefix+'-reopen')
    keyed=click(move,'◀',prefix+'-back')
    assert has(keyed,'− Key')
    keyed=click(keyed,'Apply',prefix+'-key-saved')
    removed=quick(keyed,True,prefix+'-canvas-removed')
    restored=click(removed,'Undo',prefix+'-undo')
    diamond(restored,True)
    removed=click(restored,'Redo',prefix+'-redo')
    added=quick(removed,False,prefix+'-canvas-added')
    move=click(added,'Move',prefix+'-from-canvas')
    assert has(move,'− Key')
    cleared=click(move,'− Key',prefix+'-move-removed')
    assert has(cleared,'+ Key')
    cleared=click(cleared,'Apply',prefix+'-cleared')
    diamond(cleared,False)
    saved=click(cleared,'Undo',prefix+'-undo-move')
    diamond(saved,True)
    print(prefix,'both directions, signs, seeking and history passed',flush=True)
    return saved
try:
    assert has(editor,'Camera') and has(editor,'Null') and not has(editor,'Null Camera')
    cam=click(editor,'Camera','first-camera')
    for label in ('Trim','Duplicate','Move','Delete','Camera track'):
        assert has(cam,label),label
    assert not has(cam,'Null track') and not has(cam,'Layers')
    move=click(cam,'Move','camera-move')
    for label in ('+ Key','Timeline','X','Y','Z','Cancel','Apply'):
        assert has(move,label),label
    assert has(move,'Position') and not has(move,'Crop')
    # A lateral scrub edits a real camera key. Undo must restore a clean
    # timeline, including the canvas indicator and the reset lens.
    lens=click(move,'Lens','lens')
    dial=next(n for n in lens if n.get("content-desc")=="Zoom")
    x,y,r,b=map(int,re.findall(r'\d+',dial.get('bounds')))
    assert any(n.get('text','').endswith('1.000×') for n in lens)
    shell('input','swipe',str(x+(r-x)//3),str((y+b)//2),str(x+(r-x)//2),str((y+b)//2),'600')
    zoomed=inspect('scrub-lens')
    assert has(zoomed,'− Key')
    scale=next(n.get('text') for n in zoomed if n.get('text','').startswith('Zoom '))
    assert '1.000×' not in scale
    applied=click(zoomed,'Apply','lens-applied')
    diamond(applied,True)
    moved=click(applied,'Move','check-lens')
    assert has(click(moved,'Lens','lens-value'),scale)
    reopened=inspect('lens-saved')
    unchanged=click(reopened,'Cancel','close-lens')
    restored=click(unchanged,'Undo','undo-lens')
    diamond(restored,False)
    print('Camera lens dial, save, reselect and undo passed',flush=True)
    # A camera looking to its right travels along world X. Orbit and pivot
    # are distinct controls. Cancel must drop all of these draft changes.
    moved=click(restored,'Move','move-again')
    turned=click(moved,'Turn','rotation-controls')
    tap(turned,'^Yaw +0°$')
    prompt=inspect('yaw-number')
    field=next(n for n in prompt if "EditText" in n.get("class",""))
    tap([field],'.+')
    shell('input','keyevent','123','67','67','67','67')
    shell('input','text','90')
    turned=click(inspect('yaw-input'),'Apply','yaw-confirm')
    assert any(re.fullmatch('Yaw +90°',n.get('text','')) for n in turned)
    travel=click(turned,'Travel','local-controls')
    forward=click(travel,'Forward','forward-step')
    position=click(forward,'Move','position-readback')
    assert any(re.fullmatch('X +50',n.get('text','')) for n in position)
    assert any(re.fullmatch('Z +-5[.]00',n.get('text','')) for n in position)
    orbit=click(position,'Orbit','orbit-controls')
    assert has(orbit,'Orbit pan') and has(orbit,'Orbit tilt')
    pivot=click(orbit,'Pivot','pivot-controls')
    assert all(has(pivot,'Pivot '+axis) for axis in 'XYZ')
    restored=click(pivot,'Cancel','cancel-axes')
    diamond(restored,False)
    views=click(restored,'View','view-list')
    assert all(has(views,v) for v in ['Front','Back','Top','Bottom','Left','Right','Active Camera'])
    free=click(views,'Free 3D','free-inspection')
    assert has(free,'Yaw') and has(free,'Pitch')
    restored=click(free,'Cancel','free-cancel')
    print('Yaw 90, forward along X, orbit, pivot and cancelling the inspector passed',flush=True)
    cam=both_directions(restored,'camera')
    trim=click(cam,'Trim','camera-trim')
    assert has(trim,'Split')
    cam=click(trim,'Cancel','camera-trim-cancel')
    dup=click(cam,'Duplicate','camera-duplicate')
    assert has(dup,'Camera 2 track')
    none=click(dup,'Delete','camera-deleted')
    assert has(none,'Camera track') and not has(none,'Camera 2 track')
    if not has(none,'00:00.00'):
        # Use the actual remaining shot and its own time slider. Screen
        # coordinates from the old timeline can hit the unselected gutter.
        cam=click(none,'Camera track','rewind-strip')
        move=click(cam,'Move','rewind-move')
        bar=next(n for n in move if n.get('content-desc')=='Timeline')
        l,t,r,b=map(int,re.findall(r'\d+',bar.get('bounds')))
        shell('input','tap',str(l+1),str((t+b)//2))
        first=inspect('rewind-start')
        assert has(first,'0.000s')
        none=click(first,'Apply','rewind-apply')
    assert has(none,'00:00.00')
    # On an empty project the preview is an Add Media button, not a
    # deselection target. Add the Null through its named action instead.
    if not has(none,'Null'):
        assert has(none,'Camera track') and has(none,'Move')
        sheet=click(none,'Add Media','rewind-sheet')
        none=click(sheet,'3D layers','rewind-actions')
        assert has(none,'Camera') and has(none,'Null')
    null=click(none,'Null','null-track')
    assert has(null,'Null track') and has(null,'Layers') and has(null,'Camera track')
    move=click(null,'Move','null-move')
    for axis in ('Timeline','X','Y','Z'):assert has(move,axis)
    null=click(move,'Cancel','null-cancel')
    null=both_directions(null,'null')
    # Reproduce the closely spaced seek case using saved millisecond times.
    move=click(null,'Move','null-nav-move')
    rotation=click(move,'Position','null-rotation')
    for axis in ('Pitch','Yaw','Roll'):
        assert has(rotation,axis),axis
    move=click(rotation,'Rotation','null-position')

    def precise_seek(nodes, current, target, name):
        dialog=click(nodes,current,name+'-dialog')
        tap(dialog,'^'+re.escape(current.removesuffix('s'))+'$')
        shell('input','keyevent','123')
        for _ in range(len(current)-1):
            shell('input','keyevent','67')
        shell('input','text',target)
        tap(inspect(name+'-value'),'^Seek$')
        return inspect(name)

    move=precise_seek(move,'0.000s','0.171','null-nav-save-time')
    assert has(move,'+ Key')
    move=click(move,'+ Key','null-nav-second-key')
    move=precise_seek(move,'0.171s','0.160','null-nav-between')
    null=click(move,'Apply','null-nav-commit')
    diamond(null,False)
    tap(null,'^Next Point / Keyframe')
    null=inspect('null-nav-later')
    assert has(null,'00:00.17')
    diamond(null,True)
    null=quick(null,True,'null-nav-later-removed')
    tap(null,'^Previous Point / Keyframe')
    null=inspect('null-nav-back-to-start')
    assert has(null,'00:00.00')
    diamond(null,True)

    # Both strips now have a key at 0. Remove only Null and verify Camera.
    null=quick(null,True,'null-only-removed')
    cam=click(null,'Camera track','camera-reselected')
    assert not has(cam,'Layers') and has(cam,'Null track')
    diamond(cam,True)
    null=click(cam,'Null track','null-reselected')
    assert has(null,'Layers')
    diamond(null,False)
    none=click(null,'Delete','null-deleted')
    assert not has(none,'Null track') and has(none,'Camera track')
    print('Independent tracks, dedicated toolbar, key, trim, duplicate and isolated deletion passed')
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    (out/"camera-crash.log").write_text(logs)
    print(logs[-2500:],flush=True)
    shell("am","force-stop",pkg)
