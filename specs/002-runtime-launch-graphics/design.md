# Diseño — extracción BL-008

`WowLaunchPreparation.kt` agrupa funciones top-level de preparación, configuración del juego/contenedor e instalación del runtime; no introduce servicio, interfaz, DI ni callbacks adicionales. Sus detalles y constantes permanecen privados.

`prepareLaunch` y `StorageAccessDeniedException` pasan a `internal` para que la pantalla llame y capture el mismo error. `prefs`, `portalOf` e `isPermissionDenied` son internos porque también los consumen la UI/modelos. Las funciones de configuración ya internas conservan nombres y firmas; las firmas extraídas usan `WowGraphicsProfile`, equivalente al alias privado de la pantalla.

La pantalla conserva Compose, detección GPU, resolución, modelos y `ForeverPatchWorker`. No cambia el orden ni la concurrencia: limpieza inicial, preparación y contenedor, staging final, retorno y coordinación posterior por la UI.

La validación combina comparación con la fuente previa, pruebas existentes focalizadas y build debug. No se añaden tests ni dependencias y no se instalan APKs ni se reconstruye JNI.
