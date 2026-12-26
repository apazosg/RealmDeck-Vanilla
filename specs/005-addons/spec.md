# 005 — Add-ons

**Estado:** baseline descriptivo de implementación observada; no constituye requisito aprobado.

## Objetivo y alcance

Describir inventario y operación local de add-ons bajo `_forever_/Interface/AddOns`, junto con importación ZIP, CurseForge y catálogo WowUp/GitHub. No implica compatibilidad de un add-on concreto con la versión del juego.

## Comportamiento implementado (inspección estática)

`ForeverAddons.Store` administra estado local/journal bajo `Interface/.forever-addons`; lista, habilita/deshabilita, desinstala e instala paquetes ZIP local/remotos. Las operaciones del servicio se serializan por raíz en mutex e I/O. Importación local copia URI a ZIP temporal antes de instalar. CurseForge calcula dependencias, detecta ciclos y las instala en orden; WowUp resuelve release/asset. La instalación extrae a staging y publica mediante transacción; detecta conflictos con carpetas ocupadas. Inventario y recuperación comprueban transacción pendiente.

Las estructuras `Addon` y `PackageMetadata` contienen identificador/título/versión/folders y, según fuente, IDs de proyecto/archivo, dependencias y fuente. Se reconocen `curseforge`, `wowup` y `local`. Los errores se clasifican como conflictos, dependencia faltante/ciclo, archivo, ruta/estado inseguro, compatibilidad o fallos del backend.

## Validaciones y casos límite

Validaciones/límites efectivos: el proxy CurseForge acepta búsquedas GET con query 1–100 caracteres e índice 0–10,000; devuelve páginas de hasta 20, requiere `CURSEFORGE_API_KEY`, limita concurrencia a 4, JSON de upstream a 2 MiB y operaciones upstream a 12 s; ruta de descarga permite 45 s. Sólo distribuciones permitidas se listan. El archivo instalable debe ser release estable, disponible, no server pack, tener compatibilidad exacta WoW Forever `1.60.1` y version-type id único, SHA-1 de 40 hex, nombre/tamaño positivo, dependencias parseables; devuelve newest file ID. URLs HTTPS se restringen a hosts ForgeCDN listados y redirección de CDN al host mediafilez validado; stream exige tamaño declarado/recibido igual al esperado. Cliente valida SHA-1 descargado y permite hasta tres hops de redirect.

WowUp consulta búsqueda con `limit=10`, admite solo source GitHub, valida releases estables con `game_type=forever` e interfaz `16001`, contempla hasta 1000 releases/assets y 100 version tags en parseo. Sus conexiones usan connect/read timeout 20 s, JSON de hasta 2 MiB y deadline de lectura 60 s. Asset debe declarar tamaño >0 y digest `sha256:` de 64 hex; download chequea tamaño/hash y hasta tres redirects (GitHub → release-assets/objects), sin auth/cookies. El ZIP de instalación requiere archivo no-symlink con al menos 22 bytes, formato/CRC central-directory legibles, carpetas top-level con TOC; TOC está limitado a 256 KiB, depth de árbol 32, estado local 1 MiB, máximo 10,000 entradas; carpetas no pueden ser Blizzard_*, traversal/separadores/control chars ni symlink. WowUp exige `Interface == 16001` y dependencias del TOC presentes/activadas en fuente WowUp o incluidas. No se encontró límite total del ZIP descargado/local distinto del tamaño esperado del archivo remoto.

Inventario inicial: `find app/src/test` no encontró pruebas addon locales ni se encontró una suite backend. No se ejecutaron tests en esa preparación; el seguimiento BL-005 posterior se registra a continuación.

## Criterios de caracterización (no requisitos aprobados)

