#!/usr/bin/env bash
# Run the release code under Android instrumentation in a disposable emulator.
set -euo pipefail
bt="$ANDROID_HOME/build-tools/36.0.0"
lib="$ANDROID_HOME/platforms/android-36/android.jar"
mkdir -p out/classes out/assets
curl --retry 2 -fsSL 'https://github.com/slearn957-design/Glowmotion-1.01/releases/download/astra-1.4-b45/Glowmotion.Astra.1.4.b45.apk' -o out/target.apk
echo "04cd58aefcb84e79a72c7ccfe8d17923fe25056d7343d100156c104ed8ddd6f7  out/target.apk" | sha256sum -c -
"$bt/apksigner" verify --print-certs out/target.apk | grep -i 'certificate SHA-256'
python3 astra/portrait/assets.py
javac --release 11 -cp "$lib" -d out/classes astra/portrait/PortraitCheck.java
"$bt/d8" --min-api 35 --lib "$lib" --output out out/classes/com/example/portraitcheck/*.class
"$bt/aapt2" link -I "$lib" --manifest astra/portrait/AndroidManifest.xml -A out/assets -o out/test.apk
(cd out; zip -0q test.apk classes.dex)
# Instrumentation requires one matching signer for both local test copies.
# The release itself is never replaced. The test key is discarded.
ks=$(mktemp -d)
trap 'rm -rf "$ks"' EXIT
export TEST_KS_PASS="$(openssl rand -hex 24)"
keytool -genkeypair -keystore "$ks/check.p12" -storepass:env TEST_KS_PASS -keypass:env TEST_KS_PASS -alias check -keyalg RSA -keysize 2048 -dname CN=Instrumentation -validity 2
for pkg in test target; do
  "$bt/apksigner" sign --ks "$ks/check.p12" --ks-pass env:TEST_KS_PASS --out "out/qa-$pkg.apk" "out/$pkg.apk"
done
python3 - <<'PY'
import zipfile
def check(p):
    with zipfile.ZipFile(p) as z:
        return {i.filename:(i.file_size,i.CRC) for i in z.infolist() if not i.filename.startswith('META-INF/')}
assert check('out/target.apk') == check('out/qa-target.apk')
print('Release DEX, libraries, resources and manifest match the instrumentation copy')
PY
