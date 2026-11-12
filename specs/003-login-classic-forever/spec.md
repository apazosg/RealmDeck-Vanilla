# 003 — Login y modo Classic Forever

**Estado:** baseline descriptivo de implementación observada; no constituye requisito aprobado.

## Objetivo y límites

Caracterizar selección de servidor, almacenamiento de credenciales, staging de `login.txt` y flujo Classic Forever. No especifica comportamiento de autenticación remoto ni garantiza que una credencial llegue a login exitoso en el cliente.

## Comportamiento implementado (inspección estática)

La UI ofrece modos Battle.net oficial y Classic Forever. `BattleNetSignIn` mantiene preferencias separadas (`battle_net_login`/`classic_forever_login`), almacena contraseña cifrada a través de `Crypto` y la recupera con descifrado; al fallar, borra credenciales del modo correspondiente. **En la baseline histórica**, en cada inicio se retiraba estrictamente un archivo previo en directorios full/beta y el watcher no tenía propietario por intento. El comportamiento vigente tras la corrección BL-002 se describe en su sección abajo.

Classic Forever además prepara contrato local `files/forever/contract.json` y configura cliente. Al lanzar modo Classic Forever, el launcher inicia `ForeverPatchWorker`; el worker crea estado `WAITING_FOR_LOGIN`, registra observer de `Connection.log` y solicita scan inmediatamente. Ese scan es automático al inicio, no espera login manual. En panel del juego existe además botón “send login/scan” de diagnóstico/manual que envía credenciales guardadas (cuenta, Tab, contraseña, Enter) a la ventana WoW enfocada y solicita scan solo si Enter se acepta; si scan ya está armado, la petición no crea otra. La alternativa de reintento exige fase `PATCHED`, sesión activa y ventana de juego segura: cuenta y contraseña se confirman separadamente, y submit requiere ambos pasos completados en esa misma sesión/ventana. Estos flujos de launcher observados no confirman resultado de autenticación del servidor.

Interfaz nativa Kotlin: `ForeverPatchBridge.findOwnedGameProcesses(executablePath)` obtiene candidatos `{pid,startTicks}`; `inspectOwnedGame(pid,startTicks,executablePath,contractPath,apply)` inspecciona (`apply=false`) o aplica (`true`) y devuelve JSON versionado. Descubrimiento emite `VALIDATED`, `NOT_FOUND` o `INCOMPLETE`; inspección/aplicación puede emitir `VALIDATED`, `PATCHED`, `ALREADY_PATCHED`, `NOT_FOUND`, `INCOMPLETE`, `REJECTED` o `ERROR`. El worker acepta una identidad única con PID/ticks positivos; escaneo/aplicación requieren sesión activa y scan solicitado. Reintenta misses `NOT_FOUND` e inspecciones `INCOMPLETE` si no se intentó escritura, y termina ante rechazo/error o cambio/muerte del proceso. La fase visible del overlay es `WAITING_FOR_LOGIN`, `SEARCHING`, `STORE_FOUND`, `APPLYING`, `PATCHED`, `ERROR` o `ENDED`; el timeout desde la solicitud de scan es 10 min.

El core Rust valida bloque de 12 entradas × 40 bytes, ancla grupo 1, objetivo grupo 8, claves/flags y relleno aceptado; reemplaza solo los 32 bytes de clave objetivo. La ruta production JNI valida identidad/UID y PE ARM64 del ejecutable, proceso descendiente propiedad de launcher, contrato idéntico al embebido, cobertura completa del scan, revalidación antes/después y lectura de vuelta. Solo una escritura pendiente es admitida por apply; resultado incierto de mutación aparece como `INCOMPLETE` y no se presenta como éxito.

## Entradas, salidas, reglas y errores

Entrada: modo seleccionado, login (email/password) y señales del proceso cliente. Salidas: preferencias cifradas, archivo efímero de login, limpieza, estado/reportes de login. Errores de borrado previo cancelan el lanzamiento; el archivo no pudo escribirse se registra pero `writeLoginFile` captura la excepción; lectura de secreto inválido borra el vault y devuelve `null`. En la baseline histórica el watcher siempre intentaba borrar al salir/timeout; el comportamiento vigente condiciona el borrado a la propiedad del intento (FR-1).

