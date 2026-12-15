#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p lib
if [ ! -f lib/core.jar ]; then
  curl -fsSL https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar -o lib/core.jar
fi
echo "8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82  lib/core.jar" | sha256sum -c -
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
export PATH="$sdk/build-tools/35.0.1:$PATH"
jarfile="$sdk/platforms/android-35/android.jar"
mkdir -p build/{classes,dex,gen} dist
aapt2 compile --dir res -o build/res.zip
aapt2 link -I "$jarfile" --manifest AndroidManifest.xml --java build/gen -o build/app.apk build/res.zip
javac -encoding UTF-8 --release 11 -cp "$jarfile:lib/core.jar" -d build/classes $(find src build/gen -name '*.java')
jar cf build/classes.jar -C build/classes .
d8 --min-api 30 --lib "$jarfile" --output build/dex build/classes.jar lib/core.jar
python3 -c 'import zipfile;zipfile.ZipFile("build/app.apk","a").write("build/dex/classes.dex","classes.dex")'
zipalign -f 4 build/app.apk build/aligned.apk
if [ ! -f "${DROPLY_KEYSTORE:-build/dev.jks}" ];then
 keytool -genkeypair -alias droply -keystore "${DROPLY_KEYSTORE:-build/dev.jks}" -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 3650 -dname CN=DroplyDev
fi
apksigner sign --ks "${DROPLY_KEYSTORE:-build/dev.jks}" --ks-pass pass:android --v4-signing-enabled false --out dist/Droply.apk build/aligned.apk
apksigner verify --verbose dist/Droply.apk
aapt dump badging dist/Droply.apk | sed -n "1,18p"
