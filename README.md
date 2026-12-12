# Syl Music

Reproductor para tus archivos de música, estilo Apple Music, con ecualizador de 10 bandas
y realce de graves tipo Epicenter (sintetiza el subarmónico que falta en la mezcla).

- `web/index.html`: la app completa (interfaz, reproductor, EQ, Epicenter).
- `android/`: envoltorio nativo (WebView + biblioteca del teléfono + reproducción en segundo plano
  con controles en notificación, pantalla bloqueada y auriculares).

## Actualizaciones
La app revisa al abrirse la última *release* de este repositorio (`sylagge/syl-music`).
Si su etiqueta (por ejemplo `v1.3`) es mayor que la versión instalada y trae un `.apk` adjunto,
muestra el aviso "Actualización disponible" con las notas de la release y un botón para instalarla.
Para publicar una versión: subir `versionCode`/`versionName` en `android/AndroidManifest.xml` y
`android/build.sh`, compilar con la **misma clave de firma** y crear una release con el APK adjunto.

## Compilar el APK en GitHub
1. Crea un repositorio y sube esta carpeta tal cual (incluida `.github`).
2. Ve a la pestaña **Actions** → "Compilar APK" → espera ~2 min.
3. Descarga el artefacto **Musica-apk**, descomprímelo e instala `Musica.apk` en el teléfono
   (permite "instalar apps de fuentes desconocidas").

## Compilar en tu PC
Con el SDK de Android (platform 34 + build-tools 35 o más nuevo) y Java 17+:
`SDK=/ruta/al/sdk bash android/build.sh` → `android/build/Musica.apk`
