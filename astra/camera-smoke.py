"""Open the camera dock and check the independent axis and guide controls."""
import time
from smoke import adb, shell, inspect, tap, editor, pkg, out
try:
    tap(editor,"^Null Camera$")
    panel=inspect("camera")
    tap(panel,"XYZ & jump")
    time.sleep(1)
    tracks=inspect("side")
    for button in ("+ Camera","+ Null","Trim","Crop","Camera","Null"):
        assert any(n.get("text")==button for n in tracks),button
    tap(tracks,"^Null$")
    tap(tracks,"^Move$")
    move=inspect("camera-null")
    tap(move,"^Yaw$")
    yaw=inspect("null-yaw")
    assert any(n.get("content-desc")=="Yaw" for n in yaw)
    tap(yaw,"^Cancel$")
    print("Camera dock, separate add options and Null yaw passed",flush=True)
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    print(logs[-2600:])
    (out/"camera-crash.log").write_text(logs)
    shell("am","force-stop",pkg)
