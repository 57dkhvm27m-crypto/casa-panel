#!/bin/bash
# Compila y deja listos Casa-Panel.apk y version.json. Después: git add -A && git commit && git push
# Antes, subir android:versionCode y android:versionName en AndroidManifest.xml.
# firma.jks no está en el repositorio: sin la misma firma, Android rechaza la actualización.
set -e; cd "$(dirname "$0")"; ./compilar.sh; cp build/Casa-Panel.apk .
C=$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' AndroidManifest.xml)
N=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)
printf '{"codigo": %s, "nombre": "%s", "sha256": "%s"}\n' "$C" "$N" "$(sha256sum Casa-Panel.apk | cut -d' ' -f1)" > version.json
cat version.json
