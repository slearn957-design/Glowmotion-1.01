"""Check navigation and editing controls in the actual installed camera panel."""
import re
from smoke import adb, shell, inspect, tap, editor, pkg, out

try:
    tap(editor, "^Null Camera$")
    panel = inspect("camera")
    tap(panel, "XYZ & jump")
    guide = inspect("side")
    tap(guide, "^Null$")
    parent = inspect("camera-null")
    assert any(n.get("content-desc") == "Yaw" for n in parent)
    tap(parent, "^Cancel$")
    print("Camera and Null panel opened and cancelled without crashing.", flush=True)
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    print(logs[-2600:])
    (out/"camera-crash.log").write_text(logs)

# The media suite starts from the home screen in a fresh activity.
shell("am", "force-stop", pkg)
