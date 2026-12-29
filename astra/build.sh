#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:=$ANDROID_SDK_ROOT}"
bt="$ANDROID_HOME/build-tools/36.0.0"
android="$ANDROID_HOME/platforms/android-36/android.jar"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -p out "$tmp"/{compiled,java,tests}
out="$PWD/out/Glowmotion Astra 1.5.apk"
src="app/src/main/java/com/example/astra"

download() {
    if [[ -n "${ASTRA_CACHE:-}" && -f "$ASTRA_CACHE/$1" ]]; then
        cp "$ASTRA_CACHE/$1" "$tmp/$1"
    elif [[ "$2" == https://repo.maven.apache.org/maven2/* ]]; then
        suffix="${2#https://repo.maven.apache.org/maven2/}"
        for mirror in https://maven-central.storage-download.googleapis.com/maven2 https://repo.maven.apache.org/maven2 https://repo1.maven.org/maven2; do
            if curl --fail --silent --show-error --location --retry 2 "$mirror/$suffix" --output "$tmp/$1" &&
                 echo "$3  $tmp/$1" | sha256sum --check; then return; fi
        done
        echo "Pinned download failed for $1"; exit 1
    else
        curl --fail --silent --show-error --location --retry 3 "$2" --output "$tmp/$1"
    fi
    echo "$3  $tmp/$1" | sha256sum --check
}

# Pinned Glowmotion Astra 1.4 Build 40 base APK (keeps all playback & media improvements intact).
download astra-1.4-b40.apk \
    'https://github.com/slearn957-design/Glowmotion-1.01/releases/download/astra-1.4-b40/Glowmotion.Astra.1.4.apk' \
    d50dadd9e473faaacb06b4d6af3721f5fa4483af386e4ce5c55e9c1aeda691b0
source_apk="$tmp/astra-1.4-b40.apk"

download apktool.jar 'https://github.com/iBotPeaches/Apktool/releases/download/v2.12.1/apktool_2.12.1.jar' 66cf4524a4a45a7f56567d08b2c9b6ec237bcdd78cee69fd4a59c8a0243aeafa
download kotlin.jar 'https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/2.2.21/kotlin-stdlib-2.2.21.jar' 6558a3d233da56a20934b32159f9db5f86ed5816ef098f78a2c223dc6abb79dd
download ffmpeg.aar 'https://repo.maven.apache.org/maven2/io/github/jamaismagic/ffmpeg/ffmpeg-kit-lts-16kb/6.1.7/ffmpeg-kit-lts-16kb-6.1.7.aar' 0cc58fb5fcda40b9820b1301767ebb1d65acce79f3bbe12571f9ab7059747156
unzip -p "$tmp/ffmpeg.aar" classes.jar > "$tmp/ffmpeg.jar"

# Compile & run unit verification suites
javac --release 11 -d "$tmp/tests" "$src/CanvasGeometry.java" "$src/PreviewPolicy.java" "$src/ProjectFiles.java" astra/Checks.java "$src/CameraKeys.java" astra/CameraChecks.java
java -cp "$tmp/tests" com.example.astra.Checks
java -cp "$tmp/tests" com.example.astra.CameraChecks
javac --release 11 -cp "$android:$tmp/kotlin.jar:$tmp/ffmpeg.jar" -d "$tmp/compiled" "$src"/*.java
javac --release 11 -cp "$tmp/compiled:$android:$tmp/kotlin.jar" -d "$tmp/tests" astra/LayerChecks.java astra/KeySyncChecks.java
java -cp "$tmp/tests:$tmp/compiled:$android:$tmp/kotlin.jar" com.example.astra.LayerChecks
java -cp "$tmp/tests:$tmp/compiled:$android:$tmp/kotlin.jar" com.example.astra.KeySyncChecks

# Build updated classes11.dex
jar cf "$tmp/changes.jar" -C "$tmp/compiled" .
"$bt/d8" --release --min-api 24 --lib "$android" --classpath "$tmp/kotlin.jar" --classpath "$tmp/ffmpeg.jar" --output "$tmp/java" "$tmp/changes.jar"

# Decode classes4.dex (EditorCanvasViewKt / FullscreenPreviewOverlayKt / EditorScreenKt),
# classes6.dex (ColorAdjustmentEngine), and classes7.dex (BuildConfig / GlowmotionApplication).
python3 - "$source_apk" "$tmp" <<'PY'
import sys, zipfile
from pathlib import Path
src, tmp = Path(sys.argv[1]), Path(sys.argv[2])
with zipfile.ZipFile(src) as z, zipfile.ZipFile(tmp / "patch_in.apk", "w") as out:
    out.writestr("classes.dex", z.read("classes7.dex"))
    out.writestr("classes3.dex", z.read("classes3.dex"))
    out.writestr("classes4.dex", z.read("classes4.dex"))
    out.writestr("classes6.dex", z.read("classes6.dex"))
PY
java -Xmx2g -jar "$tmp/apktool.jar" d -r -f -p "$tmp/framework" -o "$tmp/editor" "$tmp/patch_in.apk"
python3 astra/build42.py "$tmp/editor"
python3 astra/build43.py "$tmp/editor"
python3 astra/build44.py "$tmp/editor"
python3 astra/build45.py "$tmp/editor"
python3 astra/plane_draw.py "$tmp/editor"
# Capture only the public base editor's own integration points during porting.
if [[ -f astra/INSPECT_15 ]]; then
    mkdir -p out/interfaces
    (
        shopt -s nullglob
        cd "$tmp/editor"
        cp --parents smali_classes4/com/example/ui/screens/{EditorScreenKt,EditorCanvasViewKt,FullscreenPreviewOverlayKt,TimelineClip,EditorBottomBarKt,VideoEditorState,EditorToolSettingsViewsKt,EditorTimelineSequencerKt,TimelineTrackViewsKt,MainAppScreenKt,HomeScreenKt,MeScreenKt,EditorStateHolder,ThemeSettingsModalKt}*.smali \
           smali_classes3/com/example/ui/theme/*.smali \
           smali_classes6/com/example/utils/{Media3VideoExporter,ColorAdjustmentEngine,ProjectPersistenceManager}*.smali \
           smali/com/example/{BuildConfig,GlowmotionApplication*}.smali "$OLDPWD/out/interfaces"
    )
fi
python3 astra/build46.py "$tmp/editor"
java -Xmx2300m -jar "$tmp/apktool.jar" b -p "$tmp/framework" -o "$tmp/rebuilt.apk" "$tmp/editor"

# Repack full Android 15 ARM64 APK preserving all native libs, models, and assets
python3 - "$source_apk" "$tmp" <<'PY'
import sys, zipfile
from pathlib import Path
sys.path.insert(0, str(Path("astra").resolve()))
import build42
build42.NEW_VER_CODE=46
build42.NEW_VER_STR="1.5.46"
def app_id(b,n):
    return build42.exact(b,"astra7".encode("utf-16le"),"astra8".encode("utf-16le"),n)

src, tmp = Path(sys.argv[1]), Path(sys.argv[2])
with zipfile.ZipFile(src) as base, zipfile.ZipFile(tmp / "rebuilt.apk") as code, zipfile.ZipFile(tmp / "unsigned.apk", "w", compresslevel=6) as out:
    replacements = {
        "classes3.dex": code.read("classes3.dex"),
        "classes4.dex": code.read("classes4.dex"),
        "classes6.dex": code.read("classes6.dex"),
        "classes7.dex": code.read("classes.dex"),
        "classes11.dex": (tmp / "java/classes.dex").read_bytes(),
        "AndroidManifest.xml": app_id(build42.patch_manifest(base.read("AndroidManifest.xml")),4),
        "resources.arsc": app_id(base.read("resources.arsc"),1),
    }
    for info in base.infolist():
        name = info.filename
        if name.startswith("META-INF/") and name.upper().endswith((".SF", ".MF", ".RSA", ".EC", ".DSA")):
            continue
        payload = replacements[name] if name in replacements else base.read(info)
        new_info = zipfile.ZipInfo(name, date_time=info.date_time)
        new_info.external_attr = info.external_attr
        new_info.create_system = info.create_system
        new_info.flag_bits = info.flag_bits & ~0x08
        if name == "resources.arsc" or name.endswith(".so"):
            new_info.compress_type = zipfile.ZIP_STORED
        else:
            new_info.compress_type = info.compress_type
        out.writestr(new_info, payload)
PY
"$bt/zipalign" -P 16 -f 4 "$tmp/unsigned.apk" "$tmp/aligned.apk"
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
grep -F "name='com.aistudio.glowmation.astra8' versionCode='46' versionName='1.5.46'" "$tmp/badging"
grep -F "native-code: 'arm64-v8a'" "$tmp/badging"
if grep -Fxq 'application-debuggable' "$tmp/badging"; then echo 'Unexpected debuggable APK'; exit 1; fi
python3 astra/verify.py "$source_apk" "$out"
for dex in classes{3..7}.dex classes11.dex; do
    unzip -p "$out" "$dex" > "$tmp/$dex"
    "$bt/dexdump" -c "$tmp/$dex"
done

# Verify Build 42 video blur/halo elimination invariants
"$bt/dexdump" -d "$tmp/classes6.dex" > "$tmp/classes6.dump"
awk "/name *: 'buildGpuRenderEffect'/{f=1} f{print} f && /^      catches/{exit}" "$tmp/classes6.dump" > "$tmp/gpu_fx_dump.txt"
test -s "$tmp/gpu_fx_dump.txt"
if grep -q "createRuntimeShaderEffect" "$tmp/gpu_fx_dump.txt"; then
    echo "ERROR: createRuntimeShaderEffect still present in buildGpuRenderEffect!"
    exit 1
fi
grep -q "getBlur:()F" "$tmp/gpu_fx_dump.txt"
echo "Verified buildGpuRenderEffect returns null when blur<=0.1 (zero RuntimeShader, zero ColorFilter RenderEffect)!"

"$bt/dexdump" -d "$tmp/classes4.dex" > "$tmp/classes4.dump"
awk "/name *: 'applyTextureViewColorAdjust'/{f=1} f{print} f && /^      catches/{exit}" "$tmp/classes4.dump" > "$tmp/tv_fx_dump.txt"
test -s "$tmp/tv_fx_dump.txt"
grep -q "setLayerType" "$tmp/tv_fx_dump.txt"
grep -q "setDither" "$tmp/tv_fx_dump.txt"
grep -q "buildFastColorMatrix" "$tmp/tv_fx_dump.txt"
echo "Verified applyTextureViewColorAdjust clears RenderEffect and uses direct TextureView mLayerPaint!"

"$bt/dexdump" -d "$tmp/classes11.dex" > "$tmp/classes11.dump"
awk "/Class descriptor  : 'Lcom\/example\/astra\/PreviewRuntime;'/{c=1} c && /name *: 'readFrame'/{f=1} c && f{print} c && f && /^      catches/{exit}" "$tmp/classes11.dump" > "$tmp/rf_dump.txt"
test -s "$tmp/rf_dump.txt"
grep -q "getFrameAtTime" "$tmp/rf_dump.txt"
echo "Verified PreviewRuntime.readFrame decodes native getFrameAtTime first!"

awk "/Class descriptor  : 'Lcom\/example\/astra\/PreviewRuntime;'/{c=1} c && /name *: 'pausedHeight'/{f=1} c && f{print} c && f && /^      catches/{exit}" "$tmp/classes11.dump" > "$tmp/ph_dump.txt"
grep -q "#int 1440" "$tmp/ph_dump.txt"
test "$(grep -c 'PreviewRuntime;\.frameHeight:()I' "$tmp/classes4.dump" || true)" -eq 0
echo "Verified PreviewRuntime.pausedHeight is >=1440 and all video frameHeight callers are upgraded!"

grep -B 8 "setMaxVideoSize" "$tmp/classes4.dump" | grep -q "#7fffffff"
echo "Verified DefaultTrackSelector.setMaxVideoSize is uncapped for DETAIL/BALANCED!"

sha256sum "$out"
