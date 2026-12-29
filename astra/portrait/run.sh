#!/usr/bin/env bash
set -euo pipefail
adb install -t out/qa-target.apk
adb install -t out/qa-test.apk
adb shell cmd uimode night yes
adb logcat -c
adb shell am instrument -w com.example.portraitcheck/.PortraitCheck | tee out/check.log
if ! grep -q 'PORTRAIT_PASS' out/check.log; then
  adb logcat -d | grep -E 'PortraitCheck|AndroidRuntime|Media3VideoExporter|Astra:|Exception|FATAL' | tail -70 || true
  exit 1
fi
adb pull /sdcard/Android/data/com.aistudio.glowmation.astra8/files/portrait.mp4 out/portrait.mp4
# Keep the temporary review export private.
openssl cms -encrypt -binary -aes-256-cbc -in out/portrait.mp4 -outform DER -out result.cms astra/portrait/review.crt
