"""Check navigation and editing controls in the actual installed camera panel."""
import re
from smoke import adb, shell, inspect, tap, editor, pkg, out

try:
    tap(editor, "^Null Camera$")
    panel = inspect("camera")
    tap(panel, "XYZ & jump")
    guide = inspect("side")
    tap(guide, "^Side")
    top = inspect("top")
    assert any("Top" in n.get("text", "") for n in top)
    tap(top, "^Null$")
    parent = inspect("parent")
    z = next(n for n in parent if n.get("content-desc") == "Z")
    x,y,r,b = map(int, re.findall(r'\d+', z.get("bounds")))
    shell("input","swipe",str((x+r)//2),str((y+b)//2),str(x+int(.58*(r-x))),str((y+b)//2),"350")
    moved=inspect("depth")
    assert any(re.search(r"^Z\s+-?[1-9]",n.get("text","")) for n in moved)
    tap(moved,"^Jump$")
    jump=inspect("jump")
    assert any("Jump ✓" in n.get("text","") for n in jump)
    tap(jump,"^Apply$")
    tap(inspect("camera-applied"),"XYZ & jump")
    tap(inspect("reopen"),"^Null$")
    keys=inspect("saved")
    assert any("Jump ✓" in n.get("text","") for n in keys)
    assert any(re.search(r"^Z\s+-?[1-9]",n.get("text","")) for n in keys)
    print("Camera and Null panel, side/top switch, depth, jump, apply and reopen passed.")
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    print(logs[-2600:])
    (out/"camera-crash.log").write_text(logs)
