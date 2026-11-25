# Compilación de entrega y despliegue

Esta guía documenta rutas de publicación y sus verificaciones conocidas. Los pasos dependen de credenciales y cuentas que deben mantenerse fuera del repositorio.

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
| `SUPABASE_URL` y `SUPABASE_SERVICE_ROLE_KEY` | Acceso exclusivo del backend al esquema `wowforeverassistant`; almacena y mantiene la telemetría. |
| `DIAGNOSTICS_READ_TOKEN` | Autorización `Bearer` para lectura de diagnósticos y rendimiento. |
| `CRON_SECRET` | Autorización `Bearer` de los handlers de purge. |

Provisiona estos valores en el entorno de despliegue correspondiente (y localmente solo desde un archivo ignorado, si hace falta); no los incluyas en comandos registrados, documentación, logs ni Git. `.env.example` enumera variables de configuración; no es un almacén de secretos.

Las claves para evaluar buscadores se guardan en `services/backend/.env.local` (ignorado por Git): `TAVILY_API_KEY` para Tavily, `BRAVE_SEARCH_API_KEY` para Brave Search API y `EXA_API_KEY` para Exa Search. Son credenciales de pruebas locales; guardarlas no configura ni integra estos proveedores en producción.

Para habilitar la telemetría en un entorno nuevo, aplica primero la [migración `202611250001_telemetry_postgres`](../../services/backend/supabase/migrations/202611250001_telemetry_postgres.sql) y luego despliega el backend desde `services/backend/`. Los APK existentes no requieren cambios de URL ni actualización.

**Verificado en producción el 25 de noviembre de 2026:** migración aplicada en el proyecto Supabase `pelele` y backend desplegado en `wow-forever-mali-backend.vercel.app`. Se comprobó ingesta, reintentos sin duplicados, conflicto `409`, agregados de sesión/día y rechazo de lecturas y mantenimiento sin token. Se retiraron solo las filas sintéticas de la prueba. No se comprobó la ejecución programada de los crons. Los 1.840 objetos históricos reportados de Vercel Blob no se tocaron ni se importaron.

## Dominio y correo del asistente

El dominio `realmdeck.fyi` está en Porkbun. El proyecto global de Supabase es `pelele` y los datos de esta aplicación están en el esquema `wowforeverassistant`; Auth y su configuración SMTP son comunes al proyecto, no independientes por esquema.

### Acceso a Porkbun

Las credenciales de gestión están en `~/.local/share/opencode/secrets/porkbun.env`, fuera del repositorio y con permisos `600`:

| Variable local | Campo de autenticación de la API |
| --- | --- |
| `PORKBUN_API_KEY` | `apikey` |
| `PORKBUN_SECRET_API_KEY` | `secretapikey` |

No copies sus valores a esta documentación, al APK ni al entorno de ejecución del backend: se utilizan para gestionar el dominio, no para atender peticiones de la aplicación.

La base de la API es `https://api.porkbun.com/api/json/v3`. Las consultas realizadas usan `POST` con autenticación en el cuerpo JSON; la [referencia oficial](https://porkbun.com/api/json/v3/documentation) describe los campos de cada operación.

**Verificado el 14 de noviembre de 2026:** `ping`, `domain/listAll` y `dns/retrieve/realmdeck.fyi` respondieron HTTP 200 con `status: SUCCESS`. Se añadieron a la zona de `realmdeck.fyi` únicamente los registros de envío requeridos por Resend: `TXT resend._domainkey` (DKIM), `MX send` con prioridad 10, `TXT send` (SPF) y `CNAME rsend` (SPF/return-path). Los cuatro resuelven desde los nameservers autoritativos Porkbun y Resend los marca `verified`. Se conservaron sin cambios el ALIAS del dominio raíz, el CNAME wildcard y los cuatro NS; no se modificó el correo entrante del dominio.

### Acceso a Resend

La clave disponible es la variable `RESEND_API_KEY` del archivo `/home/adrian/dev/proyectos/gastronet/.env.local`. Su valor permanece fuera de este repositorio; esta referencia permite localizarla sin publicar la credencial.

La base de la API es `https://api.resend.com`, con autenticación mediante la cabecera `Authorization: Bearer <RESEND_API_KEY>`. Esta clave permite acceder a la API de Resend; no debe confundirse con los tokens de gestión de Supabase o Porkbun.

**Verificado el 14 de noviembre de 2026:** `GET /domains` respondió HTTP 200. Se creó `realmdeck.fyi`, ID `4abc0052-5c18-4464-85ba-e90579c824ca`, en `eu-west-1`; estado `verified`, envío habilitado y recepción deshabilitada. La cuenta también devolvió `gastronet.es` como `verified` en `eu-west-1`; no se cambiaron sus dominios, DNS, recursos ni configuración.

### Estado del correo

El proyecto Supabase global `pelele` está conectado a Resend por SMTP: `smtp.resend.com:465`, usuario SMTP `resend`, remitente `no-reply@realmdeck.fyi` y nombre `RealmDeck`. La contraseña es la clave Resend ya existente, almacenada fuera de este repositorio; no se creó otra clave. Una prueba TLS 1.3 y SMTP AUTH fue aceptada sin enviar ningún mensaje.

Las plantillas de confirmación y magic link usan el asunto «Código de acceso» y el marcador `{{ .Token }}`. Auth y estas plantillas son comunes a todo el proyecto Supabase. No se modificaron la longitud (8) ni la expiración (3600 s) del código, los límites de envío ni otros flags de Auth. No se enviaron correos reales.

## Sincronización de datos con dispositivo

`tools/sync_wow_to_device.sh` no es un paso de publicación de APK. Inspección estática de sus líneas 25–50 muestra que sincroniza el contenido de `Data/` vía ADB y **elimina del dispositivo los archivos de `Data/` que no existen en el origen**; luego copia `.build.info`, `.flavor.info` y, según versión/`FORCE_EXE`, el ejecutable ARM64. `WOW_SRC` y `WOW_DST` cambian las rutas. No se ejecutó. Verifica origen, dispositivo seleccionado y destino antes de usarlo: una ruta equivocada puede eliminar datos del juego del dispositivo.

## Evidencia

**Verificado:** backend de telemetría en producción y compilación `modernDebug` de prueba con la misma firma que el APK de prueba anterior. **Pendiente:** prueba de ese APK en un móvil y publicación de una versión Android de entrega.
