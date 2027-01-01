# Sentry issue triage — realmdeck / realmdeck-vanilla

## REALMDECK-VANILLA-5 — 0.5.0 fix (2027-01-01)

Most of the 99 events in 24 hours had exit 0 and `last_phase = launch_ready`. That phase precedes `onLaunch`, so only exit 0 **after the first frame** suppresses `launch_returned_to_launcher`. Eligible sessions still emit `vanilla_perf`.

Unexpected returns before rendering (even exit 0), nonzero exits and missing status still report an error. Bionic and glibc supply `guest_exit_status` (129–192 also set `guest_signal = status - 128`); guest exec failure retains `launch_failed`. The missing-container and XServer no-process paths have no status, not an implied zero. Explicitly requested exits remain excluded.

## Historical snapshot

Estado a 30-dic-2026 13:30 UTC. Revisar con `sentry issue list realmdeck/realmdeck-vanilla --period 24h` y
`sentry events REALMDECK-VANILLA-<n> --json`.

| Issue | Título | Eventos | Última release | Dispositivo | Estado |
|---|---|---|---|---|---|
| REALMDECK-VANILLA-1 | RuntimeException (MainActivity) | 1 | 0.4.0+250 | Poco X8 Pro Max (2602BPC18G) | Tratado — crash de prueba intencional para validar Sentry (29-dic 20:55). No es bug; resolver en Sentry. |
| REALMDECK-VANILLA-2 | graphics_first_frame_timeout | 5 | 0.4.0+253 | moto g57 power, Pixel Fold, Poco | Abierto (mixto) — ver notas. |
| REALMDECK-VANILLA-3 | graphics_driver_error | 1 | 0.4.0+250 | Poco X8 Pro Max | Tratado — driver malo forzado a propósito (PanVK-JimVulkan) el 29-dic 23:00 para reproducir fallo gráfico; artefacto de prueba. |
| REALMDECK-VANILLA-4 | graphics_driver_error | 1 | 0.4.0+250 | Poco X8 Pro Max | Igual que -3 (mismo instante, mismo test). |
| REALMDECK-VANILLA-5 | launch_returned_to_launcher | 8 | 0.4.0+253 | moto g57 power (7), Pixel Fold (1) | Abierto — Adreno 710 sigue sin renderizar (ver notas). |
| REALMDECK-VANILLA-6 | ApplicationNotResponding: ANR | 1 | sin release (AppExitInfo) | Pixel Fold (id e576f27d…) | Informativo — ANR anterior a la instalación de Sentry (AppExitInfo, 29-dic 17:30Z); sin traza útil. Vigilar reaparición. |
| REALMDECK-VANILLA-7 | IOException: Couldn't download or verify … after 5 attempts | 2 | 0.4.0+253 | sin contexto (scope.clear) | En arreglo (hotfix) — ver notas. |

## REALMDECK-VANILLA-2 / -5 — lanzamientos
- **moto g57 power (Adreno 710, Gazelov)**:
  - beta 2 (251, Turnip-WoW-scheduler-test): `device (chip_id = 7010000, gpu_id = 710) is unsupported (VK_ERROR_INCOMPATIBLE_DRIVER)` (log adjunto). 6 eventos.
  - beta 4 (253, driver **System**, wrapper Wrapper, vulkan): 13:04 y 13:09 `graphics_first_frame_timeout` + 13:07 `launch_returned_to_launcher` (elapsed 432 s, fps 0, `last_frame_age_ms -1`, guest_exit 0). System Vulkan tampoco renderiza en Adreno 710.
  - Siguiente paso: pedirle que pruebe en el selector **Turnip · V32 RP6sched** (su tabla `fd_dev_recs` sí lista FD710) y, si falla, investigar requerimientos Vulkan de System en 710.
- **Pixel Fold (nopbot)**: beta 3 (252) sesión 12:13 desplegado (container 1578x1314) y 12:21 plegado (2004x1034): `graphics_first_frame_timeout` con `fps_samples` a 0 aunque el juego corría — posible falso positivo del watchdog en la ruta Mali/System (`display_renderer=gl`); revisar cómo se cuentan frames. El `launch_returned_to_launcher` de 12:22 es la misma sesión.
- **Poco X8 Pro Max** (build 250, 29-dic 22:59-23:00): pruebas propias con driver malo; artefactos.

## REALMDECK-VANILLA-7 — descargas (0.4.0+253)
- 13:07:56 `addons-sources.override.json` phase=verify attempt 5/5, HTTP 200, 15356 bytes vs manifest 15355 → **regresión**: el descargador con retry/resume (d99aa3b/eec409d) perdió la tolerancia de 0.3.1 (`unverified`, "Kept … even though it doesn't match"). El manifest de OctoWoW va desfasado en ese fichero. Hotfix en curso: aceptar con aviso (`unverified`) tras refrescar manifest; reintentar solo red/parcial.
- 12:59:55 `ACE.dll` phase=verify attempt 1/1, `open failed: EACCES (Permission denied)`, bytes 0 → permisos/fichero (¿MANAGE_EXTERNAL_STORAGE no concedido? contexto de dispositivo perdido). No reintentar; mensaje claro.
- El reporter llamaba a `scope.clear()`, por eso estos eventos no llevan device/app/os. Corregido en el hotfix.
