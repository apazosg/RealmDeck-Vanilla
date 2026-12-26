# 003 — Login y modo Classic Forever

**Estado:** baseline descriptivo con seguimientos de cambios autorizados; parcheo visual y reconexión automática confirmados por el usuario en el seguimiento final.

## Objetivo y límites

Caracterizar selección de servidor, almacenamiento de credenciales, staging de `login.txt` y flujo Classic Forever. No especifica comportamiento de autenticación remoto ni garantiza que una credencial llegue a login exitoso en el cliente.

## Comportamiento implementado (inspección estática)

La UI ofrece tres servidores: Battle.net oficial, Classic Forever y Forever Plus. Cada servidor conserva credenciales propias; `BattleNetSignIn` almacena contraseñas cifradas a través de `Crypto` y las recupera con descifrado; al fallar, borra las credenciales del modo correspondiente. **En la baseline histórica**, en cada inicio se retiraba estrictamente un archivo previo en directorios full/beta y el watcher no tenía propietario por intento. El comportamiento vigente tras la corrección BL-002 se describe en su sección abajo.

Classic Forever además prepara contrato local `files/forever/contract.json` y configura cliente. Al lanzar modo Classic Forever, el launcher inicia `ForeverPatchWorker` en estado `WAITING_FOR_LOGIN`; solicita discovery/scan cuando el observador visual detecta la pantalla general de login, no inmediatamente al arrancar. `Connection.log` se conserva para diagnóstico, pero ni sus eventos ni el envío de Enter activan el parcheo. El icono de llave conserva su etiqueta “send login/scan”, aunque solo envía las credenciales guardadas (cuenta, Tab, contraseña, Enter) a la ventana WoW enfocada.