| Dado / Cuando | Entonces observado en código | Referencia |
|---|---|---|
| CurseForge busca `/api/addons/search?query=...&index=...` | hasta 20 proyectos elegibles con allowModDistribution; búsqueda no asegura compatibilidad; endpoint `/file` selecciona archivo release compatible exacto, con dependencias requeridas, tamaño y SHA-1. | [rutas backend](../../services/backend/src/addons.ts#L315-L365), [API client](../../app/src/main/java/app/gamenative/ui/screen/wow/addons/ForeverAddonsApi.kt#L70-L105). |
| CurseForge descarga ZIP / URL, longitud o SHA-1 no concuerdan | backend corta exceso/rechaza longitud errónea; cliente borra temporal y falla si longitud/hash calculados no coinciden. | [download backend](../../services/backend/src/addons.ts#L368-L426), [download cliente](../../app/src/main/java/app/gamenative/ui/screen/wow/addons/ForeverAddonsApi.kt#L107-L169). |
| WowUp selecciona release estable de Forever y ZIP con SHA256 disponible | parsea asset de GitHub verificado; el Store rechaza TOC que no indique interface 16001 o dependencias externas no instaladas/activadas. | [WowUp API](../../app/src/main/java/app/gamenative/ui/screen/wow/addons/ForeverWowUpApi.kt#L26-L58), [Store TOC](../../app/src/main/java/app/gamenative/ui/screen/wow/addons/ForeverAddons.kt#L334-L365). |

Resultados de estos escenarios son **Implementado (inspección estática)**, no ejecución del backend/remotos.

## Evidencias y pendientes

- [`ForeverAddons`](../../app/src/main/java/app/gamenative/ui/screen/wow/addons/ForeverAddons.kt#L22-L106): modelo, rutas y mutaciones/install; extraction, CRC/estructura y validadores líneas 243–365, path/estado/límites 379–468.
- [`ForeverAddonsService`](../../app/src/main/java/app/gamenative/ui/screen/wow/addons/ForeverAddonsService.kt#L16-L196); [`ForeverAddonsScreen`](../../realmdeck-forever/src/main/java/app/gamenative/ui/screen/wow/addons/ForeverAddonsScreen.kt#L121-L274); API [CurseForge client](../../app/src/main/java/app/gamenative/ui/screen/wow/addons/ForeverAddonsApi.kt#L17-L203), [WowUp](../../app/src/main/java/app/gamenative/ui/screen/wow/addons/ForeverWowUpApi.kt#L14-L229), backend [handlers](../../services/backend/api/addons/search.ts#L1-L5), [file](../../services/backend/api/addons/file.ts#L1-L5), [download](../../services/backend/api/addons/download.ts#L1-L5), lógica compartida [`services/backend/src/addons.ts`](../../services/backend/src/addons.ts#L1-L427).
- **Pendiente:** verificar disponibilidad/validez en upstream vivo y compatibilidad de add-ons concretos; las reglas documentadas son la lógica actual, no certificación externa.
- **Inferido:** la ubicación por flavor hace que el inventario pertenezca a esta instalación de cliente.

## BL-005 — Protección focalizada de la búsqueda backend

Autorización posterior: «seguimos con los que nos quedan por cerrar?». Se acota a caracterizar el contrato existente de `/api/addons/search`, sin alterar producción ni ampliar la cobertura a otras rutas.

- **FR-01:** proteger respuesta válida, proyección/filtrado y paginación de `routeAddonSearch`, incluidos parámetros enviados a upstream.
- **FR-02:** proteger los rechazos de método, query, índice y configuración, y los errores de transporte/paginación upstream existentes.
- **FR-03:** ejecutar las pruebas localmente y desde el comando compartido, sin dependencias nuevas ni servicios reales.

| Aceptación | Requisito | Comprobación |
|---|---|---|
| AC-01 | FR-01 | Búsqueda válida devuelve proyectos permitidos e índices correctos; fetch capturado recibe query recortada, parámetros y clave de prueba. |
| AC-02 | FR-02 | Método, query, índice y clave inválidos devuelven 405/400/400/503 y no llaman a fetch. |
| AC-03 | FR-02 | Fetch rechazado y paginación inconsistente devuelven 502 con los códigos existentes. |
| AC-04 | FR-03 | `npm test` y `npm run typecheck` pasan; el comando compartido incorpora las pruebas sin modificar las selecciones JVM/Rust. |

**Diseño:** `node:test` y `node:assert/strict` en un único archivo `.mjs` importan la salida del build TypeScript existente. Se usan las opciones `apiKey`/`fetcher` ya disponibles en [la ruta](../../services/backend/src/addons.ts#L315-L347), captura mínima de respuesta y `Response` nativa. Las aserciones sobre fetch se realizan fuera del doble para evitar que el manejo de errores upstream las oculte. No hay cambios HTTP, de persistencia, cliente, dependencias o configuración del compilador.

**Tareas:** registrar este alcance; añadir siete escenarios y el comando npm; incorporarlo a `tools/check.sh`; ejecutar pruebas/typecheck y registrar resultados y límites. La persistencia/idempotencia de Blob y la autorización de otros endpoints quedan fuera de este contrato de búsqueda.

**Verificado en ejecución:** tareas completadas. Desde `services/backend/`, `npm test` compiló con TypeScript 5.9.3 y aprobó **7 pruebas, 0 fallos y 0 omitidas** con Node 26.7.0/npm 11.19.0; `npm run typecheck` terminó con código 0. Logs: `/tmp/opencode/bl005-tests.log` y `/tmp/opencode/bl005-typecheck.log`. `bash -n tools/check.sh` pasó; no se repitieron JVM/Rust ni CI remoto para esta incorporación. La lógica de producción y los lockfiles permanecen intactos. Esto no valida CurseForge real, archivos descargados, Blob, diagnósticos ni despliegue.

## OctoWoW catalog and RealmDeck Vanilla add-ons (012)

**Implemented (static inspection); device/live-catalog validation pending.** The Vanilla screen is separate from the Forever CurseForge/WowUp flows:

- `VanillaAddonsScreen` fetches the JSON catalog from `https://octowow.st/api/addons.json`, lists installed add-ons, and supports search and sorting. Git URLs must use HTTPS on `github.com` or `git.octowow.st`. [`VanillaAddonsScreen`](../../realmdeck-vanilla/src/main/java/app/gamenative/ui/screen/wow/addons/VanillaAddonsScreen.kt).
- Installing or updating a catalog entry resolves the configured branch commit through Git smart HTTP (`info/refs?service=git-upload-pack`), downloads the branch ZIP from the matching host, verifies it, and installs through `ForeverAddons.Store`. Installed source/commit and folders are stored in `vanilla_addon_sources` preferences. Update uninstalls the previous copy, restores a backup and original enabled state if installation fails, and re-enables disabled add-ons after reinstall. [`VanillaAddonsScreen`](../../realmdeck-vanilla/src/main/java/app/gamenative/ui/screen/wow/addons/VanillaAddonsScreen.kt).
- Local ZIP import uses the shared store; the internal `RealmDeckVanilla` folder cannot be replaced. Questie-Octo is installed from bundled assets (`vanilla/addons/Questie-Octo`) during launch preparation and add-on screen refresh and is enabled by default; it is not fetched from the catalog. [`WowLaunchPreparation`](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt), [`VanillaAddonsScreen`](../../realmdeck-vanilla/src/main/java/app/gamenative/ui/screen/wow/addons/VanillaAddonsScreen.kt).
- The Vanilla screen does not use the CurseForge proxy or backend `src/addons.ts`. Full scope: [012](../012-realmdeck-vanilla/spec.md).
