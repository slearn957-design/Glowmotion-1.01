#!/usr/bin/env bash
# Disposable API 35 emulator only. Keep all synthetic captures in the ephemeral runner.
set -euo pipefail
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
api="$ANDROID_HOME/platforms/android-36/android.jar"
javac --release 11 -cp "$api" -d "$tmp" astra/{ExportProbe,DeviceChecks,EffectsProbe}.java
"$ANDROID_HOME/build-tools/36.0.0/d8" --min-api 35 --lib "$api" --output "$tmp/effects.jar" "$tmp"/*.class
adb push "$tmp/effects.jar" /data/local/tmp/effects.jar
adb push 'out/Glowmotion Astra 1.5.apk' /data/local/tmp/astra.apk
adb shell chmod 444 /data/local/tmp/effects.jar /data/local/tmp/astra.apk
mkdir -p smoke/effects
rc=0
adb shell 'CLASSPATH=/data/local/tmp/effects.jar:/data/local/tmp/astra.apk app_process / EffectsProbe' || rc=1
adb pull /data/local/tmp/glowtest/. smoke/effects/ || rc=1
if ! command -v ffmpeg >/dev/null; then
    python3 -m pip install --only-binary=:all: --no-deps imageio-ffmpeg==0.6.0
fi
python3 astra/verify-effects.py || rc=1
adb shell cmd uimode night no
ASTRA_SUITE=effects python3 -u astra/shake-smoke.py || rc=1
python3 astra/controls-evidence.py || rc=1
if [[ "${1:-all}" != controls ]]; then
    ASTRA_SUITE=effects python3 -u astra/effects-smoke.py || rc=1
fi
exit "$rc"
