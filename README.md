# PenguCast

<div align="center">
  <img src="logo.png" width="120" alt="Logo de PenguCast">
  <br>
  <img src="https://img.shields.io/badge/Android-1.0.0-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android">
  <img src="https://img.shields.io/badge/Windows-1.0.0-0078D4?style=for-the-badge&logo=windows&logoColor=white" alt="Windows">
  <img src="https://img.shields.io/badge/Rust-PC-000000?style=for-the-badge&logo=rust&logoColor=white" alt="Rust">
</div>

PenguCast transmite la cámara y el micrófono del celular por la red local. La aplicación de Windows recibe el micrófono y lo envía a un dispositivo de audio virtual para usarlo en Discord y otras aplicaciones.

Desarrollado por **[TheMurft](https://github.com/TheMurft)**.

## ✨ Funciones

- **Android** — Cámara frontal y trasera, vista previa, resolución, rotación y ajustes de imagen.
- **Audio** — Cámara y micrófono se activan de forma independiente.
- **Windows** — Receptor de micrófono escrito en Rust, con reconexión automática.
- **VB-CABLE** — Detección, instalación y desinstalación mediante el instalador oficial de VB-Audio.
- **Privacidad visual** — Oculta la IP y el puerto en la ventana de Windows.
- **Actualizaciones** — Ambas aplicaciones consultan su versión al abrirse y descargan las versiones nuevas con verificación SHA-256.

## 📥 Descargar

| Plataforma | Descarga |
| --- | --- |
| Android | [PenguCast.apk](https://github.com/TheMurft/PenguCast/raw/main/releases/PenguCast.apk) |
| Windows de 64 bits | [PenguCast.exe](https://github.com/TheMurft/PenguCast/raw/main/releases/PenguCast.exe) |

Windows puede mostrar un aviso de editor desconocido porque el ejecutable no está firmado digitalmente. Android solicitará permiso para instalar APK desde esta fuente si aún no está habilitado.

## 🚀 Cómo usarlo

### Android

1. Instala la APK y concede los permisos de cámara o micrófono que quieras utilizar.
2. Elige la cámara, la resolución y el puerto.
3. Activa el micrófono y pulsa **Iniciar transmisión**. Anota la dirección IP y el puerto.
4. Para ver la cámara, abre la dirección mostrada en un navegador de la misma red.

### Windows y Discord

1. Abre **PenguCast.exe** y pulsa **Instalar VB-CABLE** si todavía no está instalado. Sigue el instalador de VB-Audio y reinicia Windows si lo solicita.
2. Escribe la IP y el puerto del celular. Selecciona **CABLE Input** como salida virtual.
3. Pulsa **Conectar**.
4. En Discord, selecciona **CABLE Output** como dispositivo de entrada.

El teléfono y la PC deben tener conexión entre sí en la red local. La transmisión HTTP carece de cifrado y autenticación. Úsala en una red de confianza.

## 🔄 Actualizaciones

La pantalla principal comprueba el JSON de su plataforma al iniciar. Si encuentra una versión superior, descarga el archivo y verifica su SHA-256. Pulsa **Actualizar** para instalarla. Windows reinicia PenguCast después de reemplazar el ejecutable. Android abre su instalador del sistema y requiere tu confirmación.

Las versiones actuales son **1.0.0**. Las versiones anteriores sin actualizador necesitan instalar esta versión una vez manualmente.

### Publicar una versión nueva

1. Actualiza la versión de Windows en `pc/Cargo.toml` y `pc/src/updater.rs`. Para Android, actualiza `versionName` y aumenta `versionCode` en `android/src/main/AndroidManifest.xml`.
2. Compila las aplicaciones y reemplaza los archivos correspondientes de `releases/`.
3. Ejecuta el comando siguiente con las versiones que correspondan.

   ```powershell
   .\scripts\update-versions.ps1 -PcVersion 1.0.1 -AndroidVersion 1.0.1
   ```

4. Sube los binarios y ambos JSON en el mismo commit. Los JSON son `PenguCast-pc-version.json` y `PenguCast-android-version.json`.

Las APK de actualización deben firmarse con la misma clave que la instalación anterior. Guarda la clave y sus contraseñas fuera del repositorio.

## 📁 Estructura

```text
.
├── android/                  # Código Android en Java
├── pc/                       # Código Windows en Rust
├── releases/                 # Ejecutable y APK publicados
├── scripts/update-versions.ps1
├── PenguCast-pc-version.json
└── PenguCast-android-version.json
```

## 🛠️ Compilar desde el código

### Windows

Instala Rust y las herramientas de compilación de Visual Studio para C++. Desde una consola de desarrollo ejecuta

```powershell
cd pc
cargo build --release
```

El ejecutable queda en `pc/target/release/PenguCast.exe`.

### Android

Instala un JDK, Android SDK Platform 35 y Android SDK Build Tools. Define `JAVA_HOME`, `ANDROID_HOME`, `PENGUCAST_ANDROID_KEYSTORE`, `PENGUCAST_KS_PASS` y `PENGUCAST_KEY_PASS`. Si el alias de firma no es `camaralan`, define también `PENGUCAST_KEY_ALIAS`.

```powershell
cd android
.\build.ps1
```

La APK firmada queda en `android/dist/PenguCast.apk`. VB-CABLE pertenece a VB-Audio. Consulta su [licencia](https://vb-audio.com/Services/licensing.htm).
