#!/usr/bin/env bash
# Publica una versión nueva: ./publish.sh 1.3 "- Cambio uno\n- Cambio dos"
# Requiere la MISMA clave de firma (android/release.keystore) que las versiones anteriores.
set -euo pipefail
cd "$(dirname "$0")"
V="$1"; NOTES="${2:-Mejoras y correcciones.}"
[ -f android/release.keystore ] || { echo "Falta android/release.keystore (la clave de firma). Sin ella la actualización no se instala encima."; exit 1; }
CODE=$(( $(grep -o 'versionCode="[0-9]*"' android/AndroidManifest.xml | grep -o '[0-9]*') + 1 ))
sed -i "s/android:versionCode=\"[0-9]*\"/android:versionCode=\"$CODE\"/; s/android:versionName=\"[^\"]*\"/android:versionName=\"$V\"/" android/AndroidManifest.xml
sed -i "s/--version-code [0-9]* --version-name [^ ]*/--version-code $CODE --version-name $V/" android/build.sh
bash android/build.sh
mkdir -p releases
cp android/build/Musica.apk "releases/Musica-$V.apk"
python3 - "$V" "$NOTES" "$(stat -c %s "releases/Musica-$V.apk")" <<'PY'
import json,sys
v,notes,size=sys.argv[1],sys.argv[2].replace('\\n','\n'),int(sys.argv[3])
json.dump({"version":v,"notes":notes,"apk":f"releases/Musica-{v}.apk","size":size},open("update.json","w"),ensure_ascii=False,indent=2)
PY
echo "Listo: releases/Musica-$V.apk y update.json. Haz commit y push a main para publicar."
