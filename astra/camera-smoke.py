"""UI checks on the actual installed signed APK using a fresh project."""
import time,re
from smoke import adb, shell, inspect, tap, editor, pkg, out

def has(nodes, label):
    return any(label.casefold() in (n.get('text','').casefold(), n.get('content-desc','').casefold()) for n in nodes)
def click(nodes,label,name):
    tap(nodes,'^'+re.escape(label)+'$')
    return inspect(name)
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
    keyed=click(move,'+ Key','key-added')
    assert has(keyed,'− Key')
    cam=click(keyed,'Apply','key-saved')
    trim=click(cam,'Trim','camera-trim')
    assert has(trim,'Split')
    cam=click(trim,'Cancel','camera-trim-cancel')
    dup=click(cam,'Duplicate','camera-duplicate')
    assert has(dup,'Camera 2 track')
    none=click(dup,'Delete','camera-deleted')
    assert has(none,'Camera track') and not has(none,'Camera 2 track')
    null=click(none,'Null','null-track')
    assert has(null,'Null track') and has(null,'Layers') and has(null,'Camera track')
    move=click(null,'Move','null-move')
    for axis in ('Timeline','X','Y','Z'):assert has(move,axis)
    null=click(move,'Cancel','null-cancel')
    none=click(null,'Delete','null-deleted')
    assert not has(none,'Null track') and has(none,'Camera track')
    print('Independent tracks, dedicated toolbar, key, trim, duplicate and isolated deletion passed')
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    (out/"camera-crash.log").write_text(logs)
    print(logs[-2500:],flush=True)
    shell("am","force-stop",pkg)
