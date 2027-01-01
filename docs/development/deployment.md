# Compilación de entrega y despliegue

Esta guía documenta rutas de publicación y sus verificaciones conocidas. Los pasos dependen de credenciales y cuentas que deben mantenerse fuera del repositorio.

## APK Android

Desde la raíz, configura JDK 17 y Android SDK 36 conforme a [puesta en marcha](getting-started.md), prepara los componentes necesarios y construye:

```bash
./gradlew assembleModernRelease
```

Gradle declara la variante `modern` ARM64 en `app/build.gradle.kts`. **Primera compilación verificada (2 de diciembre de 2026):** `./gradlew assembleModernRelease` terminó `BUILD SUCCESSFUL` (55 tareas, 11 ejecutadas y 44 actualizadas). El APK inicial Gradle `app/build/outputs/apk/modern/release/app-modern-release.apk` medía 403.842.183 bytes, SHA-256 `d1e51fd84864c581fc49f738ac7c38dd9871abe53fe25fc87f8c16a4a4c2301a`; `aapt2` confirmó paquete `app.wowforever.mali`, versionCode 240, versionName 0.0.4, etiqueta `Realmdeck` y ausencia de `debuggable`. El asset público `Realmdeck-Android-0.0.4.apk` es una copia manual del artefacto, renombrada con Python `shutil`; no se cambió `outputFileName` de Gradle. No se instaló ni probó visualmente en un móvil.

**Regeneración limpia del mismo 0.0.4 (2 de diciembre de 2026):** se eliminaron únicamente los intermediarios de merge/compress de assets de `modernRelease`, que conservaban dos Proton ya ausentes de las fuentes. `./gradlew --no-build-cache assembleModernRelease` terminó `BUILD SUCCESSFUL` (55 tareas, 4 ejecutadas). El APK resultante mide **183.435.791 bytes (174,94 MiB)**, SHA-256 `d2d7eb2269bb6abef2e0a141a8ec18178a8552808a75f668a0c6bc9ebd907c80`. Comparado con el original, solo faltan `assets/bundled_components/proton-11.0-90624-arm64ec.wcp` y `assets/bundled_components/proton-11.0-2-arm64ec-sdk28.wcp`; las 731 entradas restantes conservan su contenido. `apksigner verify` y `aapt2` confirmaron la misma firma, paquete, versión 0.0.4, versionCode 240 y ABI ARM64, sin `debuggable`. No se cambiaron fuentes ni se probó en un móvil.

Para repetir esa regeneración desde la raíz cuando los WCP eliminados aún estén en los intermediarios de `modernRelease`, se limpiaron únicamente estos directorios antes de construir:

```bash
rm -rf app/build/intermediates/assets/modernRelease/mergeModernReleaseAssets/ \
  app/build/intermediates/compressed_assets/modernRelease/compressModernReleaseAssets/
./gradlew --no-build-cache assembleModernRelease
```

