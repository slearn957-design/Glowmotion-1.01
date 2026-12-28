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
    assert not has(move,'Crop') and not has(move,'Roll')
    cam=both_directions(click(move,'Cancel','first-close'),'camera')
    trim=click(cam,'Trim','camera-trim')
    assert has(trim,'Split')
    cam=click(trim,'Cancel','camera-trim-cancel')
    dup=click(cam,'Duplicate','camera-duplicate')
    assert has(dup,'Camera 2 track')
    none=click(dup,'Delete','camera-deleted')
    assert has(none,'Camera track') and not has(none,'Camera 2 track')
    for attempt in range(3):
        shell('input','swipe','85','1825','1020','1825','455')
        none=inspect('rewound-'+str(attempt))
        if has(none,'00:00.00'): break
    if not has(none,'00:00.00'):
        # On a device where the ruler consumes drags, snap via the shot.
        shell('input','tap','280','1902')
        cam=inspect('rewind-strip')
        move=click(cam,'Move','rewind-move')
        shell('input','tap','22','1762')
        cam=click(inspect('rewind-start'),'Apply','rewind-apply')
        shell('input','tap','215','460')
        none=inspect('rewind-clear')
    assert has(none,'00:00.00')
    null=click(none,'Null','null-track')
    assert has(null,'Null track') and has(null,'Layers') and has(null,'Camera track')
    move=click(null,'Move','null-move')
    for axis in ('Timeline','X','Y','Z'):assert has(move,axis)
    null=click(move,'Cancel','null-cancel')
    null=both_directions(null,'null')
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
