#!/usr/bin/env bash
set -eu
tmp=$(mktemp -d)
javac --release 11 -d "$tmp" astra/DeviceChecks.java
"$ANDROID_HOME/build-tools/36.0.0/d8" --min-api 35 --output "$tmp/checks.jar" "$tmp/DeviceChecks.class"
adb push "$tmp/checks.jar" /data/local/tmp/checks.jar
adb push 'out/Glowmotion Astra 1.3.apk' /data/local/tmp/astra.apk
adb shell chmod 444 /data/local/tmp/checks.jar /data/local/tmp/astra.apk
adb shell 'CLASSPATH=/data/local/tmp/checks.jar:/data/local/tmp/astra.apk app_process / DeviceChecks'
