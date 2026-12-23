# Musyl para PC (Windows)

La misma app del teléfono en una ventana de escritorio (Electron). Reproduce las carpetas de música de la PC
y se conecta al teléfono por Wi-Fi para pasar canciones (en el teléfono: Sonido → Más opciones → Escuchar juntos → código de 6 números).

Compilar el .exe portable:

    cd desktop && npm install
    cp ../web/index.html app/index.html
    npx electron-builder --win portable --x64     # → dist/Musyl-PC-<versión>.exe
