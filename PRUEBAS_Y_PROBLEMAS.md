# Classic Forever / Mali: pruebas y problemas

**Registro histórico:** el «funcionamiento actual» y los pendientes de este documento
corresponden a las revisiones de noviembre indicadas, no al estado de la release 0.0.4.
El flujo mantenido está en la [spec 003](specs/003-login-classic-forever/spec.md),
los resultados posteriores en [evidencia de compatibilidad](docs/domain/compatibility-evidence.md)
y el APK corregido y la web pública en [despliegue](docs/development/deployment.md).

Actualizado: **9 de noviembre de 2026**. Registro resumido; el historial técnico
completo está en [MALI_PORT.md](MALI_PORT.md).

**Último resultado: el usuario confirmó el login automático en el POCO X8 Pro
Max.** La APK posterior elimina el botón manual y compila; su instalación en el
teléfono todavía no está verificada. El positivo anterior del X4 se conserva en
[su análisis histórico](#login-conseguido-en-el-x4-análisis-y-versión-de-referencia).

## Funcionamiento actual del parcheo

Flujo implementado el **9 de noviembre de 2026**, en el commit `709a446`:

1. **Preparación y login automático.** Al arrancar Classic Forever,
   `prepareLaunch()` prepara `ClassicForever.wtf` y carga las credenciales de
   `CLASSIC_FOREVER`, separadas de las oficiales. Reutiliza el mecanismo existente
   de `_forever_/login.txt`: el propio cliente consume las credenciales e inicia
   sesión; no se envían teclas desde un botón del overlay. Se conserva la limpieza
   temporal existente mediante `startLoginWatcher()` y los cierres del launcher.
2. **Escaneo activado desde el arranque.** Antes de lanzar el cliente,
   `ForeverPatchWorker.start()` crea la sesión y el hilo, y llama inmediatamente a
   `requestScan()`. La activación queda registrada en un latch: no se pierde si el
   hilo todavía no ha llegado a esperar. Login y parcheo avanzan en paralelo; el
   escáner no espera un Enter, el fin del login ni una línea de `Connection.log`.
   El botón manual sobre el juego se ha retirado.
3. **Descubrimiento del proceso.** El worker ejecuta `FIND` sobre el ejecutable
   del juego propiedad de la app. Conserva PID y `startTicks` para comprobar que
   sigue trabajando sobre la misma instancia. Si el proceso aún no existe,
   `NOT_FOUND` sin `errorKind` se reintenta; no exige que WoW ya esté listo al
   activar el escaneo.
4. **Inspección y aplicación juntas.** Una vez encontrado el proceso, el worker
   llama a `inspectOwnedGame(..., apply=true)`, registrado como `APPLY`. Esa llamada
   busca los almacenes, los valida y aplica el parche cuando corresponde; no hay
   una pasada `INSPECT` independiente antes de cada `APPLY`. El scanner nativo lee
   bloques de **1 MiB**, con solape para no perder candidatos entre lecturas.
   Usa `memchr` para localizar el primer byte del ancla y después comprueba el
   ancla completa, la alineación y el bloque. El contrato del parche no cambia.
5. **Mantenimiento sin repetir el escaneo completo.** Tras un resultado
   `PATCHED` o `ALREADY_PATCHED`, el nativo conserva las direcciones verificadas,
   asociadas a PID, `startTicks` y ejecutable. En llamadas posteriores revalida el
   proceso y los bloques completos de esas direcciones; si siguen parcheados,
   devuelve `ALREADY_PATCHED` sin recorrer toda la memoria. Si la identidad o un
   bloque dejan de coincidir, descarta la caché y vuelve al recorrido normal.

### Reintentos, tiempos y cierre

- Antes de verificar el parche, el ciclo espera **500 ms** entre intentos; después
  espera **5 segundos** entre mantenimientos. Son pausas entre llamadas, no una
  garantía de duración total de cada ciclo.
- `NOT_FOUND` e `INCOMPLETE` se reintentan únicamente si no hubo intento de
  escritura, bytes escritos ni indicios de mutación parcial o desconocida.
  Una comprobación incompleta de mantenimiento no demuestra que el parche haya
  desaparecido. Los demás fallos se registran y detienen el worker.
- El presupuesto previo al primer parche sigue siendo **10 minutos desde la
  solicitud de escaneo**, ahora hecha al arrancar, no desde un Login del cliente.
  Una vez verificado el parche, ese presupuesto no corta el mantenimiento.
- La sesión anterior se cancela al iniciar otra; el cierre del juego o de la app
  detiene su worker. También se comprueba que el proceso encontrado siga vivo.
- **Glue es diagnóstico, no disparador ni requisito.** Se siguen registrando los
  eventos observables de login/autenticación. Un log vacío o tardío no impide
  parchear, y el envío de Enter del antiguo botón no es el T0 del autologin actual.

### Verificación de esta revisión

- APK con autologin `2297f602…`: instalada en el X8 conservando datos; el usuario
  confirmó «funcionó!». Logcat acredita `PATCHED complete=true` y mantenimiento
  `ALREADY_PATCHED`. La captura de `Connection.log` quedó vacía: no se usa como
  prueba de autenticación ni como medida de Login T0. **Parche verificado y login
  conseguido son evidencias distintas.**
- Pasaron las 13 pruebas existentes de `BattleNetSignInTest` (2),
  `ClassicForeverLoginFlowTest` (5) y `ClassicForeverPatchDebugTest` (6).
- APK posterior sin botón `4c38eda1…`: compilación correcta y descarga HTTP
  comprobada contra su SHA-256. Se entrega para descarga porque ADB se desconectó;
  su instalación y comprobación visual en el X8 siguen pendientes.
- Implementación: `WoWForeverScreen.kt`, `BattleNetSignIn.kt`,
  `native/forever-patcher/core/src/patch.rs` y
  `native/forever-patcher/src/production.rs`. El montaje del botón se retiró de
  `XServerScreen.kt`.

Las secciones siguientes conservan el historial anterior; los controles manuales,
estados de instalación y problemas allí descritos no sustituyen este flujo actual.

## Instalaciones anteriores y estado del X8

- Dispositivo WiFi: POCO X8 Pro Max, modelo `2602BPC18G`, Android SDK 36.
  Sus dos alias ADB corresponden al mismo teléfono.
- La revisión anterior documentada en el **POCO X4 GT USB** se instaló mediante
  `adb install -r --no-incremental`, **Success**, 12:19 UTC / 13:19 del teléfono.
  Se comprobó el hash del `base.apk` instalado. Sin desinstalar ni borrar datos.
- Paquete: `app.wowforever.mali`; versión `2.3.3-mali.3`, código `235`.
- Artefacto: `app/build/outputs/apk/modern/debug/app-modern-debug.apk`.
- SHA-256 comprobado en aquella instalación USB (no es el APK local actual):

  ```text
  5288fafac4fd8563842e24034f5e0bf41badfc2947266a6d02d15e63db16cf4a
  ```

- **X8 actualizado y conectado** por `100.81.186.96:44095`. Se comprobó que el
  SHA-256 del APK local coincide con su `base.apk` instalado:

  ```text
  c96ff2f6061b13173902f5f1c0029ef2304bb8add960e693a0dd77690d73a2c3
  ```

  `lastUpdateTime`: 14:44:52 del teléfono / 13:44:52 UTC. Se conserva el paquete,
  versión y código anteriores; no se borraron datos.
- **Login CF** aparece en la cabecera del menú rápido en todas las pestañas y
  abre los controles al principio de Tools. **Enviar login y escanear** no tiene
  casilla ni deshabilitación por readiness: cuenta → Tab → contraseña → Enter
  → solicitud de parcheo. No espera a descubrir el proceso para enviar Login;
  la solicitud de parcheo puede quedar encolada mientras termina FIND.
- La revisión actual muestra además **Enviar login y escanear** directamente
  sobre el juego, sin abrir menú ni panel. En el X8 se observó completo,
  habilitado y pulsable; no hay casilla previa.
- Si falla Enter no se solicita parcheo. Si falla la solicitud después de Enter,
  se informa que el Login sí se envió. No se exige reiniciar la secuencia para
  otra pulsación explícita. Un worker terminado no se anuncia como activo.
- La instalación inicial del X8 (`89895ca7…`, 12:46 locales) sigue registrada
  en `poco-x8-pro-max-overlay-install-20261108.json`; es evidencia histórica.

## Pruebas y resultados

| Prueba | Resultado y límite de la evidencia |
|---|---|
| Identificación del cliente ARM64, ensayos anteriores | Se reprodujeron y corrigieron el límite PE insuficiente y la exigencia incompatible de igualdad del código cargado con el EXE. Después, descubrimiento `VALIDATED`. Detalles y pruebas nativas en `MALI_PORT.md`. |
| Autenticación anterior | Se observó resultado de autenticación 0 seguido de error fatal 309 y `store_not_found`. No demuestra que el 309 tenga una única causa ni equivale a entrar en reinos. |
| Parche tras intento, ensayo `081445` | Almacén validado, `PATCHED` y cuatro mantenimientos `ALREADY_PATCHED`. Sin timestamp controlado de pulsación de Login ni entrada a reinos. |
| Mantenimiento extendido, ensayo `084210` | `PATCHED` y otros 13 mantenimientos positivos. Después, `INCOMPLETE/read_coverage` con dos errores de lectura; se retiró la autorización de reintento. No prueba que el parche desapareciera. |
| Flujo de login explícito | Última verificación: `ClassicForeverLoginFlowTest` 5 pruebas y `ClassicForeverPatchDebugTest` 6, sin fallos, errores ni omitidas. Comprueban Enter antes de solicitar el parcheo, fallos, nueva pulsación y conservación de SEARCHING con solicitud anticipada. Logs `login-then-patch-assemble.log` y `login-then-patch-final-assemble.log`: BUILD SUCCESSFUL. La corrección final de liveness solo requirió recompilar, sin repetir las pruebas ya correctas. Anteriores: 43 focalizadas y luego Flow/Retry 5 + 2. No equivale a autenticación real. |
| Botón oculto en Tools | Reproducido en USB: quedaba bajo el viewport. Se adelantaron confirmación y acción y se diferenciaron los logs de descubrimiento de los de escaneo. |
| USB `102156` y `103057` | Nueve FIND y cero INSPECT/APPLY en cada ensayo; en el segundo, confirmación disponible y envío visible pero deshabilitado antes de confirmar. Sin envío de credenciales. |
| Overlay en USB `113314` | Un toque virtual UHID verificado abrió **Login CF**; otro en **Cerrar** cerró el panel. Esto acredita esas acciones en el POCO X4 GT, no el táctil físico del X8. |
| Juego aparentemente atascado en USB `113314` | La imagen de la cinemática permaneció sin avance visible tras Esc y un toque en el juego. Había procesos Wine activos y consumo de CPU. No se estableció la causa ni un bloqueo total de Android. Se detuvieron los intentos de entrada y se cerró el ensayo. |
| Cabecera del menú USB `115948` | Desde Controles, un toque virtual UHID en Login CF abrió el diagnóstico al principio de Tools. La casilla bloqueante seguía presente: mover el acceso no resolvía ese problema. Nueve FIND y cero INSPECT/APPLY; sin credenciales. |
| Acción directa USB `121429` | Revisión `8ed9c248…`: cabecera pulsable, casilla ausente y botón Enviar login y escanear con ancestro `clickable=true`, `enabled=true`, bounds `[300,448][860,580]`. Verificado en árbol de accesibilidad y captura. No se pulsó la acción ni se enviaron credenciales. La revisión final añade únicamente la comprobación del worker terminado; el flujo y la UI no cambiaron. |
| Overlay directo X8 `140327` | Revisión `c96ff2f6…`: botón visible sin menú, `clickable=true`, `enabled=true`, bounds `[2056,52][2720,208]`. Un toque ADB lo activó y apareció «Login enviado; parcheo solicitado». La captura posterior muestra la cuenta guardada completa y la contraseña vacía; `Connection.log` seguía con 0 bytes. No se verificó envío efectivo de Login, autenticación ni T0 del cliente. 1131 FIND, cero INSPECT y cero APPLY, pese a WoW activo. No acredita el táctil físico. |
| X4 restaurado `152313` y continuación `current-login` | APK `9665138c…`: `PATCHED`, tres mantenimientos `ALREADY_PATCHED` y posterior reenvío de login sin reiniciar el juego. Pantalla **Choose Your Experience Preset**, confirmada por el usuario como posterior al login. **Login funcional conseguido**; no es una medición controlada del primer intento. |

Los identificadores abreviados anteriores corresponden a directorios
`trial20261108T<identificador>Z-*` bajo
`build/classic-forever-diagnosis-20261107/`.

## Problemas pendientes

1. **Táctil físico del X8:** la instalación y la activación del botón por ADB ya
   están comprobadas, pero no equivalen a comprobar una pulsación física.
   No se atribuye el problema a que AndroidView absorba los toques.
2. **Cinemática sin avance en USB:** causa no determinada. No seguir enviando
   teclas o credenciales a ciegas ni confundirlo con un fallo demostrado del scanner.
3. **Descubrimiento en X8:** no llegó a `VALIDATED` durante el ensayo, aunque
   WoW estaba activo con el mismo UID que la app. Se conservaron mapas e
   identidad del proceso; el estado observado fue `NOT_FOUND`, con algunos
   `INCOMPLETE` iniciales. No hubo inspecciones ni escrituras del scanner.
4. **Primer intento y medición:** el login del X4 sí funcionó en la continuación
   documentada abajo. Sigue sin medirse T0 efectivo del cliente ni demostrarse
   entrada en el primer intento o en el mundo. En el X8 el login sigue sin
   verificarse; su captura anterior mostraba la contraseña vacía.
5. **Cobertura de lectura y estado de la UI:** el fallo de mantenimiento sigue
   existiendo y termina el worker. El login posterior del X4 demuestra que ese
   fallo no equivale a haber deshecho el parche. El botón pudo enviar Login y
   después informar que no podía iniciar el scanner ya terminado.

## Cierre del ensayo anterior de interfaz USB

- Ensayo: `trial20261108T121429Z-877d516a`.
- Colector finalizado; nueve inicios FIND, **cero INSPECT y cero APPLY**.
- No se accionó **Enviar login y escanear**, no se enviaron credenciales y no
  hubo T0 medido ni reinos observables. Solo se abrió el menú y se pulsó su
  acceso Login CF. Captura: `touch-1794140195459351075-text.png`.
- Cierre mediante la guarda independiente: `host-stop`, 14.511.900 KiB libres.
  Comprobación posterior: sin proceso de la app, sin procesos guest Wine y sin
  archivo transitorio `login.txt`. Se conservaron datos y credenciales guardados.
- Evidencia actual: `build/classic-forever-diagnosis-20261107/`
  `login-then-patch-verification-20261108.json`.
- Evidencia USB: `capture.json` y artefactos `touch-*.json` del ensayo. Las
  capturas corresponden al panel y aviso inicial sin credenciales introducidas.

## Último ensayo en el X8

- Ensayo: `trial20261108T140327Z-x8-pro-max`, del 8 de noviembre,
  14:03:27–14:13:03 UTC. No se presenta como login correcto.
- Botón activado mediante `adb shell input tap 2388 130`. El primer intento
  con UHID no acreditó activación y no se cuenta como envío de Login.
- Cierre manual mediante `am force-stop`; colector terminado, app y guest
  Wine ausentes y `login.txt` ausente. No se borraron datos ni credenciales
  guardadas. No se utilizó la guarda independiente de los ensayos USB anteriores.
- Evidencia: `build/classic-forever-diagnosis-20261107/`
  `trial20261108T140327Z-x8-pro-max/`: `capture.json`, logcat, capturas antes y
  después, árbol de accesibilidad previo, mapas/identidad y comprobación de
  instalación/cierre. El volcado de UI posterior correspondía a otra actividad
  y no se usa como evidencia del juego.
- No se ha cambiado código ni repetido compilación o pruebas unitarias durante
   este ensayo. El protocolo de medición está en `MALI_PORT.md`, sección
   «Historical controlled saved-login validation protocol».

## Login conseguido en el X4: análisis y versión de referencia

### Qué cambiamos antes del positivo

1. **Retiramos las optimizaciones experimentales**, restaurando exactamente
   `native/forever-patcher/src/production.rs` y `core/src/patch.rs` a sus copias
   anteriores. La versión positiva no usa el resolver rápido por PE/RVA ni el
   barrido con `memchr` de aquella propuesta. No se cambió el contrato de claves.
2. **Recuperamos el flujo histórico en `WoWForeverScreen.kt`:** para Classic
   Forever se cargan sus credenciales guardadas, no las de Battle.net oficial,
   y se escribe el `login.txt` transitorio usado por el cliente. Se recuperó
   también la inspección automática desde el arranque, no solo FIND: no espera
   al botón ni a Glue. El diff exacto está conservado con los artefactos.
3. **Recompilamos JNI y APK e instalamos la revisión resultante en el X4**,
   conservando datos y credenciales. Se verificó que el APK instalado era el
   construido y que incluía el JNI y contrato esperados.
4. **Dejamos producirse el primer intento y parcheamos la misma ejecución.**
   Tras salir de la cinemática con un Escape breve se vio Connecting; después
   llegaron `INSPECT VALIDATED`, `APPLY PATCHED` y `patch-verified`.
5. **Reenviamos las credenciales sin reiniciar el juego**, desde el botón visible
   **Enviar login y escanear**, usando las credenciales Classic Forever ya
   guardadas. La pulsación finalmente acreditada utilizó UHID táctil con la
   transformación de coordenadas comprobada. La app envió cuenta → Tab →
   contraseña → Enter; no se usó el panel antiguo de reintento por campos.
6. Se observó **Choose Your Experience Preset**. El usuario confirmó «funcionó
   el login!» y aclaró «esa pantalla es la posterior al login». Este es el
   resultado positivo, no solamente el mensaje de estado del launcher.

### Cronología comprobada

Horas del teléfono, **8 de noviembre de 2026, UTC+01:00**:

| Hito | Hora / evidencia |
|---|---|
| Inicio del escaneo automático | 16:28:00.294; origen de los tiempos del worker, no T0 de Login. |
| Proceso validado | 16:28:04.857; +4.563 ms. |
| Escape para salir de la cinemática | Acción acotada entre 16:29:50.132 y 16:29:54.688; después se capturó Connecting. |
| Almacén validado | 16:30:02.679; +122.385 ms, cobertura completa y cero errores. El último INSPECT duró 4.643 ms. |
| Parche aplicado | 16:30:07.332; +127.038 ms. APPLY duró 4.651 ms; `patch-verified` a las 16:30:07.335. |
| Mantenimientos positivos | 16:30:21.675, 16:30:35.998 y 16:30:50.511: `APPLY ALREADY_PATCHED`, cobertura completa. |
| Fin posterior del worker | 16:31:04.298: `APPLY INCOMPLETE/read_coverage`, un error de lectura. No es una operación de reversión. |
| Reenvío acreditado desde el botón | Toque UHID entre 17:40:05.231 y 17:40:05.409. La captura inmediata muestra Connecting y «Login enviado, pero no se pudo iniciar el parcheo». |
| Resultado final | Pantalla posterior al login y confirmación del usuario. No quedó registrado el instante exacto de transición a ella. |

Hubo intentos de control anteriores que no deben contarse como autenticaciones:
`adb input tap` fue rechazado por `INJECT_EVENTS`; la pulsación registrada a las
17:11 acreditó entrega de entrada, pero su captura posterior aún mostraba el
formulario vacío. No se convierten sus timestamps en T0 efectivo de WoW.

### Qué explica el resultado y qué no podemos atribuir todavía

- **La secuencia que funcionó fue intento inicial → almacén disponible → parche
  en RAM → reenvío de Login en el mismo juego.** Es coherente con los positivos
  anteriores, donde el almacén aparecía después de intentar conectar.
- El `INCOMPLETE` posterior quitó la verificación activa y terminó el worker,
  pero no deshizo el parche ya escrito. Al reenviar Login, el intento de activar
  ese worker terminó rechazado **después de Enter**. El mensaje de error de la
  superposición no impidió que WoW autenticase usando el estado ya parcheado.
- Se restauraron varias cosas juntas: **no hay una prueba A/B que permita culpar
  a una sola optimización ni identificar una única corrección como suficiente**.
  Sí tenemos una combinación concreta con login real conseguido.
- Los **127,038 s son desde el arranque del escaneo e incluyen la cinemática**;
  no son 127 s desde pulsar Login. `Connection.log` seguía vacío y el Enter solo
  se marcó en el estado en memoria de diagnóstico: no tenemos T0 efectivo del
  cliente ni latencia de autenticación. Tampoco se ha validado todavía el primer
  intento desde un arranque nuevo, la entrada al mundo o este resultado en el X8.

### Artefacto positivo y pruebas conservadas

- Dispositivo: **POCO X4 GT**, modelo `22041216G`, Android SDK 34, USB
  `Z58HPVKFKRX87PZT`. Paquete `app.wowforever.mali`, versión `2.3.3-mali.3` / 235.
- Cliente visible: `1.60.1 (70862)`, Release arm64. La app mantuvo PID `21474`;
  a las 18:01 seguía ese mismo proceso, sin reinicio durante el reenvío.
- APK positivo conservado: `build/classic-forever-diagnosis-20261107/`
  `trial20261108T152313Z-restored-preopt/installed-base.apk`.

```text
APK SHA-256:      9665138c6b878d049c77e180c56f1aba8a07338f7704722f25bbb3ea4ba762a4
JNI SHA-256:      3cb2289b03afab232b84ad4a6ae5018700f60feadf5fd811080583b65ecc1961
Contrato SHA-256: 212cda7a7972ed93541a75728b78018c3627667391ecbe28426e8695ef846469
```

- En ese directorio están `apk-hashes.txt`, `native-results.json`,
  `logcat-uid-10384-full.txt`, `escape.json` y las capturas del primer intento.
  Se han conservado además `source-restoration.txt`, `historical-flow-kotlin.diff`,
  `verification-summary.txt` y `historical-flow-repair-gradle.log`, antes ubicados
  en `/tmp/opencode/patch-opt-revert/`. El resumen de verificación corresponde
  a la restauración inicial; el APK intermedio `d0d13a16…` que cita no es el APK
  positivo final, que incorpora también la recuperación del flujo histórico.
- Continuación: `build/classic-forever-diagnosis-20261107/`
  `trial20261108T-current-login/`: `verified-button-touch.json`,
  `after-verified-button-touch.png` y **`post-login-experience-preset.png`**.
  Se conserva el log posterior como `logcat-parent-post-login-full.txt`.
- Verificación previa de la restauración: 14 pruebas nativas de producción,
  10 `patch_tests`, 5 `scan_overlap` y 19 Kotlin pasaron; JNI y APK compilaron.
  Después se recompiló al recuperar el flujo histórico. La prueba adicional
  `process_integration` no llegó a ejecutar por faltar
  `CARGO_BIN_EXE_store_holder`; no se presenta como aprobada.
- **Esta revisión solo analiza y registra lo ocurrido:** comprobación de
  artefactos, hashes, código, logs y capturas, sin cambios de código, nueva
  compilación, repetición de pruebas ni nuevos intentos de login.
