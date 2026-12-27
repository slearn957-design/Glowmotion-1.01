#!/usr/bin/env bash
set -eu
# Keep export and UI diagnostics from the same candidate even when one fails.
status=0
bash astra/device-checks.sh || status=1
bash astra/export-test.sh || status=1
adb shell cmd uimode night yes
python3 astra/camera-smoke.py || status=1
adb shell cmd uimode night no
python3 astra/media-smoke.py || status=1
exit "$status"
