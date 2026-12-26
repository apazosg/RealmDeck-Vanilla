# 007 — Actualización de APK

**Estado:** baseline descriptivo de implementación observada; no constituye requisito aprobado.

## Objetivo y alcance

Describir la comprobación/descarga/instalación de una versión nueva de la app Android desde releases. Es distinta de la actualización de los archivos del cliente de juego (spec 001). No define política de publicación o aprobación de releases.

## Comportamiento implementado (inspección estática)

`AppUpdater` consulta `https://api.github.com/repos/apazosg/Realmdeck-Android/releases/latest`, parsea `tag_name` y el primer asset APK con URL. Considera más nueva la versión comparando enteros numéricos separados por puntos: elimina prefijo v/V y descarta sufijos desde `-`, `_` o `+`; segmentos no numéricos se omiten y segmentos faltantes equivalen a cero. Esto describe el algoritmo, no aprobación de SemVer ni versión; puede alterar interpretación de tags con sufijos.

La UI de `WoWForeverScreen` consulta estado, descarga el APK a cache `updates`, informa progreso y abre instalación por FileProvider. Si Android no permite instalar desde origen desconocido, navega a ajustes. `parseRelease` omite respuesta inválida, tag no mayor o sin asset APK. Una respuesta HTTP no exitosa/cuerpo ausente produce `failed=true`; no implica falta de release.

## Entradas/salidas y casos de caracterización

Entrada: JSON latest, versión `BuildConfig`, asset, respuestas de red y permisos Android. Salidas: `Release(version,name,notes,downloadUrl,sizeBytes)`, archivo APK cacheado/intent instalación. Reusa archivo existente si tamaño coincide y es mayor que cero; ello no constituye verificación criptográfica.

- **Pendiente:** recorrido del actualizador y del instalador en Android, y validación criptográfica integrada en la app. La descarga pública y el hash del asset actual se verificaron por separado; `AppUpdater` no comprueba un digest.

## Criterios de caracterización (no requisitos aprobados)

| Dado / Cuando | Entonces observado en código | Referencia |
|---|---|---|
| Tag numérico supera versión actual / `isNewer` | devuelve true al superar major/minor/patch; versión igual/anterior false. Prefijos y sufijos se analizan como descritos arriba; eso no propone política SemVer. | [AppUpdaterTest](../../app/src/test/java/app/gamenative/utils/AppUpdaterTest.kt), `isNewer_higherPatch_returnsTrue`, `isNewer_sameVersion_returnsFalse`, `isNewer_handlesPrereleaseSuffix`. |
| Release más nueva con asset `.apk` vs release sin APK / `parseRelease` | primer caso devuelve `Release`; segundo null; JSON inválido también null. | mismo test, `parseRelease_validNewReleaseWithApk_parsesSuccessfully`, `parseRelease_noApkAsset_returnsNull`, `parseRelease_invalidJson_returnsNull`. |
| APK cacheado tiene mismo sizeBytes positivo / descargar | se reutiliza y reporta progreso completo; el tamaño no es digest/verificación criptográfica. | **Implementado (inspección estática):** [`AppUpdater.download`](../../app/src/main/java/app/gamenative/utils/AppUpdater.kt#L95-L108). |

Los tests son **Implementado (inspección estática)** y no fueron ejecutados aquí.

## Evidencias e inconsistencias

- [`AppUpdater`](../../app/src/main/java/app/gamenative/utils/AppUpdater.kt#L18-L148): endpoint línea 19; versión/parseo 32–71; consulta 73–93; descarga 95–108; permiso e instalación 110–148.
- Integración activa de launcher: [`WoWForeverScreen`](../../realmdeck-forever/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt#L141-L194), callbacks/instalación alrededor de líneas 371–373 y 941–951.
- **Seguimiento BL-003:** se retiró del listado de eliminaciones la afirmación sobre el self-updater; el [README](../../README.md#L238-L241) describe ahora el actualizador APK activo y lo distingue del actualizador de archivos del juego. Se contrastó con `AppUpdater` y sus llamadas en el launcher; no se ejecutó una consulta de releases, descarga ni instalación por este cambio documental.
- **Actualización documental 0.0.4 (2 de diciembre de 2026):** `AppUpdater` ahora apunta al repositorio público `apazosg/Realmdeck-Android`. El release público `v0.0.4` y la respuesta `latest` se verificaron en ejecución; la evidencia de publicación y descarga está en [despliegue](../../docs/development/deployment.md#apk-android). No se repitieron builds ni se probó la instalación del APK en Android.
- **RealmDeck Vanilla build (012):** `AppUpdater.checkResult(vanilla = true)` queries the latest release of `apazosg/RealmDeck-Vanilla` and only accepts APK assets whose name contains `vanilla`; the Forever build uses `apazosg/Realmdeck-Android` and accepts assets without `vanilla` in the name. The Vanilla launcher downloads the APK and checks that the downloaded package name equals `app.realmdeck.vanilla`. Implemented in [`AppUpdater.kt`](../../app/src/main/java/app/gamenative/utils/AppUpdater.kt) and [`RealmDeckVanillaScreen.kt`](../../realmdeck-vanilla/src/main/java/app/gamenative/ui/screen/wow/RealmDeckVanillaScreen.kt) (static inspection); full scope in [012](../012-realmdeck-vanilla/spec.md).

**Corrección del asset 0.0.4 (2 de diciembre de 2026):** se sustituyó el APK del mismo release/tag, conservando nombre, enlace, notas, `versionName` 0.0.4 y `versionCode` 240. La descarga anónima completa respondió HTTP 200; el asset actual (ID `824107032`, 183.435.791 bytes) tiene SHA-256 `d2d7eb2269bb6abef2e0a141a8ec18178a8552808a75f668a0c6bc9ebd907c80`. Certificado SHA-256 `2b082e8200e066e665f73e71f547f827d6674634298024cb0b823be22adb242b`, igual al de la clave debug de fallback. El APK previo queda como antecedente histórico. No se probó la instalación ni ejecución en Android; detalles y evidencia de build/paquete en [despliegue](../../docs/development/deployment.md#apk-android).
