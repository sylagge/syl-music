# Syl Music

Reproductor para tus archivos de música, estilo Apple Music, con ecualizador de 10 bandas
y realce de graves tipo Epicenter (sintetiza el subarmónico que falta en la mezcla).

- `web/index.html`: la app completa (interfaz, reproductor, EQ, Epicenter).
- `android/`: envoltorio nativo (WebView + biblioteca del teléfono + reproducción en segundo plano
  con controles en notificación, pantalla bloqueada y auriculares).

## Actualizaciones
Al abrirse, la app lee `update.json` de este repositorio. Si `version` es mayor que la instalada,
muestra "Actualización disponible" con las `notes` y descarga el APK indicado en `apk` (carpeta `releases/`).

Publicar una versión nueva (con la misma clave de firma en `android/release.keystore`, que NO se sube):
```
./publish.sh 1.3 "- Cambio uno\n- Cambio dos"
git add -A && git commit -m "Versión 1.3" && git push
```

## Comprobar que compila en GitHub
1. Crea un repositorio y sube esta carpeta tal cual (incluida `.github`).
2. Ve a la pestaña **Actions** → "Compilar APK" → espera ~2 min.
3. El artefacto **Musica-apk** sirve solo para probar: va firmado con otra clave y no se instala encima de la app.

## Compilar en tu PC
Con el SDK de Android (platform 34 + build-tools 35 o más nuevo) y Java 17+:
`SDK=/ruta/al/sdk bash android/build.sh` → `android/build/Musica.apk`
