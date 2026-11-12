# Compilación de entrega y despliegue

Esta guía documenta rutas de publicación encontradas, sin ejecutar firmas, cargas ni despliegues. Los pasos dependen de credenciales y cuentas que deben mantenerse fuera del repositorio.

## APK Android

Desde la raíz, configura JDK 17 y Android SDK 36 conforme a [puesta en marcha](getting-started.md), prepara los componentes necesarios y construye:

```bash
./gradlew assembleModernRelease
```

Gradle declara la variante `modern` ARM64 en `app/build.gradle.kts`; el README anuncia `app/build/outputs/apk/modern/release/app-modern-release.apk` como salida esperada. **Pendiente:** verificar el artefacto en un build real. Para una compilación depurable existe `./gradlew assembleModernDebug`.

Tanto debug como release usan la firma `release` de `app/keystores/keystore.properties` si existe; contiene `storeFile`, `storePassword`, `keyAlias` y `keyPassword`. No publiques ese archivo ni sus valores. Si no existe, ambas variantes usan la clave debug: no es una firma de publicación estable ([configuración](../../app/build.gradle.kts#L91-L102)). APKs firmados con claves distintas no pueden actualizarse entre sí sin desinstalación, con pérdida de datos locales potencial. Revisa identidad de paquete, versión y firma del APK antes de distribuirlo.

## Backend en Vercel

El backend está en `services/backend/`; `vercel.json` configura `npm ci`, `npm run build`, región `fra1`, límites de función y dos crons (`/api/diagnostics/purge` 03:00 y `/api/performance/purge` 03:30). Los scripts de build/typecheck están en `package.json`. Un deploy debe usar el proyecto/cuenta Vercel correspondiente; esta configuración no confirma que el proyecto esté enlazado ni desplegado.

Variables requeridas identificadas en el código y `.env.example`:

| Variable | Uso observado |
| --- | --- |
| `CURSEFORGE_API_KEY` | Acceso del backend a CurseForge (`src/addons.ts`). |
| `BLOB_READ_WRITE_TOKEN` | Lectura/escritura de reportes privados y operaciones de retención en Vercel Blob. |
| `DIAGNOSTICS_READ_TOKEN` | Autorización `Bearer` de lectura de reportes de diagnóstico. |
| `CRON_SECRET` | Autorización `Bearer` de los handlers de purge. |

Provisiona estos valores en el entorno de despliegue correspondiente (y localmente solo desde un archivo ignorado, si hace falta); no los incluyas en comandos registrados, documentación, logs ni Git. `.env.example` enumera nombres sin valores; no es un almacén de secretos. No se ha confirmado por inspección de este documento la configuración del proyecto Vercel ni el estado/retención real del Blob.

Comandos habituales de Vercel no están versionados como scripts en este repositorio; por tanto, el método de publicación y sus opciones deben seguir el proyecto Vercel autorizado. Antes de un release, ejecuta las comprobaciones documentadas en [pruebas](testing.md), revisa variables y build logs, y comprueba endpoints/crons después del despliegue. No hay evidencia de un despliegue realizado.

## Sincronización de datos con dispositivo

`tools/sync_wow_to_device.sh` no es un paso de publicación de APK. Inspección estática de sus líneas 25–50 muestra que sincroniza el contenido de `Data/` vía ADB y **elimina del dispositivo los archivos de `Data/` que no existen en el origen**; luego copia `.build.info`, `.flavor.info` y, según versión/`FORCE_EXE`, el ejecutable ARM64. `WOW_SRC` y `WOW_DST` cambian las rutas. No se ejecutó. Verifica origen, dispositivo seleccionado y destino antes de usarlo: una ruta equivocada puede eliminar datos del juego del dispositivo.

## Evidencia

**Implementado (inspección estática):** configuración de variantes, firma condicional y despliegue Vercel declarado. **Pendiente:** build firmado, revisión del APK final, configuración de secretos y despliegue comprobado. No inferir publicación ni pruebas de smoke por la sola existencia de configuración.
