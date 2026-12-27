"""Open the screenshot-style camera dock strictly below the canvas and verify separate Camera/Null controls (zero Crop)."""
import time
from smoke import adb, shell, inspect, tap, editor, pkg, out

try:
    tap(editor, "^Null Camera$")
    panel = inspect("camera")
    tap(panel, "Move Cam")
    time.sleep(1)
    dock = inspect("camera-dock")
    for label in ("+ Cam", "+ Null", "Split", "Trim", "Delete", "Cancel", "Apply"):
        assert any(n.get("text") == label for n in dock), f"Missing control: {label}"
    assert not any(n.get("text") == "Crop" for n in dock), "Unexpected Crop button on Camera/Null dock"
    for axis in ("X", "Y", "Z", "Roll", "Yaw"):
        assert any(n.get("content-desc") == axis for n in dock), f"Missing slider: {axis}"
    tap(dock, "^Null$")
    time.sleep(0.5)
    null_dock = inspect("null-dock")
    assert any(n.get("content-desc") == "Yaw" for n in null_dock)
    tap(null_dock, "^Cancel$")
    print("Build 41 camera dock, separate +Cam/+Null/Split/Trim/Delete, zero Crop, and all 5 sliders passed", flush=True)
finally:
    logs = adb("logcat", "-d", "-b", "crash", check=False).decode(errors="replace")
    print(logs[-2600:])
    (out / "camera-crash.log").write_text(logs)
    shell("am", "force-stop", pkg)
