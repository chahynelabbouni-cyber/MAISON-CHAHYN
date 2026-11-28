#!/usr/bin/env bash
# Builds son-pro.apk without Android Studio. Needs: java 17+, python3, curl, unzip, zip.
set -euo pipefail
cd "$(dirname "$0")"
T=${TOOLS:-$PWD/.tools}; mkdir -p "$T"; B=build; rm -rf $B; mkdir -p $B/classes $B/gen $B/res $B/apk/lib/arm64-v8a
M=https://repo1.maven.org/maven2
get() { [ -s "$T/$1" ] || curl -sfL -o "$T/$1" "$2"; }
get android.jar https://raw.githubusercontent.com/Sable/android-platforms/master/android-35/android.jar
get android-33.jar https://raw.githubusercontent.com/Sable/android-platforms/master/android-33/android.jar  # this aapt2 cannot read the 35 resource table
get dx.jar $M/com/jakewharton/android/repackaged/dalvik-dx/16.0.1/dalvik-dx-16.0.1.jar
get apksig.jar $M/com/android/tools/build/apksig/2.3.0/apksig-2.3.0.jar
get ort.aar $M/com/microsoft/onnxruntime/onnxruntime-android/1.22.0/onnxruntime-android-1.22.0.aar
if [ ! -x "$T/aapt2" ]; then pip download -q aapt2==0.2.1 --no-deps -d "$T/w"; unzip -oqj "$T"/w/aapt2-0.2.1-py3-none-any.whl 'aapt2/bin/Linux/aapt2' -d "$T"; chmod +x "$T/aapt2"; fi
get ort-src.jar $M/com/microsoft/onnxruntime/onnxruntime-android/1.22.0/onnxruntime-android-1.22.0-sources.jar
unzip -oq "$T/ort.aar" 'jni/arm64-v8a/*' -d $B/ort
# ORT's prebuilt classes are Java 17 bytecode; rebuild its Java API as Java 8 for dx
mkdir -p $B/ort/src $B/ort/cls && unzip -oq "$T/ort-src.jar" -d $B/ort/src
python3 buildtools/patch_ort.py $B/ort/src/ai/onnxruntime
javac -nowarn -source 8 -target 8 -bootclasspath "$T/android.jar" -d $B/ort/cls $(find $B/ort/src -name '*.java') 2>&1 | grep -v -E "warning|^Note" || true
if [ ! -f keystore.p12 ]; then keytool -genkeypair -keystore keystore.p12 -storetype PKCS12 -storepass sonpro123 -alias sonpro -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Son Pro" >/dev/null 2>&1; fi
"$T/aapt2" compile --dir res -o $B/res/res.zip
"$T/aapt2" link -o $B/base.apk -I "$T/android-33.jar" --manifest AndroidManifest.xml -A assets --java $B/gen $B/res/res.zip --min-sdk-version 33 --target-sdk-version 35 -0 onnx
javac -nowarn -source 8 -target 8 -bootclasspath "$T/android.jar" -cp $B/ort/cls -d $B/classes $(find src $B/gen -name '*.java') 2>&1 | grep -v -E "warning|^Note" || true
java -cp "$T/dx.jar" com.android.dx.command.Main --dex --min-sdk-version=26 --output=$B/apk/classes.dex $B/classes $B/ort/cls
cp $B/ort/jni/arm64-v8a/*.so $B/apk/lib/arm64-v8a/
cp $B/base.apk $B/unaligned.apk
(cd $B/apk && zip -qr ../unaligned.apk classes.dex lib)
python3 buildtools/zipalign.py $B/unaligned.apk $B/aligned.apk
javac -nowarn -cp "$T/apksig.jar" -d $B buildtools/Sign.java
java --add-exports java.base/sun.security.x509=ALL-UNNAMED --add-exports java.base/sun.security.pkcs=ALL-UNNAMED --add-exports java.base/sun.security.util=ALL-UNNAMED -cp "$T/apksig.jar:$B" Sign keystore.p12 sonpro123 $B/aligned.apk son-pro.apk
echo "OK -> $(pwd)/son-pro.apk ($(du -h son-pro.apk | cut -f1))"
