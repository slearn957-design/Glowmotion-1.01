#!/usr/bin/env bash
set -euo pipefail
export ASTRA_SUITE="${1:?suite required}"
case "$ASTRA_SUITE" in
  effects) bash astra/check-effects.sh ;;
  export) status=0
          bash astra/device-checks.sh || status=1
          bash astra/export-test.sh || status=1
          exit "$status" ;;
  camera) adb shell cmd uimode night yes
          python3 astra/camera-smoke.py ;;
  rows) adb shell cmd uimode night yes
        python3 astra/rows-smoke.py
        if test -f smoke/neutral.mp4; then
            adb shell cmd uimode night no
            ASTRA_PALETTE=light python3 astra/rows-smoke.py
        elif grep -Fxq 'Astra 1.5 / complete' astra/VERIFY; then
            echo 'Missing synthetic video for light timeline test'
            exit 1
        fi ;;
  movie) adb shell cmd uimode night no
         python3 astra/movie-smoke.py
         ASTRA_VIDEO_PIP=1 python3 astra/movie-smoke.py ;;
  selection|media|playback|photo|overlap|reverse|turn|ownership) adb shell cmd uimode night no
                        python3 "astra/$ASTRA_SUITE-smoke.py" ;;
  *) exit 2 ;;
esac