El primer envío con el icono se conserva; los regresos posteriores al login arman una reconexión automática por aparición, también desde selección de personajes sin entrar al mundo. No depende de `PLAYER_ENTERING_WORLD` ni de logs del addon. Se conserva además el reintento guiado en fase `PATCHED`, con cuenta y contraseña confirmadas separadamente en la misma sesión/ventana. El [seguimiento de parcheo visual y reconexión](#seguimiento--parcheo-visual-y-reconexión-automática) distingue implementación, pruebas locales y confirmación del usuario.

Interfaz nativa Kotlin: `ForeverPatchBridge.findOwnedGameProcesses(executablePath)` obtiene candidatos `{pid,startTicks}`; `inspectOwnedGame(pid,startTicks,executablePath,contractPath,apply)` inspecciona (`apply=false`) o aplica (`true`) y devuelve JSON versionado. Descubrimiento emite `VALIDATED`, `NOT_FOUND` o `INCOMPLETE`; inspección/aplicación puede emitir `VALIDATED`, `PATCHED`, `ALREADY_PATCHED`, `NOT_FOUND`, `INCOMPLETE`, `REJECTED` o `ERROR`. El worker acepta una identidad única con PID/ticks positivos; escaneo/aplicación requieren sesión activa y scan solicitado. Reintenta misses `NOT_FOUND` e inspecciones `INCOMPLETE` si no se intentó escritura, y termina ante rechazo/error o cambio/muerte del proceso. La fase visible del overlay es `WAITING_FOR_LOGIN`, `SEARCHING`, `STORE_FOUND`, `APPLYING`, `PATCHED`, `ERROR` o `ENDED`; el timeout desde la solicitud de scan es 10 min.

El core Rust valida bloque de 12 entradas × 40 bytes, ancla grupo 1, objetivo grupo 8, claves/flags y relleno aceptado; reemplaza solo los 32 bytes de clave objetivo. La ruta production JNI valida identidad/UID y PE ARM64 del ejecutable, proceso descendiente propiedad de launcher, contrato idéntico al embebido, cobertura completa del scan, revalidación antes/después y lectura de vuelta. Solo una escritura pendiente es admitida por apply; resultado incierto de mutación aparece como `INCOMPLETE` y no se presenta como éxito.

## Entradas, salidas, reglas y errores

Entrada: modo seleccionado, login (email/password) y señales del proceso cliente. Salidas: preferencias cifradas, archivo efímero de login, limpieza, estado/reportes de login. Errores de borrado previo cancelan el lanzamiento; el archivo no pudo escribirse se registra pero `writeLoginFile` captura la excepción; lectura de secreto inválido borra el vault y devuelve `null`. En la baseline histórica el watcher siempre intentaba borrar al salir/timeout; el comportamiento vigente condiciona el borrado a la propiedad del intento (FR-1).

## Criterios de caracterización (no requisitos aprobados)

| Dado / Cuando | Entonces observado en código | Referencia |
|---|---|---|
| Modo oficial, Classic Forever o Forever Plus / cargar credenciales | selecciona el vault correspondiente; el modo por defecto sigue siendo oficial. No mezcla cuentas entre servidores. | **Inspección estática:** [`BattleNetSignIn.ServerMode`](../../app/src/main/java/app/gamenative/ui/screen/wow/BattleNetSignIn.kt). [BattleNetSignInTest](../../app/src/test/java/app/gamenative/ui/screen/wow/BattleNetSignInTest.kt), `credentialLoadsRouteToSelectedVaultAndDefaultRemainsOfficial`, cubre oficial y Classic Forever, no Forever Plus. |
| Credenciales guardadas y secuencia ya en curso / iniciar intento de envío | la segunda secuencia devuelve `BEGIN_REJECTED`; enviar credenciales y Enter no solicita scan. | [ClassicForeverLoginFlowTest](../../app/src/test/java/app/gamenative/ui/screen/wow/ClassicForeverLoginFlowTest.kt), `attemptRejectsOverlapButAllowsAnotherExplicitClickAfterCompletion`, `credentialSequenceSendsEnterWithoutRequestingScan`. |
| Target pierde foco durante secuencia / verificar guard antes del dispatch | no se envía Enter; un envío parcial o Enter rechazado tampoco solicita scan. | mismo test, `partialInputOrFocusLossDoesNotSubmit`. |
| Pantalla general de login detectada / inspección nativa devuelve `NOT_FOUND` o `INCOMPLETE` sin escrituras | el evento visual solicita discovery/scan; misses/incomplete se reintentan, `PATCHED`/`ALREADY_PATCHED` marca fase verificada y fallos no recuperables pasan a error. | **Implementado (inspección estática):** `ForeverPatchWorker` en [WoWForeverScreen](../../realmdeck-forever/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt), fases de [ClassicForeverPatchDebug](../../app/src/main/java/app/gamenative/ui/screen/wow/ClassicForeverPatchDebug.kt). |
| Login inicial, selección de personajes y regreso al login / formulario estable | conserva el envío inicial manual y realiza un único envío automático de las credenciales guardadas en el regreso, sin entrada previa al mundo. | [ClassicForeverReconnect](../../app/src/main/java/app/gamenative/ui/screen/wow/ClassicForeverReconnect.kt), [detector visual](../../app/src/main/java/app/gamenative/ui/screen/wow/ClassicForeverLoginForm.kt); confirmación del usuario en el seguimiento final. |

La ejecución focalizada de los tests JVM de envío y reintento se registra en el seguimiento final. No se ejecutaron las pruebas Rust de `native/forever-patcher/core/tests/patch_tests.rs` ni las de production en `src/production.rs` para este cambio; su existencia no demuestra hardware/servidor real.

## Evidencias y pendientes

- [`BattleNetSignIn`](../../app/src/main/java/app/gamenative/ui/screen/wow/BattleNetSignIn.kt#L41-L122); staging del login y puente: [`prepareLaunch`, extraído en BL-008](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt#L34-L97); selección/UI alrededor de líneas 680–780; [bridge Kotlin](../../app/src/main/java/com/wowforever/launcher/ForeverPatchBridge.kt#L3-L16); [worker](../../realmdeck-forever/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt); [core scan/patch](../../native/forever-patcher/core/src/patch.rs#L21-L45), [`scan_stores`/`patch_stores`](../../native/forever-patcher/core/src/patch.rs#L46-L188), [production JNI/status y gates](../../native/forever-patcher/src/production.rs#L968-L1159), [contrato](../../native/forever-patcher/forever/contract.json#L25-L47).
- **Inferido:** `login.txt` es temporal y sensible por contenido explícito; verificación de producto sobre su tratamiento físico y límites del watcher queda pendiente, no se formula una política nueva.
- **Pendiente:** compatibilidad general por cliente y dispositivo; contrato indica build soportado hasta `1.60.1.70009` mientras README del patcher distingue versión observada `1.60.1.70862` no agregada. La presencia de binario JNI por sí sola no demuestra que el cliente instalado alcance a usarlo. El reporte anterior de login en un POCO X8 y la confirmación actual de parcheo/reconexión se conservan como **Reportado**, sin convertirlos en evidencia universal ni de juego sostenido.
- **Seguimiento BL-003 (histórico):** la alineación documental describió staging de credenciales en ambos modos y el entonces vigente scan automático de inicio. El flujo actual del [README](../../README.md#controls-and-signing-in) y del seguimiento final usa detección visual. El [plan de diagnóstico](../../.agents/planning/classic-forever-diagnosis-plan.md#carácter-histórico) conserva sus reportes y propuestas como históricos, no como instrucciones vigentes. No se cambió código para aquella alineación.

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

## Seguimiento — parcheo visual y reconexión automática

Cambio solicitado y confirmado por el usuario sobre la rama `classic-forever-reconexion`, con base `8f15bfd`.

**Implementado (inspección estática):**

- **Detección y parcheo:** `ClassicForeverLoginForm.inspectState()` captura pasivamente la superficie con PixelCopy y reconoce la pantalla general por «Remember Account» y el botón de login, también bajo Connecting o el diálogo de error 319. No exige foco en la cuenta, campos vacíos ni envío de credenciales. Una aparición solicita el scan; permanecer en esa pantalla no lo repite. `Connection.log` queda como diagnóstico.
- **Rearme:** el observador confirma la salida con dos capturas negativas consecutivas de la misma superficie; una captura no disponible (`null`) no rearma. El siguiente login genera una nueva aparición.
- **Reconexión:** la primera aparición conserva el envío manual con el icono de llave. Cada regreso posterior arma un único watcher, sin `PLAYER_ENTERING_WORLD` ni logs del addon. `inspect()` verifica el formulario sin modal, con foco en la cuenta y ventana/superficie estables; tras la estabilidad de 750 ms se reemplazan ambos campos y se envía Enter. La aparición se consume antes del envío, aunque este falle. Salir del login, iniciar otra sesión o detenerla cancela el watcher pendiente; sesión, aparición y Job deben seguir vigentes al reclamar el envío.

**Verificado en ejecución (JVM local y build, antes de esta actualización documental):**

```bash
./gradlew :app:testModernDebugUnitTest \
  --tests 'app.gamenative.ui.screen.wow.ClassicForeverLoginFlowTest' \
  --tests 'app.gamenative.ui.screen.wow.ClassicForeverLoginRetryTest' \
  --tests 'app.gamenative.ui.screen.wow.assistant.AssistantLogCollectorTest' \
  :app:assembleModernDebug
```

Resultado: `BUILD SUCCESSFUL`; los XML registran 5 pruebas de flujo, 2 de reintento y 4 del recolector, **11 en total, sin fallos, errores ni omisiones**. Tras simplificar el rearme visual se ejecutó de nuevo `./gradlew :app:assembleModernDebug`, también correcto; no se repitieron las pruebas. `git diff --check` pasó. JNI y `assets/forever/contract.json` incluidos en el APK mantuvieron los mismos SHA-256 que en el APK visual anterior; no se reconstruyó el parcheador nativo.

APK entregado: `app/build/outputs/apk/modern/debug/RealmDeck-reconexion-visual.apk`; SHA-256 `3b06dd8fe9c9fd8403b53916f914aa532578ab8f5b77af32691d3b5e31ace0f6`.

**Reportado por el usuario:** primero confirmó «ahora si funcionó el parche»; después de corregir el regreso desde selección de personajes al login, confirmó «funciona perfecto! buen trabajo». Se registra como confirmación del parcheo visual y de esa reconexión automática, sin atribuir un dispositivo, versión de Android o número de ciclos no indicados. Véase [evidencia y compatibilidad](../../docs/domain/compatibility-evidence.md#resultados-por-dispositivo-y-alcance).

**Límites:** las pruebas JVM no ejercitan PixelCopy ni los watchers reales con el juego; el ensayo funcional es el reportado por el usuario, no una ejecución propia instrumentada. No acredita compatibilidad universal, rendimiento ni juego sostenido. No se repitieron build/pruebas para modificar únicamente documentación.