## Criterios de caracterización (no requisitos aprobados)

| Dado / Cuando | Entonces observado en código | Referencia |
|---|---|---|
| Modo oficial o Classic Forever / cargar credenciales | selecciona el vault correspondiente; el modo por defecto sigue siendo oficial. No mezcla cuentas entre modos. | [BattleNetSignInTest](../../app/src/test/java/app/gamenative/ui/screen/wow/BattleNetSignInTest.kt), `credentialLoadsRouteToSelectedVaultAndDefaultRemainsOfficial`. |
| Credenciales guardadas y secuencia ya en curso / iniciar intento de envío | la segunda secuencia devuelve `BEGIN_REJECTED`; la primera solo solicita scan después de completar claves y Enter aceptado. | [ClassicForeverLoginFlowTest](../../app/src/test/java/app/gamenative/ui/screen/wow/ClassicForeverLoginFlowTest.kt), `attemptRejectsOverlapButAllowsAnotherExplicitClickAfterCompletion`, `realSequenceSendsEnterBeforeRequestingScan`. |
| Target pierde foco durante secuencia / verificar guard antes del dispatch | no se envía Enter ni se solicita scan; si Enter falla el scan no se solicita. | mismo test, `partialInputOrFocusLossNeverReachEnterOrScanAndScanFailureFollowsEnter`. |
| Lanzamiento Classic Forever / arranca `ForeverPatchWorker`; luego inspección nativa devuelve `NOT_FOUND` o `INCOMPLETE` sin escrituras | el worker ya armó scan en el arranque, hace discovery/inspection; misses/incomplete se reintentan en su loop, `PATCHED`/`ALREADY_PATCHED` marca fase verificada; fallos no recuperables pasan a error. | **Implementado (inspección estática):** llamada en [`WoWForeverScreen`](../../app/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt#L324-L329), [worker conservado tras BL-008](../../app/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt#L1262-L1495), fases de [ClassicForeverPatchDebug](../../app/src/main/java/app/gamenative/ui/screen/wow/ClassicForeverPatchDebug.kt#L20-L85). |

Los tests JVM citados son **Implementado (inspección estática)**, no ejecutados; el core tiene tests Rust en `native/forever-patcher/core/tests/patch_tests.rs` y tests production en `src/production.rs`, pero tampoco se ejecutaron aquí ni demuestran hardware/servidor real.

## Evidencias y pendientes

- [`BattleNetSignIn`](../../app/src/main/java/app/gamenative/ui/screen/wow/BattleNetSignIn.kt#L41-L122); staging del login y puente: [`prepareLaunch`, extraído en BL-008](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt#L34-L97); selección/UI alrededor de líneas 680–780; [bridge Kotlin](../../app/src/main/java/com/wowforever/launcher/ForeverPatchBridge.kt#L3-L16); [worker](../../app/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt#L1262-L1495); [core scan/patch](../../native/forever-patcher/core/src/patch.rs#L21-L45), [`scan_stores`/`patch_stores`](../../native/forever-patcher/core/src/patch.rs#L46-L188), [production JNI/status y gates](../../native/forever-patcher/src/production.rs#L968-L1159), [contrato](../../native/forever-patcher/forever/contract.json#L25-L47).
- **Inferido:** `login.txt` es temporal y sensible por contenido explícito; verificación de producto sobre su tratamiento físico y límites del watcher queda pendiente, no se formula una política nueva.
- **Pendiente:** resultado del servidor y cliente real; contrato indica build soportado hasta `1.60.1.70009` mientras README del patcher distingue versión observada `1.60.1.70862` no agregada. La presencia de binario JNI no demuestra que el cliente instalado alcance a usarlo. Usuario reportó login en un POCO X8; **Reportado**, no evidencia universal ni verificación de sesión in-game.
- **Seguimiento BL-003:** la inconsistencia documental de la baseline quedó corregida: el [README](../../README.md#L148-L149) describe staging de credenciales en ambos modos y scan automático de inicio; el [plan de diagnóstico](../../.agents/planning/classic-forever-diagnosis-plan.md#carácter-histórico) conserva sus reportes y propuestas como históricos, no como instrucciones vigentes. No se cambió código para esta alineación.

## Seguimiento BL-002 — diagnóstico local

Este seguimiento es posterior a la baseline anterior y corresponde al [diagnóstico del backlog](../../audits/improvement-backlog.md#bl-002--propiedad-y-ciclo-de-vida-del-vigilante-de-login), no a la corrección posterior. **Verificado en ejecución (JVM local con temporización instrumentada):** se ejecutaron los métodos productivos `writeLoginFile` y `startLoginWatcher`, sin copiar su lógica a un simulador ni cambiar fuentes del repositorio.

Un agente temporal instrumentó únicamente la coroutine `BattleNetSignIn$startLoginWatcher$1`: plazo `600000 → 2000 ms`, espera `1000 → 250 ms` y llamadas a `System.currentTimeMillis()` redirigidas a un reloj que suma un desplazamiento controlado. Permanecieron las condiciones, la ausencia de identidad de intento y el borrado productivos. Los escenarios usaron directorios temporales y credenciales sintéticas, sin cliente ni `Hotfix.log` por encima del umbral.

| Escenario y secuencia reproducida | Resultado local |
|---|---|
| Escribir login; iniciar watcher; comprobar entrada mediante borrado de un marcador `Hotfix.log`; adelantar reloj 2.001 ms, sin iniciar cliente. | El archivo pasó de presente a ausente al vencer el plazo acelerado. Representa el vencimiento mientras el login aún no se ha consumido; no ejecuta una preparación real de más de diez minutos. |
| Escribir login A e iniciar watcher A; esperar su entrada; tras 200 ms adelantar reloj 2.001 ms; escribir login B e iniciar watcher B sobre la misma raíz. | Con B ya iniciado y su plazo aún vigente, desapareció el login de B al vencer A. No hay propiedad por intento que impida ese borrado. |
| Después de la limpieza de A, escribir un login de control con B activo; comprobarlo 350 ms después y esperar el vencimiento de B. | El login siguió presente antes del vencimiento de B y desapareció después. El reloj conserva el mismo desplazamiento; el plazo de B termina con el avance del tiempo real. |

Ejecución: `./gradlew --offline -I /tmp/opencode/bl002/init.gradle :app:testModernDebugUnitTest`, desde la raíz. **BUILD SUCCESSFUL; 1 prueba, 0 fallos, errores u omisiones**, método `Bl002WatcherDiagnosticTest.watcherExpiryAndOverlappingAttempts`. Harness, agente y log: `/tmp/opencode/bl002/`, externo al repositorio y temporal; repetir el comando requiere conservar esos artefactos. El primer enfoque con MockK sobre el reloj produjo recursión/timeout; un intento intermedio incluyó incorrectamente el agente Java en el source set Android. La ejecución final empleó el agente separado y aprobó ambos escenarios y el control; los watchers alcanzaron su limpieza final.

**Límites:** no se ejecutaron `prepareLaunch`, la UI, Android ni el cliente. La inspección de `prepareLaunch` muestra que inicia el watcher antes de la posible descarga y preparación del contenedor, pero no mide su duración. Las llamadas sucesivas del diagnóstico no prueban que la UI permita dos lanzamientos en esas condiciones. Se confirma el mecanismo local de limpieza entre intentos y al vencer el plazo, no un incidente real ni su frecuencia. El umbral de `Hotfix.log` no se ejercitó.

**Propuesta al cerrar el diagnóstico (histórica; concretada en la sección siguiente):** asociar la limpieza al intento propietario del login, de modo que un watcher anterior no elimine el de otro; ajustar el ciclo de staging/inicio del plazo respecto a la preparación y al arranque del cliente para no agotar la vigencia antes de que pueda consumirlo. La regresión futura debe comprobar que una preparación prolongada no deja al cliente sin su login recién preparado y que el vencimiento de A no borra el de B, manteniendo la limpieza del intento vigente por plazo y señal `Hotfix.log`. Esto delimitaba resultados esperados para una eventual corrección, sin decidir su implementación ni añadir controles de usuario.

## BL-002 — corrección autorizada

La corrección queda autorizada después del diagnóstico anterior. El diagnóstico y sus resultados siguen siendo históricos; los requisitos acotados de esta sección describen el cambio actual.

### Requisitos funcionales

- **FR-1 — propiedad por raíz e intento:** cada staging/inicio de watcher invalida la propiedad anterior en esa raíz. Un watcher vencido, activado por `Hotfix.log` o cancelado solo puede limpiar el login si aún posee esa raíz. La comprobación de propiedad y el borrado son atómicos frente a staging/reemplazo y limpieza explícita. La identidad no depende del contenido de credenciales.
- **FR-2 — preparación antes del plazo:** descarga opcional y preparación/verificación del contenedor concluyen antes de escribir el login e iniciar su watcher. Se mantienen selección de vault, rutas, plazo de 10 minutos, umbral estricto `Hotfix.log > 50.000` bytes y limpieza estricta previa.
- **FR-3 — limpieza explícita:** `removeLoginFile` invalida la vigilancia activa y elimina full y legacy como antes; `removeLoginFileOrThrow` conserva su semántica estricta.

### Criterios de aceptación

| ID / requisito | Dado / Cuando | Entonces |
|---|---|---|
| AC-1 / FR-1 | Intento A tiene watcher y se escribe/inicia B en la misma raíz; después termina A | A no elimina el login de B. |
| AC-2 / FR-2 | El watcher actual vence o detecta `Hotfix.log` por encima de 50.000 bytes | El login actual se elimina. |
| AC-3 / FR-2 | `prepareLaunch` realiza descarga/preparación de contenedor antes de completar | El staging del login y comienzo de sus 10 minutos ocurre después de esa preparación y antes de retornar el contenedor listo. |
| AC-4 / FR-3 | Se ejecuta limpieza explícita mientras hay watcher | La vigilancia anterior queda invalidada/cancelada y no puede borrar un login posterior. |

La verificación JVM y el build debug no prueban ejecución en dispositivo, UI, cliente ni JNI. No forman parte de este cambio instalar/publicar/desplegar ni ejecutar en dispositivo.

### Evidencia de la corrección

**Verificado en ejecución (JVM local y build):** `./gradlew --offline :app:testModernDebugUnitTest --tests 'app.gamenative.ui.screen.wow.BattleNetSignInTest' --tests 'app.gamenative.ui.screen.wow.WowClientDownloaderTest' :app:assembleModernDebug` terminó `BUILD SUCCESSFUL`. Los XML registran 5 pruebas de login y 11 del downloader, sin fallos, errores ni omisiones. Log temporal: `/tmp/opencode/bl002-verification.log`. El orden final de `prepareLaunch` se contrastó por inspección, no por ejecución en Android. No se ejecutó lint.

Las regresiones finales sincronizan el vencimiento de A y su terminación después de preparar B, sin depender de pausas cortas; la señal `Hotfix.log` se escribe después de confirmar la inicialización del watcher.

APK generado: `app/build/outputs/apk/modern/debug/app-modern-debug.apk`, 245.223.279 bytes; SHA-256 `f9b61783809aa05b410ac70eb37470123668c8cae8cb38c1fa37fd559bf7c2d2`. No se instaló ni publicó; JNI se empaquetó sin reconstruirlo.

**Reporte posterior del usuario:** tras recibir la ruta del APK anterior, confirmó «instalada y probada funcionando». Se registra como **Reportado**, no como ejecución propia ni comprobación instrumentada de los escenarios de carrera; no se indicó modelo ni detalle del ensayo. No sustituye ni modifica los registros históricos por dispositivo.
