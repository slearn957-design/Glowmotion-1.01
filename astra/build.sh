#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:=$ANDROID_SDK_ROOT}"
bt="$ANDROID_HOME/build-tools/36.0.0"
android="$ANDROID_HOME/platforms/android-36/android.jar"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -p out "$tmp"/{compiled,java,tests}
out="$PWD/out/Glowmotion Astra 1.4.apk"
src="app/src/main/java/com/example/astra"
download() {
    if [[ -n "${ASTRA_CACHE:-}" && -f "$ASTRA_CACHE/$1" ]]; then
        cp "$ASTRA_CACHE/$1" "$tmp/$1"
    else
        curl --fail --silent --show-error --location --retry 3 "$2" --output "$tmp/$1"
    fi
    echo "$3  $tmp/$1" | sha256sum --check
}
# The gm-1.0 release may be unavailable. Only fall back on a failed
# download. A bad digest must fail the build, even when a fallback exists.
source_apk="$tmp/first.apk"
if [[ -n "${ASTRA_CACHE:-}" && -f "$ASTRA_CACHE/first.apk" ]]; then
    cp "$ASTRA_CACHE/first.apk" "$source_apk"
elif [[ -n "${ASTRA_CACHE:-}" && -f "$ASTRA_CACHE/astra-1.3.apk" ]] ||
     ! curl --fail --silent --show-error --location --retry 3 \
       'https://github.com/slearn957-design/Glowmotion-1.01/releases/download/gm-1.0/gm-1.0.29-arm64.apk' --output "$source_apk"; then
    echo "Using the pinned Astra 1.3 release to recover the editor sources"
    download astra-1.3.apk 'https://github.com/slearn957-design/Glowmotion-1.01/releases/download/astra-1.3/Glowmotion.Astra.1.3.apk' 771ce0e557bccc3029b1bca80e9e3a809c93bc67a42c510c1e753d2599be4ec4
    source_apk="$tmp/astra-1.3.apk"
fi
download apktool.jar 'https://github.com/iBotPeaches/Apktool/releases/download/v2.12.1/apktool_2.12.1.jar' 66cf4524a4a45a7f56567d08b2c9b6ec237bcdd78cee69fd4a59c8a0243aeafa
download kotlin.jar 'https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/2.2.21/kotlin-stdlib-2.2.21.jar' 6558a3d233da56a20934b32159f9db5f86ed5816ef098f78a2c223dc6abb79dd
download ffmpeg.aar 'https://repo.maven.apache.org/maven2/io/github/jamaismagic/ffmpeg/ffmpeg-kit-lts-16kb/6.1.7/ffmpeg-kit-lts-16kb-6.1.7.aar' 0cc58fb5fcda40b9820b1301767ebb1d65acce79f3bbe12571f9ab7059747156
unzip -p "$tmp/ffmpeg.aar" classes.jar > "$tmp/ffmpeg.jar"
javac --release 11 -d "$tmp/tests" "$src/CanvasGeometry.java" "$src/PreviewPolicy.java" "$src/ProjectFiles.java" astra/Checks.java "$src/CameraKeys.java" astra/CameraChecks.java
java -cp "$tmp/tests" com.example.astra.Checks
java -cp "$tmp/tests" com.example.astra.CameraChecks
javac --release 11 -cp "$android:$tmp/kotlin.jar:$tmp/ffmpeg.jar" -d "$tmp/compiled" "$src"/*.java
javac --release 11 -cp "$tmp/compiled:$android:$tmp/kotlin.jar" -d "$tmp/tests" astra/LayerChecks.java
java -cp "$tmp/tests:$tmp/compiled:$android:$tmp/kotlin.jar" com.example.astra.LayerChecks
jar cf "$tmp/changes.jar" -C "$tmp/compiled" .
"$bt/d8" --release --min-api 24 --lib "$android" --classpath "$tmp/kotlin.jar" --classpath "$tmp/ffmpeg.jar" --output "$tmp/java" "$tmp/changes.jar"
python3 astra/stage.py prepare "$source_apk" "$tmp"
java -Xmx2g -jar "$tmp/apktool.jar" d -r -f -p "$tmp/framework" -o "$tmp/editor" "$tmp/editor.apk"
if [[ "$source_apk" == "$tmp/astra-1.3.apk" ]]; then
    python3 astra/recover.py "$tmp/editor"
fi
python3 astra/integrate.py "$tmp/editor"
java -Xmx2300m -jar "$tmp/apktool.jar" b -p "$tmp/framework" -o "$tmp/rebuilt.apk" "$tmp/editor"
python3 astra/stage.py package "$source_apk" "$tmp"
"$bt/zipalign" -P 16 -f 4 "$tmp/unsigned.apk" "$tmp/aligned.apk"
# Local builds can supply a private keystore. The standalone CI edition uses a disposable development key.
if [[ -z "${ASTRA_KEYSTORE:-}" ]]; then
    export ASTRA_KEYSTORE="$tmp/astra.jks" ASTRA_ALIAS=astra
    ASTRA_PASSWORD=$(openssl rand -hex 24)
    export ASTRA_PASSWORD
    keytool -genkeypair -keyalg RSA -keysize 3072 -validity 10000 -alias "$ASTRA_ALIAS" -dname "CN=Glowmotion Astra Development" -keystore "$ASTRA_KEYSTORE" -storepass:env ASTRA_PASSWORD -keypass:env ASTRA_PASSWORD
fi
"$bt/apksigner" sign --ks "$ASTRA_KEYSTORE" --ks-key-alias "$ASTRA_ALIAS" --ks-pass env:ASTRA_PASSWORD --key-pass env:ASTRA_PASSWORD --v4-signing-enabled false --out "$out" "$tmp/aligned.apk"
"$bt/apksigner" verify --verbose --print-certs "$out"
"$bt/zipalign" -c -P 16 4 "$out"
"$bt/aapt" dump badging "$out" > "$tmp/badging"
grep -F "name='com.aistudio.glowmation.astra7' versionCode='40'" "$tmp/badging"
grep -F "native-code: 'arm64-v8a'" "$tmp/badging"
if grep -Fxq 'application-debuggable' "$tmp/badging"; then echo 'Unexpected debuggable APK'; exit 1; fi
python3 astra/verify.py "$source_apk" "$out"
for dex in classes{3..7}.dex classes11.dex; do
    unzip -p "$out" "$dex" > "$tmp/$dex"
    "$bt/dexdump" -c "$tmp/$dex"
done
sha256sum "$out"
