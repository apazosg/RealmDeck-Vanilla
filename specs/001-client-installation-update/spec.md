# 001 — Instalación y actualización del cliente

**Estado:** baseline descriptivo de implementación observada; no constituye requisito aprobado.

## Objetivo y contexto

Caracterizar cómo el launcher localiza, instala y actualiza el cliente Windows ARM64 de WoW Forever. El almacenamiento seleccionado por el usuario funciona como raíz del juego; el producto actual se identifica como `wowf` y se mantiene compatibilidad de detección con el beta legado `wow_classic_beta`.

## Alcance observado y límites

- Incluye detección del directorio, lectura de `.build.info`, comprobación de versión y sincronización CDN del cliente.
- No define elegibilidad comercial de cuentas, disponibilidad futura de Blizzard/CDN ni éxito de ejecución/juego. No prescribe una estrategia nueva de actualización.

## Comportamiento implementado (inspección estática)

`GamePath` conserva ruta elegida existente; si no, busca las ubicaciones predeterminadas y prefiere `wowf` sobre beta. Estado listo exige ejecutable `Wow-ARM64.exe` bajo `_forever_`, datos en `Data`, producto `wowf` y acceso de almacenamiento. Identifica instalación beta para transición y rechaza instalación de otro producto reconocido. La selección de carpeta puede resolver raíz en carpeta, padre o subcarpetas conocidas.

`WowClientDownloader` interpreta el `.build.info` separado por `|`, identifica builds activos y `Product`, consulta patch endpoint HTTP `/wowf/versions` y `/wowf/cdns`, y decide actualización por versión/build key. Descarga índices/configuraciones y objetos BLTE del CDN, excluye arquitectura `x86_64`, escribe archivos verificados de forma atómica y actualiza el registro local. La descarga requerida al preparar lanzamiento ocurre si falta el ejecutable; la UI también expone instalación/comprobación/actualización. El beta comparte datos; no se afirma que cualquier estado parcial del beta se migre correctamente.

Entradas/salidas: raíz de juego y metadatos locales; respuesta de patch/CDN; árbol de archivos instalado, `.build.info` y callbacks de estado. Errores de lectura, producto incorrecto, falta de respuesta/filas/claves u objetos CDN pueden devolver `null` o lanzar error en instalación; la UI comunica el estado/error.

## Reglas y restricciones comprobables

- Identificadores: `wowf`, `_forever_`, `Wow-ARM64.exe`, `.build.info`; beta: `wow_classic_beta`, `_classic_beta_`.
- Descargas patch usan timeouts connect/read 5 s y call 6 s; índices CDN usan 8 hilos.
- No se inspeccionó ejecución ni se afirma SLA, compatibilidad universal, tamaño o tiempo de descarga.

## Criterios de caracterización (no requisitos aprobados)

| Dado / Cuando | Entonces observado en código | Referencia |
|---|---|---|
| `.build.info` de instalación multijuego con fila activa `wowf` / `readBuildInfo` | devuelve fila/version de `wowf`; con producto ajeno, `checkVersion` devuelve `null`. | [WowClientDownloaderTest](../../app/src/test/java/app/gamenative/ui/screen/wow/WowClientDownloaderTest.kt), `readBuildInfo_selectsForeverFromMultiGameInstall`, `checkVersion_rejectsWrongProduct`. |
| beta legado sin `wowf` / `GamePath.status` | registra beta disponible y determina instalación requerida en vez de considerarla lista (`isReady` requiere producto `wowf`). | [`GamePath.Status`](../../realmdeck-forever/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt#L1024-L1046); test `installedProducts_listsBetaWhenForeverMissing` del mismo archivo de test anterior. |
| Hay fila beta europea / `upsertBuildInfo` añade fila Forever | conserva filas previas y utiliza branch `eu` en fila `wowf`. | mismo test, `upsertBuildInfo_addsForeverRowAndKeepsBetaRegion`. |

Estos tests existentes son **Implementado (inspección estática)**, no ejecutados en esta preparación; no caracterizan CDN real. La transición del beta y preservación de región son comportamientos observados, no política de migración aprobada.

## Evidencias e inconsistencias

- **Implementado (inspección estática):** [`GamePath`](../../realmdeck-forever/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt#L1019-L1076); flujo UI de instalación/actualización: mismo archivo, alrededor de líneas 300–380 y 640–770; [`prepareLaunch`, extraído en BL-008](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt#L34-L97).
- **Implementado (inspección estática):** [`WowClientDownloader`](../../app/src/main/java/app/gamenative/ui/screen/wow/WowClientDownloader.kt#L21-L40), comprobación remota y estructura de resultado, líneas 54–140; métodos `install`, `updateGame`, `download`, `syncClient`, `writeVerified`, `upsertBuildInfo` en líneas 151–318.
- **Pendiente:** comportamiento de CDN con errores reales, continuidad/reanudación en dispositivo y compatibilidad de cada build ARM64.
- **Inferido:** criterios de `GamePath.Status` son la puerta de entrada principal de la pantalla; validar cualquier cambio contra callers de `status` y `isReady`.
- La comparación de versión/build remoto decide `isOutdated`; manejo exacto de fallos CDN depende de ruta/método (no se afirma éxito de descarga desde pruebas unitarias locales).