Tanto debug como release usan la firma `release` de `app/keystores/keystore.properties` si existe; contiene `storeFile`, `storePassword`, `keyAlias` y `keyPassword`. No publiques ese archivo ni sus valores. Si no existe, ambas variantes usan la clave debug: no es una firma de publicación estable ([configuración](../../app/build.gradle.kts#L91-L102)). APKs firmados con claves distintas no pueden actualizarse entre sí sin desinstalación, con pérdida de datos locales potencial. Revisa identidad de paquete, versión y firma del APK antes de distribuirlo. **Para 0.0.4:** al no existir ese archivo de propiedades se usó la clave debug existente. `apksigner verify` fue correcto y el certificado SHA-256 `2b082e8200e066e665f73e71f547f827d6674634298024cb0b823be22adb242b` coincidió con el APK público 0.0.3 comprobado; no se configuró ni se debe describir como firma release independiente.

La publicación pública de APK se realiza en el repositorio separado [apazosg/Realmdeck-Android](https://github.com/apazosg/Realmdeck-Android), no desde este repositorio privado. **Verificado el 2 de diciembre de 2026:** se publicó el release regular `v0.0.4`, [Realmdeck 0.0.4](https://github.com/apazosg/Realmdeck-Android/releases/tag/v0.0.4), con el asset [Realmdeck-Android-0.0.4.apk](https://github.com/apazosg/Realmdeck-Android/releases/download/v0.0.4/Realmdeck-Android-0.0.4.apk). La API `latest` del repositorio Realmdeck y su alias histórico devolvieron 0.0.4 y el asset esperado; nombre, tamaño y digest SHA-256 coincidieron, y la descarga pública anónima respondió HTTP 206 a una petición Range. El tag apunta al repositorio público de documentación/releases, no al código fuente privado. Esto verifica publicación y descarga, no instalación ni funcionamiento en dispositivo.

**Sustitución del asset verificada el mismo día:** se reemplazó el APK por el artefacto limpio de 174,94 MiB, sin crear 0.0.5. El nuevo asset tiene ID `824107032`; la API del release y `latest` devuelven su tamaño y digest correctos. Se conservaron el release ID `466807263`, el tag y su referencia, las notas, fecha de publicación, nombre y enlace de descarga. La descarga anónima completa devolvió HTTP 200 y SHA-256 idéntico al APK limpio. Al mantenerse la versión, las instalaciones que ya tengan 0.0.4 no recibirán un aviso de actualización nuevo.

**Release público RealmDeck Vanilla 0.3.1 (29 de diciembre de 2026):** el flujo `Vanilla release` de GitHub Actions falla en «Prepare bundled Mali components» (`tools/build_dxvk_upstream.sh` exige `LLVM_MINGW_DIR`), también falló para v0.3.0, así que la release se construyó y publicó en local. `versionCode` 249 / `versionName` 0.3.1; `./gradlew :realmdeck-vanilla:assembleModernRelease --offline` terminó `BUILD SUCCESSFUL` y el APK firmado (`apksigner` certificado `CN=RealmDeck Vanilla`, `aapt2` package `app.realmdeck.vanilla` 0.3.1) se subió como `RealmDeck-Vanilla-0.3.1.apk` (196 577 162 bytes, SHA-256 `f6e5832a7a3bd32299cd8fd1a5f1f0bc6a634a4882cfd09cdd9ba51636817555`) con su `.sha256`, mediante `gh release create v0.3.1` (primero quedó como draft si la subida agota el tiempo; se comprobó el estado de los assets y se publicó con `gh release edit --draft=false`). Verificado: el release aparece como `Latest`, la descarga anónima responde 302 → 200 con `content-length` 196 577 162. Las notas publicadas fueron las aprobadas por el usuario. **Prueba en dispositivo (29 de diciembre de 2026, Poco x8 pro max vía adb inalámbrico):** 0.3.1 instalada con `adb install -r` sobre 0.2.1; se renombró `WoW.exe` a `WoW.exe.bak` y se apartó `addons-sources.override.json`, se pulsó DOWNLOAD y la descarga se completó: trajo `addons-sources.override.json` del servidor (15381 bytes, SHA-1 `366f9d8c…`, que no coincide con el manifest) y `WoW.exe` (SHA-1 `1707f3b1…`, coincide con el manifest). Los archivos de prueba se limpiaron (`WoW.exe.bak` y `.orig` eliminados) y el cliente quedó con el contenido actual que sirve octowow.st.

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

## Web pública

La landing pública está en **https://realmdeck.fyi**. Su fuente es `services/backend/public/index.html` y su alcance se especifica en [spec 009](../../specs/009-public-website/spec.md). Para previsualizarla localmente: `python3 -m http.server 4180 --bind 127.0.0.1 --directory services/backend/public` desde la raíz.

La publicación usa el proyecto estático **`realmdeck-website`** del equipo Vercel `pelele`, separado de `wow-forever-mali-backend`. Se copia únicamente el HTML a `/tmp/opencode/realmdeck-website/` y se ejecuta Vercel CLI desde ese staging, con `deploy --prod --project realmdeck-website --scope team_M2INh0gFsnaiDqpfqVOHqz97 --yes`. Para actualizar la web debe copiarse otra vez el HTML antes del deploy; no se despliega `services/backend/` ni se incluyen sus archivos de entorno. Alias público alternativo: https://realmdeck-website.vercel.app.

**Publicación inicial verificada el 2 de diciembre de 2026:** despliegue `dpl_H4MSiP6Ch1oHmwfB4eY8cKBAVyPJ` en estado `READY`, dominio confirmado por Vercel como `configured-correctly`, acceso HTTPS anónimo HTTP 200 y certificado válido (`Verify return code: 0`). El HTML de esa publicación coincidió con el local, SHA-256 `c15c5fe34b0e4dd965ece739064a711f8583eb14aeb5d5140568e23080eb7a5c`; incluía la descarga 0.0.4 y el disclaimer independiente/no oficial, sin las menciones excluidas. La URL inmutable específica del deployment exige autenticación Vercel; los dos dominios públicos anteriores no.

**Actualización del mismo día:** se añadió «Support on Ko-fi» junto a la descarga, con destino `https://ko-fi.com/realmdeck`. Despliegue `dpl_8XSbdMKTUTrFJyXww8NDWF4UDiET`, `READY`; HTTPS anónimo HTTP 200 y HTML idéntico al local, SHA-256 `01396d1125b4d6dde6fd978477475ebbc01f727b94b89022c7a9556eab21d61f`. Chromium/CDP contra el dominio público a 390×844 y 1440×1000 confirmó enlace visible, URL correcta y ausencia de desbordamiento horizontal.

**Ajuste tras sustituir el APK:** se cambió únicamente el tamaño mostrado, de ~385 a ~175 MiB. Despliegue `dpl_7p4fCKS5BD9BKR6TYN2a9S5M9hhy`, `READY`; HTTPS anónimo HTTP 200 y HTML idéntico al local, SHA-256 `9d926b7fa3323d853f2f6587bb77746be74da37bdbaa3a6b29e22bfbe0be39a8`. Los enlaces de descarga 0.0.4 y Ko-fi permanecen intactos; no se desplegó el backend.

**Actualización para incluir RealmDeck Vanilla (25 de diciembre de 2026):** se actualizó `services/backend/public/index.html` para presentar Realmdeck (WoW Forever, Classic Forever y Forever Plus) y RealmDeck Vanilla (Vanilla 1.12 · OctoWoW), con ambos APK 0.1.0, funciones actuales y referencia a Pixel 10a y POCO X8 Pro Max. La spec 009 amplía FR-03 por decisión del usuario. Se copió únicamente el HTML a `/tmp/opencode/realmdeck-website/` y se publicó con `vercel deploy --prod --project realmdeck-website --scope team_M2INh0gFsnaiDqpfqVOHqz97 --yes`: deployment `dpl_DqBvbCkZJmHQq18d9Qd7nMBQjLX5`, `READY`, alias `https://realmdeck.fyi`. HTTPS anónimo HTTP 200, certificado válido y HTML público idéntico al local (SHA-256 `b10130db6c4be5c66ba8a09309adc7b38797c7fe20af3e4f453b00165a1a5d1e`). Chromium/CDP en vivo a 390×844, 320×700 y 1440×1000 confirmó dos tarjetas de versión, dos CTA visibles, ocho funciones, sin desbordamiento horizontal ni enlaces vacíos. No se desplegó el backend ni se tocaron DNS o correo.

**Actualización de la web a Vanilla 0.3.0 (29 de diciembre de 2026):** la web seguía anunciando Vanilla 0.1.0 del 25 de diciembre mientras `RealmDeck-Vanilla` ya publicó 0.2.1 y 0.3.0 (28 de diciembre). Se actualizó `services/backend/public/index.html` a Vanilla 0.3.0 (~188 MiB, `RealmDeck-Vanilla-0.3.0.apk`, asset de 196 574 010 bytes verificado por HTTP 200) y se dio más peso a Vanilla: CTA principal en el hero, sección propia `#vanilla` con las novedades de 0.3.0 (tracker de misiones interactivo de Questie-Octo, AutoSell/AutoRepair y toques refinados), tarjeta Vanilla primero en `#versions`, enlace «Vanilla» en la navegación y texto actualizado de Addons/UI móvil. Se copió solo el HTML a `/tmp/opencode/realmdeck-website/` y se publicó con `vercel deploy --prod --project realmdeck-website --scope team_M2INh0gFsnaiDqpfqVOHqz97 --yes`: deployment `https://realmdeck-website-jp9dxrj6y-pelele.vercel.app` (`READY`, producción actual), alias `https://realmdeck.fyi`. HTML público idéntico al local, SHA-256 `6f3e6bb6bc03f8bfdb623f156d5bbe247442cdbd49d3dc9fc0030f3c90efb5f0`. Chromium/CDP en vivo a 390×844, 320×700 y 1440×1000: sin desbordamiento horizontal, sin enlaces vacíos y los tres botones de descarga apuntando a `v0.3.0/RealmDeck-Vanilla-0.3.0.apk` y `v0.1.0/Realmdeck-Android-0.1.0.apk`. No se desplegó el backend ni se tocaron DNS o correo.

**Actualización de la web a Vanilla 0.3.1 (29 de diciembre de 2026):** tras publicar `v0.3.1`, `services/backend/public/index.html` pasó a anunciar 0.3.1 (~188 MiB, asset 196 577 162 bytes, URL de descarga verificada 302 → 200), con las etiquetas de la sección `#vanilla` y de la tarjeta de versiones actualizadas a «Latest 0.3.1»; el resto del contenido no cambió. Se copió solo el HTML a `/tmp/opencode/realmdeck-website/` y se publicó con `vercel deploy --prod --project realmdeck-website --scope team_M2INh0gFsnaiDqpfqVOHqz97 --yes`: deployment `https://realmdeck-website-f59woy11a-pelele.vercel.app` (`READY`, producción), alias `https://realmdeck.fyi`. HTML público idéntico al local, SHA-256 `77b35e72fa9eea3f6101202c2d0f678ada48eab38c4bbeda0341311b6f7fdc36`. Render local con chrome-headless-shell y Chromium/CDP en vivo a 390×844, 320×700 y 1440×1000: sin desbordamiento horizontal, sin enlaces vacíos y los tres botones de descarga en 0.3.1/0.1.0. No se desplegó el backend ni se tocaron DNS o correo.

**Actualización de la web a Vanilla 0.4.0 (30 de diciembre de 2026):** tras publicar `v0.4.0` (estable), `services/backend/public/index.html` pasó a anunciar 0.4.0 (~189 MiB, asset 198 426 327 bytes, URL de descarga verificada 302 → 200), con etiquetas «Latest 0.4.0», fecha 30 de diciembre y textos de funciones actualizados (controles táctiles en pantalla desplegada y cualquier render scale, descargas reanudables, selector de driver GPU). Se copió solo el HTML a `/tmp/opencode/realmdeck-website/` y se publicó con `vercel deploy --prod --project realmdeck-website --scope team_M2INh0gFsnaiDqpfqVOHqz97 --yes`: deployment `https://realmdeck-website-8w1hemg9p-pelele.vercel.app` (`READY`, producción), alias `https://realmdeck.fyi`. HTML público idéntico al local, SHA-256 `920fb2268145589304e4c7106a4462cd922453f2f6037f5962ce049d9a59cdb3`. Render local con `chrome-headless-shell` a 390×844, 320×700 y 1440×1000: sin desbordamiento horizontal, sin enlaces vacíos y los tres botones de descarga en 0.4.0/0.1.0. No se desplegó el backend ni se tocaron DNS o correo.

En Porkbun se sustituyó únicamente el ALIAS de parking del dominio raíz por los registros A recomendados por Vercel, `216.198.79.1` y `64.29.17.1`, TTL 600. La comparación de las capturas `/tmp/opencode/realmdeck-dns-before.json` y `realmdeck-dns-after.json` confirma que NS, wildcard y registros de correo permanecieron idénticos. No se añadió `www`, no se desplegaron las API y no se cambió la configuración del backend.

## Sincronización de datos con dispositivo

`tools/sync_wow_to_device.sh` no es un paso de publicación de APK. Inspección estática de sus líneas 25–50 muestra que sincroniza el contenido de `Data/` vía ADB y **elimina del dispositivo los archivos de `Data/` que no existen en el origen**; luego copia `.build.info`, `.flavor.info` y, según versión/`FORCE_EXE`, el ejecutable ARM64. `WOW_SRC` y `WOW_DST` cambian las rutas. No se ejecutó. Verifica origen, dispositivo seleccionado y destino antes de usarlo: una ruta equivocada puede eliminar datos del juego del dispositivo.

## Evidencia

**Verificado:** backend de telemetría en producción, compilación y publicación del APK Android 0.0.4 y web pública por HTTPS (evidencia arriba). **Pendiente:** prueba del APK 0.0.4 en un móvil y comprobación de voz de extremo a extremo.

**Actualización de la web a Vanilla 0.4.1 (31 de diciembre de 2026):** tras publicar `v0.4.1` (estable, 260), `services/backend/public/index.html` pasó a anunciar 0.4.1 (~189 MiB, asset 198 460 403 bytes, URL de descarga verificada 302 → 200), etiquetas «Latest 0.4.1», fecha 31 de diciembre y textos de funciones/cabecera con el soporte inicial de controles de clase (formas de druida, mascotas, tótems). Render local con `check_layout.sh` a 390×844, 320×700 y 1440×1000: sin desbordamiento, `empty=0` y tres botones (Vanilla 0.4.1 ×2, Realmdeck 0.1.0). Publicado solo el HTML en `realmdeck-website`: deployment `https://realmdeck-website-dar1lgw1y-pelele.vercel.app` (`READY`, producción), alias `https://realmdeck.fyi`; HTML público idéntico al local, SHA-256 `ad1020408e8b34520c7d48687ec8affc9c7d34a1fa78744179926b8bf571b40e`. No se desplegó el backend ni se tocaron DNS o correo.

**Reemplazo del asset de Vanilla 0.4.1 con el menú de atajos agrupado (31 de diciembre de 2026):** el grupo de atajos táctiles (Personaje / Mundo / Ajustes, con el botón Talentos) estaba solo como WIP sin commitear en `Touch.lua`, así que el APK estable 260 no lo llevaba. Se commiteó (`685a0ca`), se subió el versionCode a 261 manteniendo `versionName = 0.4.1` (`dece76c`, README `b63c84e`), se recompiló en `main` (198 460 811 bytes, SHA-256 `13c97bdb33bf1dafd584cba3cf0b1c0953725b697cae346dc2fa639f36568998`, 505 tests) y se **reemplazó la release `v0.4.1`** en vez de publicar una 0.4.2 beta: `main` y el tag `v0.4.1` movidos a `b63c84e` (force-push del tag), assets subidos con el mismo nombre (`RealmDeck-Vanilla-0.4.1.apk` + `.sha256`) y notas editadas con la sección «New: grouped touch shortcuts» y el SHA nuevo. Verificado: digest del asset en GitHub == SHA local, `/releases/latest` sigue en v0.4.1 con el digest nuevo, descarga anónima 302 → 200 con `content-length: 198460811` y el `.sha256` público coincide. `realmdeck.fyi` no necesitó cambios (misma versión, ~189 MiB y mismas URLs). Ojo: `gh release upload archivo#nombre` solo cambia la etiqueta, no el nombre del asset; hay que subir un fichero que ya se llame `RealmDeck-Vanilla-0.4.1.apk`.

**Actualización de la web a Vanilla 0.4.2 (1 de enero de 2027):** tras publicar `v0.4.2` (estable, 270), `services/backend/public/index.html` pasó a anunciar 0.4.2 (~204 MiB, asset 213 876 539 bytes, URL de descarga verificada 302 → 200), etiquetas «Latest 0.4.2», fecha 1 de enero y textos de funciones actualizados (ruedas de clase compactas para druida, mascotas y tótems con colocación por defecto más pequeña, interruptor del límite de 60 FPS, drivers actualizados y UI de Ajustes renovada). Render local con `check_layout.sh` a 390×844, 320×700 y 1440×1000: `scrollWidth` ≤ viewport, `empty=0` y tres botones (Vanilla 0.4.2 ×2, Realmdeck 0.1.0). Publicado solo el HTML en `realmdeck-website`: deployment `https://realmdeck-website-3mvsovvhf-pelele.vercel.app` (`READY`, producción actual), alias `https://realmdeck.fyi`; HTML público idéntico al local, SHA-256 `c9fee320b845c885291b9cf6ef591931c8a343459f25ce114079deb1688be0b0`. No se desplegó el backend ni se tocaron DNS o correo.

**Autoactualización de la web desde GitHub (1 de enero de 2027):** la landing incluye un script inline que consulta `https://api.github.com/repos/apazosg/RealmDeck-Vanilla/releases/latest` y `.../Realmdeck-Android/releases/latest` (caché de sesión 15 min) y actualiza en el DOM las versiones (`data-ver`), fechas (`data-date`), tamaños (`data-size`), enlaces de descarga (`data-dl`, al asset `.apk` del release) y notas (`data-notes`). Los valores estáticos de 0.4.2 / 0.1.0 quedan como fallback si la API falla; ya no hace falta editar versiones, fechas, tamaños ni URLs en cada release (solo el texto de novedades si se quiere). Verificado con chrome-headless-shell: una copia local con fallback falso (0.0.0) se reescribió a 0.4.2, 1 de enero de 2027, ~204 MiB y la URL de `v0.4.2/RealmDeck-Vanilla-0.4.2.apk`. Publicado con `vercel deploy --prod --project realmdeck-website --scope team_M2INh0gFsnaiDqpfqVOHqz97 --yes`: deployment `https://realmdeck-website-78hd1irjc-pelele.vercel.app` (`READY`, producción actual, `dpl_5f7Mnwjkx1sXmXeSnaWYqz83Ednn`), alias `https://realmdeck.fyi`; HTML público idéntico al local, SHA-256 `b9819797f4f783d0497cac9770af037c86452f44913450d5824277751f12fa96`. Render local a 390×844, 320×700 y 1440×1000 sin desbordes ni enlaces vacíos. No se desplegó el backend ni se tocaron DNS o correo.
