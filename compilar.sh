#!/bin/bash
# Necesita: javac, aapt, dalvik-exchange (dx), zipalign, apksigner y android.jar (API 23)
set -e; cd "$(dirname "$0")"; J=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
mkdir -p build/clases
javac -nowarn --release 8 -cp "$J" -d build/clases src/com/casa/panel/*.java
java -cp /usr/share/java/com.android.dx.jar com.android.dx.command.Main --dex --min-sdk-version=14 --output=build/classes.dex build/clases
aapt package -f -M AndroidManifest.xml -S res -I "$J" -F build/u.apk
(cd build && aapt add u.apk classes.dex >/dev/null)
zipalign -f 4 build/u.apk build/a.apk
apksigner sign --ks firma.jks --ks-pass "pass:${CLAVE_FIRMA:?falta la clave de la firma}" --min-sdk-version 14 --out build/Casa-Panel.apk build/a.apk
