# Compatibilidad y procedencia de evidencia

## Etiquetas

- **Implementado (inspección estática):** configuración o flujo localizado en el código, no prueba dinámica.
- **Verificado en ejecución:** ejecución real identificable y documentada. No se ejecutaron app, tests ni compilaciones para esta documentación. Sí se comprobó el [listado de tareas Gradle](../development/testing.md#android), sin validar el comportamiento funcional.
- **Reportado:** evidencia narrativa de README, registros del repo o usuario; conserva el alcance indicado por la fuente.
- **Inferido:** conclusión derivada, señalada como tal.
- **Pendiente:** evidencia aún no disponible.
- **Inconsistente:** afirmaciones incompatibles entre fuentes sobre el mismo estado/flujo.

## Resultados por dispositivo y alcance

| Dispositivo / proyecto / revisión / fecha | Acción reportada | Resultado documentado | Pendiente / límite | Fuente exacta |
|---|---|---|---|---|
| POCO xaga, Mali-G610, Android 14; proyecto RealmDeck, C127; fecha no indicada en el resumen citado | Prueba previa con cliente Classic Forever anterior; login y entrada al juego. | **Reportado:** llegó a login y al mundo, sin glitches informados en ese ensayo. | No es este fork, no usa necesariamente el cliente/runtime actual y no certifica Mali en general. | Fuente histórica retirada. |
| POCO xaga, Mali-G610, Android 14; WoW Forever Mali `2.3.3-mali.1` / code 233; 2026-11-07 | Smoke test del launcher; primer Play, instalación/runtime, Wine/Explorer; retest del cliente que alcanza login tras cinemática. | **Reportado:** launcher abre, PanVK se mapea en proceso del juego y se ve la pantalla de login con fondo 3D. | No se ingresaron credenciales: autenticación y juego no probados; la fuente lo limita a prueba de inicio/login/driver. | Fuente histórica retirada. |
| POCO X4 GT; WoW Forever Mali `2.3.3-mali.3` / code 235; ensayo descrito como X4 restaurado, 2026-11-08 | Se parcheó la sesión; se reenviaron credenciales Classic Forever en la misma ejecución. | **Reportado:** `PATCHED`, mantenimientos `ALREADY_PATCHED` y pantalla “Choose Your Experience Preset”, que el usuario confirmó como posterior al login; registro lo llama login funcional conseguido. | No mide el primer intento de forma controlada ni equivale a una sesión prolongada/juego validado. | Fuente histórica retirada. |
| POCO X8 Pro Max, modelo `2602BPC18G`; X8 app instalada `2.3.3-mali.3` / 235; ensayo 2026-11-09 según registro | Accionamiento del overlay/login; en el ensayo se observó pulsabilidad y se reportó login automático conseguido. | **Reportado:** el resumen del 9 de noviembre dice que el usuario confirmó el login automático; pruebas detalladas distinguen mensaje de acción, autenticación y resultado. | Una APK posterior sin botón manual compila/descarga, pero su instalación en el teléfono no está verificada. No atribuirle el resultado de la APK instalada anterior. | Fuente histórica retirada. |
| POCO X8 Pro Max; informe de usuario citado en registro histórico, 2026-11-08 | Uso de PanVK 26.3.1. | **Reportado:** usuario indica que funciona “perfectly”. | El propio registro lo rotula como resultado reportado; no lo convierte en prueba reproducible ni demuestra rendimiento/juego en este fork. | Fuente histórica retirada. |
| Dispositivo no indicado; rama `classic-forever-reconexion`, APK `RealmDeck-reconexion-visual.apk` | Parcheo al detectar visualmente el login y reconexión automática al volver desde selección de personajes, sin entrar al mundo. | **Reportado:** el usuario confirmó «ahora si funcionó el parche» y, tras corregir la reconexión, «funciona perfecto! buen trabajo». | No identifica modelo/Android ni número de ciclos; no acredita rendimiento, juego sostenido o compatibilidad universal. Los tests JVM no ejercitan PixelCopy ni los watchers con el juego. | [Spec 003, seguimiento de parcheo visual y reconexión](../../specs/003-login-classic-forever/spec.md#seguimiento--parcheo-visual-y-reconexión-automática), con APK, SHA-256 y verificaciones locales. |

## Configuración y lectura de compatibilidad

**Implemented (static inspection).** Zenith 27.0.0 (`521d5e60aa`) is an optional Mali driver. The 26.3.1 reports above do not establish device compatibility or performance for this prerelease.

**Implementado (inspección estática).** Variante Android `modern` declara API mínima 29, target 36 y ABI ARM64; perfiles detectan Mali por nombre del renderer y disponen de PanVK, mientras perfiles Adreno usan Turnip. Fuentes: [`app/build.gradle.kts`](../../app/build.gradle.kts#L81), [`WowGraphicsProfile`](../../app/src/main/java/app/gamenative/ui/screen/wow/WowGraphicsProfile.kt#L3). La configuración del perfil no certifica la matriz de dispositivos.

**Seguimiento BL-003 (histórico):** se corrigió el README para describir staging en ambos modos y el entonces vigente scan automático al arrancar la sesión. El [plan de diagnóstico](../../.agents/planning/classic-forever-diagnosis-plan.md#carácter-histórico) conserva el estado original `in_progress` y sus reportes fechados, con una advertencia de que no describe el flujo vigente.

**Flujo vigente:** el login guardado se prepara y el scan automático se activa por detección visual del login, independiente del envío de credenciales y de `Connection.log`; hay reconexión automática al regresar al login sin exigir entrada al mundo. Fuentes: [`prepareLaunch`, staging tras preparación](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt#L91-L96), `ForeverPatchWorker` en `WoWForeverScreen.kt`, [ClassicForeverLoginForm](../../app/src/main/java/app/gamenative/ui/screen/wow/ClassicForeverLoginForm.kt) y [ClassicForeverReconnect](../../app/src/main/java/app/gamenative/ui/screen/wow/ClassicForeverReconnect.kt). La [spec 003](../../specs/003-login-classic-forever/spec.md#seguimiento--parcheo-visual-y-reconexión-automática) separa las verificaciones locales de la confirmación del usuario; esta actualización documental no ejecuta de nuevo la aplicación ni amplía la compatibilidad reportada.

**Pendiente.** Cobertura por modelo/GPU/kernel/Android, sesión de juego sostenida, rendimiento, audio, controles y compatibilidad general. Esta documentación no ejecutó el app ni reinterpretó los reportes como verificación propia. Para el runtime y sus dependencias, véase [runtime-native.md](../architecture/runtime-native.md); especificaciones funcionales describen baseline, no una matriz aprobada de soporte.
