#!/usr/bin/env bash
set -euo pipefail
export ASTRA_SUITE="${1:?suite required}"
case "$ASTRA_SUITE" in
  export) status=0
          bash astra/device-checks.sh || status=1
          bash astra/export-test.sh || status=1
          exit "$status" ;;
  camera) adb shell cmd uimode night yes
          python3 astra/camera-smoke.py ;;
  rows) adb shell cmd uimode night yes
        python3 astra/rows-smoke.py ;;
  media|playback|photo|overlap|reverse|movie|ownership) adb shell cmd uimode night no
                        python3 "astra/$ASTRA_SUITE-smoke.py" ;;
  *) exit 2 ;;
esac
