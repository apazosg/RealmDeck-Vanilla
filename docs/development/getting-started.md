# Puesta en marcha

Esta guía describe el entorno del repositorio y los comandos disponibles; no implica que se hayan ejecutado ni que una compilación o prueba pase. Para el alcance experimental del port y sus dispositivos, consulta el [README](../../README.md).

## Requisitos observados

- JDK 17 o posterior; Android SDK con platform 36, build-tools y platform-tools.
- Python 3.10+, `curl` y `unzip` para preparar componentes de runtime.
- La app declara AGP 8.8.0, Kotlin 2.1.21 y NDK 27.3.13750724 en [libs.versions.toml](../../gradle/libs.versions.toml) y [app/build.gradle.kts](../../app/build.gradle.kts). El README además solicita NDK 24.0.8215888 en Linux x86_64 para reproducir su control no-OpenGL; son usos declarados distintos. `tools/build_forever_patcher.sh` requiere NDK y selecciona su toolchain Linux x86_64.
- La ruta nativa opcional requiere Rust/Cargo y el target `aarch64-linux-android`.

## Preparar y compilar la app

Desde la raíz del repositorio, con SDK instalado y `ANDROID_HOME` apuntando a él:

```bash
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
tools/fetch_mali_components.sh
tools/build_forever_patcher.sh app/src/main/jniLibs/arm64-v8a/libforever_patcher_jni.so
./gradlew assembleModernDebug
```

Los scripts preparan componentes externos fijados/verificados y la biblioteca JNI ARM64, y Gradle genera la variante `modernDebug`. La ruta de salida de APK queda bajo `app/build/outputs/apk/modern/debug/`. El proyecto también contiene `.so` versionadas en `app/src/main/jniLibs/arm64-v8a/`; el script nativo construye `forever_patcher_jni`, que corresponde a la función de modo privado descrita en el [README nativo](../../native/forever-patcher/README.md). No se ha comprobado aquí la compilación ni la presencia de artefactos generados.

La UI del asistente se incluye por defecto. Para compilar sin sus botones del launcher ni su overlay en juego, usa `./gradlew assembleModernDebug -PassistantEnabled=false`; para incluirla explícitamente, usa `./gradlew assembleModernDebug -PassistantEnabled=true`. La preferencia enabled del usuario continúa guardada entre APKs; con la UI incluida, controla la aparición del overlay, no el acceso desde el launcher.

Para usar componentes de runtime ya descargados, `tools/fetch_components.sh /ruta/componentes` acepta un directorio local. La preparación Mali y sus hashes están implementados en `tools/fetch_mali_components.sh`, `tools/stage_mali_components.py` y `tools/components.sha256`; no se requiere añadir archivos de juego al repositorio.

## Ejecutar en Android

Tras construir el APK, desde la raíz y con un dispositivo ARM64 conectado por ADB:

```bash
adb install -r app/build/outputs/apk/modern/debug/app-modern-debug.apk
adb shell am start -n app.wowforever.mali/app.gamenative.MainActivity
```

La identidad procede de `applicationId`/`namespace` en Gradle y de `.MainActivity` en el [manifiesto](../../app/src/main/AndroidManifest.xml#L48). Son instrucciones derivadas de configuración, no un ensayo realizado. Instala la app o actualiza una instalación con firma compatible; si las firmas difieren, consulta [las consecuencias de desinstalar](deployment.md#apk-android) antes de elegir esa alternativa. La ruta de instalación, permisos y cuenta se configuran en el launcher; abrir la actividad no valida gráficos, login ni entrada al mundo.

## Backend

Desde `services/backend/`, con Node.js/npm compatibles:

```bash
npm ci
npm run typecheck
npm run build
```

`npm ci` instala según el lockfile; los scripts configurados llaman a `tsc --noEmit` y `tsc`. No se ejecutaron en esta tarea ni necesitan credenciales del servicio para comprobar tipos. No hay script `dev`/`start` configurado ni servidor HTTP local propio; ejecutar el JS compilado no arranca las funciones Vercel. Consulta [despliegue](deployment.md) para variables necesarias al invocar servicios y para publicación; no se ha validado aquí un procedimiento local de emulación Vercel.

## Estado de evidencia

**Implementado (inspección estática):** tareas y versiones anteriores están declaradas en Gradle, `package.json` y scripts. **Pendiente:** ejecutar una instalación/compilación en un entorno adecuado; las instrucciones no constituyen evidencia de ejecución.
