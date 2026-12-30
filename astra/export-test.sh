#!/usr/bin/env bash
set -euo pipefail
tmp=$(mktemp -d)
api=$(find "$ANDROID_HOME/platforms" -name android.jar | sort -V | tail -1)
javac --release 11 -cp "$api" -d "$tmp" astra/ExportProbe.java
"$ANDROID_HOME/build-tools/36.0.0/d8" --min-api 35 --lib "$api" --output "$tmp/probe.jar" "$tmp"/*.class
adb push "$tmp/probe.jar" /data/local/tmp/probe.jar
adb shell chmod 444 /data/local/tmp/probe.jar
mkdir -p smoke
adb logcat -c
rc=0
adb shell 'CLASSPATH=/data/local/tmp/probe.jar:/data/local/tmp/astra.apk app_process / ExportProbe' || rc=$?
adb pull /data/local/tmp/glowtest/timing.mp4 smoke/ || true
adb pull /data/local/tmp/glowtest/planes.mp4 smoke/ || true
for clip in cross reverse grade cut-grades sliced default-view neutral film directions group video-main video-pip owners; do
    adb pull "/data/local/tmp/glowtest/$clip.mp4" smoke/ || true
done
adb pull /data/local/tmp/glowtest/tints.txt smoke/ || true
adb logcat -d > "$tmp/log"
if [ "$rc" -ne 0 ]; then
    grep -E 'Media3VideoExporter|Astra|Exception|FATAL' "$tmp/log" | tail -32 || true
    exit "$rc"
fi
test -s smoke/timing.mp4
if ! command -v ffmpeg >/dev/null; then
    python3 -m pip install --only-binary=:all: --no-deps imageio-ffmpeg==0.6.0
fi
python3 astra/verify-export.py
