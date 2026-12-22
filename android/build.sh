#!/usr/bin/env bash
# Builds Musica.apk with the official Android build-tools (no Gradle).
# Needs: $SDK/build-tools/<ver>/{aapt2,d8,zipalign,apksigner} and $SDK/platforms/android-35/android.jar
set -euo pipefail
cd "$(dirname "$0")"
SDK=${SDK:-$HOME/android-sdk}
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
JAR="$SDK/platforms/android-35/android.jar"
OUT=build
rm -rf "$OUT" && mkdir -p "$OUT"/{flat,gen,classes,assets,dex}

cp ../web/index.html "$OUT/assets/index.html"
cp ../web/listen.html "$OUT/assets/listen.html"
cp ../web/tv.html "$OUT/assets/tv.html"

"$BT/aapt2" compile --dir res -o "$OUT/flat"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$JAR" --manifest AndroidManifest.xml \
  --java "$OUT/gen" -A "$OUT/assets" --min-sdk-version 24 --target-sdk-version 35 \
  --version-code 43 --version-name 3.0.0 "$OUT"/flat/*.flat

javac -source 8 -target 8 -Xlint:-options -encoding UTF-8 -bootclasspath "$JAR" -cp "$JAR:$BT/core-lambda-stubs.jar" \
  -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')

"$BT/d8" --release --min-api 24 --lib "$JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
(cd "$OUT/dex" && zip -q -j ../unsigned.apk classes.dex)

"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

KS=${KS:-release.keystore}
KSPASS=${KSPASS:-musicalocal}
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -alias musica -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KSPASS" -keypass "$KSPASS" -dname "CN=Musica Local, O=Personal, C=UY" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-key-alias musica --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" \
  --out "$OUT/Musica.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT/Musica.apk" | head -3
ls -la "$OUT/Musica.apk"
