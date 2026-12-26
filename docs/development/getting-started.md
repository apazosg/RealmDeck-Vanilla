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
tools/build_forever_patcher.sh realmdeck-forever/src/main/jniLibs/arm64-v8a/libforever_patcher_jni.so
./gradlew :realmdeck-forever:assembleModernDebug
./gradlew :realmdeck-vanilla:assembleModernDebug
```

Los scripts preparan componentes externos fijados/verificados y la biblioteca JNI ARM64, y Gradle genera la variante `modernDebug`. La ruta de salida de APK queda bajo `<module>/build/outputs/apk/modern/debug/`. El proyecto también contiene `.so` versionadas en `app/src/main/jniLibs/arm64-v8a/`; el script nativo construye `forever_patcher_jni`, que corresponde a la función de modo privado descrita en el [README nativo](../../native/forever-patcher/README.md). Los comandos de esta guía no se ejecutaron en esta fase; la compilación release 0.0.4 y la publicación de su asset sí están verificadas por separado en [despliegue](deployment.md#apk-android).

El interruptor **Dictado local** está en **Ajustes** del launcher. El micrófono aparece dentro del mundo cuando el dictado está activo.

Para usar componentes de runtime ya descargados, `tools/fetch_components.sh /ruta/componentes` acepta un directorio local. La preparación Mali y sus hashes están implementados en `tools/fetch_mali_components.sh`, `tools/stage_mali_components.py` y `tools/components.sha256`; no se requiere añadir archivos de juego al repositorio.

## Ejecutar en Android

Tras construir el APK, desde la raíz y con un dispositivo ARM64 conectado por ADB:

```bash
adb install -r realmdeck-forever/build/outputs/apk/modern/debug/realmdeck-forever-modern-debug.apk
adb shell am start -n app.wowforever.mali/app.gamenative.MainActivity
```

La identidad procede de `applicationId`/`namespace` en Gradle y de `.MainActivity` en el [manifiesto](../../app/src/main/AndroidManifest.xml#L48). Son instrucciones derivadas de configuración, no un ensayo realizado. Instala la app o actualiza una instalación con firma compatible; si las firmas difieren, consulta [las consecuencias de desinstalar](deployment.md#apk-android) antes de elegir esa alternativa. La ruta de instalación, permisos y cuenta se configuran en el launcher; abrir la actividad no valida gráficos, login ni entrada al mundo.

### Usar el chat de voz en WoW

1. En Android 12 o posterior, comprueba que tienes reconocimiento de voz en el dispositivo y el idioma instalado. Dentro del juego, toca el micrófono, concede el permiso si se solicita y dicta solo el mensaje. No necesitas una cuenta del asistente.
2. Cuando aparezca **Escuchando…**, habla. Si el motor proporciona texto parcial, verás las palabras mientras dictas. **Enviar** está en la cabecera desde el inicio: usa el texto visible o, si todavía no aparece, solicita el resultado final. Todavía no se publica nada: se abre el selector de canales de Android.
3. Toca el canal para publicar. Para un mensaje privado, elige **Susurro**, escribe el nombre del personaje y envía. Puedes volver a los canales sin perder el texto o cancelar sin enviarlo.

El addon indica si estás en el mundo y permite identificar General. El panel y el selector pertenecen a la app. Véase la [especificación de dictado local](../../specs/010-mobile-experience/spec.md).

## Backend

Desde `services/backend/`, con Node.js/npm compatibles:

```bash
npm ci
npm run typecheck
npm run build
```

`npm ci` instala según el lockfile; los scripts configurados llaman a `tsc --noEmit` y `tsc`. No se ejecutaron en esta tarea ni necesitan credenciales del servicio para comprobar tipos. No hay script `dev`/`start` configurado ni servidor HTTP local propio; ejecutar el JS compilado no arranca las funciones Vercel. Consulta [despliegue](deployment.md) para variables necesarias al invocar servicios y para publicación; no se ha validado aquí un procedimiento local de emulación Vercel.

La landing pública también tiene su fuente en `services/backend/public/`, pero es un sitio estático publicado desde un proyecto Vercel separado; estos comandos del backend no la sirven ni la despliegan. Consulta el [procedimiento de web pública](deployment.md#web-pública).

## Estado de evidencia

**Implementado (inspección estática):** tareas y versiones anteriores están declaradas en Gradle, `package.json` y scripts. **Verificado:** build release y publicación APK 0.0.4, con evidencia y límites en [despliegue](deployment.md#apk-android). **Pendiente:** ensayo de APK 0.0.4 en un móvil, despliegue del backend de la evolución actual del chat de voz y validación de su flujo de extremo a extremo dentro de WoW; los comandos de esta guía no constituyen evidencia de ejecución.
