#!/usr/bin/env bash
set -euo pipefail
export ASTRA_SUITE="${1:?suite required}"
case "$ASTRA_SUITE" in
  export) bash astra/device-checks.sh && bash astra/export-test.sh ;;
  camera) adb shell cmd uimode night yes
          python3 astra/camera-smoke.py ;;
  media|playback|photo|rows|overlap) adb shell cmd uimode night no
                        python3 "astra/$ASTRA_SUITE-smoke.py" ;;
  *) exit 2 ;;
esac
