#!/usr/bin/env bash
# Publica una versión nueva.
#   ./publish.sh 3.1.0 "- Cambio uno\n- Cambio dos"          APK completo (cuando cambia algo de android/)
#   ./publish.sh --pc 4.0.0 "- Cambio" URL                programa de PC (firma desktop/dist/Musyl-PC-<v>.exe, que debe estar subido en URL)
#   ./publish.sh --web 3.0.1 "- Cambio uno"                   solo pantallas: la app se actualiza sin instalar nada
# Requiere la MISMA clave de firma (android/release.keystore) que las versiones anteriores.
set -euo pipefail
cd "$(dirname "$0")"
if [ "${1:-}" = "--pc" ]; then
 V="$2"; F="desktop/dist/Musyl-PC-$V.exe"; SHA=$(sha256sum "$F" | cut -d' ' -f1)
 T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
 keytool -importkeystore -srckeystore android/release.keystore -srcstorepass "${KSPASS:-musicalocal}" -destkeystore "$T/k.p12" -deststoretype PKCS12 -deststorepass "${KSPASS:-musicalocal}" >/dev/null 2>&1
 SIG=$(printf 'musyl-pc\n%s\n%s' "$V" "$SHA" | openssl dgst -sha256 -sign <(openssl pkcs12 -in "$T/k.p12" -nodes -nocerts -passin "pass:${KSPASS:-musicalocal}" 2>/dev/null) | base64 -w0)
 python3 - "$V" "$3" "$4" "$(stat -c %s "$F")" "$SHA" "$SIG" <<'PY'
import json,sys
v,notes,url,size,sha,sig=sys.argv[1:]
j=json.load(open("update.json"));j["pc"]={"version":v,"notes":notes.replace('\\n','\n'),"url":url,"size":int(size),"sha256":sha,"sig":sig}
json.dump(j,open("update.json","w"),ensure_ascii=False,indent=2)
PY
 echo "Listo: PC $V en update.json"; exit 0
fi
WEB=0; [ "${1:-}" = "--web" ] && { WEB=1; shift; }
V="$1"; NOTES="${2:-Mejoras y correcciones.}"
[ -f android/release.keystore ] || { echo "Falta android/release.keystore (la clave de firma)."; exit 1; }
mkdir -p releases
if [ $WEB = 0 ]; then
 CODE=$(( $(grep -o 'versionCode="[0-9]*"' android/AndroidManifest.xml | grep -o '[0-9]*') + 1 ))
 sed -i "s/android:versionCode=\"[0-9]*\"/android:versionCode=\"$CODE\"/; s/android:versionName=\"[^\"]*\"/android:versionName=\"$V\"/" android/AndroidManifest.xml
 sed -i "s/--version-code [0-9]* --version-name [^ ]*/--version-code $CODE --version-name $V/" android/build.sh
 bash android/build.sh
 cp android/build/Musica.apk "releases/Musica-$V.apk"
 python3 - "$V" "$NOTES" "$(stat -c %s "releases/Musica-$V.apk")" <<'PY'
import json,sys
v,notes,size=sys.argv[1],sys.argv[2].replace('\\n','\n'),int(sys.argv[3])
try: old=json.load(open("update.json"))
except Exception: old={}
j={"version":v,"notes":notes,"apk":f"releases/Musica-{v}.apk","size":size}
for k in ("pc","web"):
    if k in old: j[k]=old[k]
json.dump(j,open("update.json","w"),ensure_ascii=False,indent=2)
PY
else
 # las pantallas nuevas necesitan como mínimo la parte Android que hay ahora mismo en el repositorio
 MIN=${MIN:-$(grep -o 'versionCode="[0-9]*"' android/AndroidManifest.xml | grep -o '[0-9]*')}
 F="releases/web-$V.html"; cp web/index.html "$F"
 SHA=$(sha256sum "$F" | cut -d' ' -f1)
 T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
 keytool -importkeystore -srckeystore android/release.keystore -srcstorepass "${KSPASS:-musicalocal}" -destkeystore "$T/k.p12" -deststoretype PKCS12 -deststorepass "${KSPASS:-musicalocal}" >/dev/null 2>&1
 SIG=$(printf 'musyl-web\n%s\n%s\n%s' "$V" "$MIN" "$SHA" | openssl dgst -sha256 -sign <(openssl pkcs12 -in "$T/k.p12" -nodes -nocerts -passin "pass:${KSPASS:-musicalocal}" 2>/dev/null) | base64 -w0)
 python3 - "$V" "$NOTES" "$F" "$MIN" "$SHA" "$SIG" <<'PY'
import json,sys,os
v,notes,f,mn,sha,sig=sys.argv[1:]
j=json.load(open("update.json"));j["version"]=v;j["notes"]=notes.replace('\\n','\n')
j["web"]={"version":v,"url":f,"size":os.path.getsize(f),"min":int(mn),"sha256":sha,"sig":sig,"pcMin":"4.0.0"}
json.dump(j,open("update.json","w"),ensure_ascii=False,indent=2)
PY
fi
echo "Listo: versión $V en releases/ y update.json. Haz commit y push a main para publicar."
