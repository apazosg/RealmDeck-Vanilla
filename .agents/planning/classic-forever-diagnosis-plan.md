---
id: classic-forever-diagnosis-2026-11-07
state: in_progress
date: 2026-11-07
---

## Carácter histórico

Este plan conserva sus fechas, metadatos y resultados de noviembre de 2026, incluido el estado original `in_progress`; no constituye instrucciones vigentes ni autorización para ejecutar sus propuestas. Sus referencias al envío manual como requisito y a la ausencia de staging/escaneo automático corresponden a aquella revisión. El flujo actual prepara `login.txt` también para Classic Forever y activa el scan al detectar visualmente el login, no al arrancar la sesión; véanse la [spec 003](../../specs/003-login-classic-forever/spec.md) y el [README](../../README.md#controls-and-signing-in). El control manual envía las credenciales guardadas, pero no dispara el scan. Esta delimitación no cambia ni da por completadas las pruebas históricas del plan.

## Summary

Plan de pruebas y correcciones para el login de Classic Forever en
`wow-forever-mali`, incluyendo la integración de
<https://cdn.gpon.com.co/status.json> para consultar las builds anunciadas y el
estado del servicio.

La evidencia disponible de Mali termina en proceso reconocido, autenticación con
resultado 0, error 309 y `store_not_found`, sin escritura del parche. El usuario
precisa que en las pruebas de referencia el parche se aplicaba justo después de
pulsar Login con la cuenta. La prioridad es medir esa ventana desde la pulsación
real y observar la fase de reinos que falta en los diagnósticos actuales. Las
diferencias entre scanners todavía no demuestran la causa del 309.

**Ejecución parcial (actualizada 2026-11-08).** Se ha preservado el árbol previo y verificado
el baseline del dispositivo original. El feed informativo y la instrumentación
Kotlin están implementados y tienen verificación unitaria focalizada; no se han
cambiado el scanner ni el contrato nativo.
La excepción anterior del gate Kotlin inició la búsqueda al arrancar. Dos
ensayos de esa revisión posteriores al intento de login acreditan `PATCHED` y mantenimiento
`ALREADY_PATCHED`; el último terminó la verificación por cobertura incompleta.
No se ha completado el reintento con credenciales ni la entrada a reinos/mundo.
La decisión posterior sustituye ese autologin/escaneo por un envío explícito de
credenciales guardadas: al arrancar solo se descubre el proceso y se espera la
acción «Enviar login y escanear». El overlay de acceso está instalado en el X8,
pero el primer envío físico controlado sigue sin completarse. P2 sigue pendiente;
P3/P4 quedan condicionados a evidencia discriminante, no autorizados por un 309
o por ausencia de almacén. El plan no está terminado ni se mueve a `done`.

## Content

### 1. Punto de partida y calidad de la evidencia

| Hallazgo | Consecuencia para el plan |
|---|---|
| Observación del usuario, 2026-11-07: «en todas nuestras pruebas, el parche se aplicaba justo después de pulsar el botón de login con la cuenta». | La pulsación real de Login es T0 del ensayo. Preparar el lector antes permite observar esa ventana; la ausencia de parche antes del envío no es por sí sola un fallo. |
| En las últimas pruebas documentadas, discovery devuelve `VALIDATED`, inspect devuelve `NOT_FOUND / store_not_found` y no hay apply. | Distinguir reconocimiento del proceso, almacén validado y escritura verificada en todas las pruebas. |
| En un intento: Glue 18:42:32.905, auth 0 a las 18:42:35.469, fatal 309 a las 18:42:36.418 y detección del Glue por la app a las 18:42:36.488. | Registrar tiempo del evento y de su lectura: el vaciado tardío del log puede retrasar el gate. |
| Ya hubo muestras tempranas de memoria anónima RW/RWX y de la imagen PE completa sin claves conocidas. | Adelantar el escaneo o añadir RWX no se presenta como arreglo demostrado; repetir solo con una observación o variable nueva. |
| La evidencia ARM64 de RealmDeck llegó a lista/conexión de reino y documentó un rechazo explícito de identidad del grupo 8; después se consiguió parche y entrada al mundo con otro intento en el mismo proceso. | Comparar etapas de protocolo, además de contadores de memoria. La build de aquella prueba era 70450. |
| El script Linux público consultado el 2026-11-07 conserva las 12 claves, estructura y sustitución del grupo 8 del contrato local. Ambos códigos aceptan cualquier byte 37 con bytes 38–39 a cero. | No hay evidencia para inventar nuevas claves, relajar la validación ni recuperar el antiguo arreglo de padding. |
| El feed consultado el 2026-11-07, con `updated=2026-11-07T19:11:58Z`, incluye `1.60.1.70862`, `realm.login=true`, `realm.world=true` y `maintenance=false`. | La build está anunciada en esa consulta; no prueba soporte ARM64 ni disponibilidad durante los intentos anteriores. |
| El árbol de trabajo contiene cambios previos, incluidos el bridge nativo y el reintento de credenciales. Baseline reconciliado: el APK instalado y el local coinciden y declaran `2.3.3-mali.3`/235; la nota anterior sobre `.2`/234 estaba desfasada. | Procedencia documentada en `MALI_PORT.md`; preservar los cambios previos. El reintento ya existe y no se reimplementa. |

**Hipótesis a discriminar [ASSUMPTION]:** el envío del login podría hacer disponible
el almacén, y el scanner de Mali podría observar demasiado tarde esa ventana; otra
posibilidad es que el flujo falle antes de la fase que lo utiliza. La observación
del usuario fija la correlación temporal del parche, pero la creación del almacén
y su dependencia exacta de autenticación/reinos siguen por medir. No se presupone
que haya que esperar a autenticación completada o conexión al reino para buscarlo.
La asociación de 309 con «no realms available» es una pista, no una decodificación
demostrada de este cliente ni una causa confirmada. La ausencia de un evento en un
log que no lo emite tampoco demuestra que esa fase no haya ocurrido.

### 2. Integración propuesta del endpoint

#### Comportamiento visible

- Consultar el feed cuando esté seleccionado Classic Forever y mostrar:
  - Build local, obtenida de `.build.info` del producto `wowf`.
  - «Build anunciada por Classic Forever», «Build no anunciada» o «Sin datos
    actuales», según la respuesta y su frescura.
  - Estado anunciado de login, mundo y mantenimiento, más el mensaje de servicio
    cuando exista, como texto plano acotado.
  - Fecha del estado publicado y de la última consulta; acción «Actualizar estado».
  - Lista de builds anunciadas en un detalle desplegable.
- Una build anunciada no se etiqueta como «ARM64 verificado» ni como «parcheado».
- **Propuesta para aprobar:** información no bloqueante. Una build no anunciada,
  mantenimiento, un timeout o un feed caído permiten seguir usando «Jugar» con el
  estado visible. La disponibilidad anunciada tampoco obliga a iniciar un login.
- La política de cliente sigue siendo obtener la última versión mediante el
  actualizador existente. El feed no elige una build para descargar. La versión
  publicada por Blizzard y la admisión anunciada por Classic Forever son datos
  distintos, que pueden discrepar legítimamente.

#### Datos, transporte y ciclo de vida

- Añadir un componente pequeño `ClassicForeverStatus.kt` en el paquete de la
  pantalla WoW: modelo, parser, consulta y caché; reutilizar OkHttp/`Net.http`.
- Consumir `schema`, `updated`, `clientBuilds`, `realm.name/login/world`,
  `maintenance`, `message` y `message_en`. Reconocer `schema=1`; tolerar campos
  extra. Los campos opcionales ausentes se representan como desconocidos.
- Comparar versiones completas normalizadas como cadenas, no como decimales ni
  mediante coincidencia parcial del número final. Lista ausente, vacía o inválida
  significa admisión desconocida, no rechazo de todas las builds.
- Leer la build local sin depender de que responda el servicio de Blizzard:
  `checkVersion()` combina ambas operaciones y puede devolver `null` por red.
  Reutilizar el lector local comprobando producto y selección de fila; si la
  instalación es ambigua o ilegible, mostrar build desconocida.
- GET HTTPS al endpoint fijo, sin credenciales ni identificadores de usuario;
  límite propuesto de respuesta 64 KiB y timeout total de 6 s. No aceptar un
  downgrade a HTTP. Cancelar la llamada al cancelar su tarea.
- Guardar solo la última respuesta validada y su instante de consulta en el
  almacenamiento privado de la app. Un fallo no sobrescribe la última buena.
- Frescura propuesta: 15 minutos tanto desde `updated` como desde la consulta.
  Un timestamp inválido o incoherente con el reloj impide presentar el dato como
  actual. La caché antigua puede mostrarse como «último dato conocido», sin verde
  de compatibilidad/disponibilidad actual.
- Actualizar al entrar/volver al modo privado si falta información fresca y por
  acción manual; una sola consulta concurrente. Cambiar carpeta o finalizar una
  actualización recalcula la comparación con la build local. Un resultado tardío
  no debe aparecer asociado a otra carpeta o al modo Battle.net.
- La consulta es asíncrona y no se añade como requisito previo del autoarranque.
  Los campos del feed sobre el launcher Windows/Linux y addons no alimentan el
  actualizador del APK Android ni el contrato de memoria.

**Discrepancia a verificar:** el código actual omite el chequeo de versión en el
autoarranque privado y oculta su tarjeta/botón de actualización mediante
`!classicForever`; la documentación describe actualización al último cliente.
Comprobar el flujo completo y recuperar, si falta, el acceso al actualizador latest
ya acordado. No convertir la lista del feed en un bloqueo o selector de versiones,
ni introducir descargas automáticas nuevas como efecto de consultar el estado.

### 3. Pruebas diagnósticas, en orden

#### P0 — Baseline reproducible

1. Revisar de nuevo branch, estado, diferencias y trabajo concurrente. Identificar
   qué cambios previos constituyen la base autorizada, especialmente los archivos
   aún sin seguimiento. Separar las nuevas modificaciones para poder revisarlas y
   hacer commits sin incorporar trabajo ajeno.
2. Registrar commit/diff de partida, versión y SHA-256 de APK/JNI/contrato, build y
   hash del EXE, producto, runtime y modelo/Android del dispositivo. Usar alias
   local para el dispositivo; sus identificadores y datos de cuenta quedan fuera
   de informes versionados.
3. Usar primero el dispositivo original de la incidencia y la instalación actual.
   El feed y la build se vuelven a consultar: 70862 es una observación, no un pin.

#### P1 — Instrumentación de la fase de reinos

1. Extender `ClassicForeverLoginSignal.kt` y `ClassicForeverPatchDebug.kt` para
   producir eventos estructurados de: Glue, autenticación, solicitud/resultado de
   lista de reinos cuando sea observable, conexión al reino, rechazo de identidad
   con grupo numérico, error fatal, almacén y apply.
2. Conservar lectura incremental, límites, tratamiento de rotación/truncado y
   filtrado de eventos antiguos. Identificar cada nuevo intento dentro de la misma
   sesión; mantener la observación después del primer Glue y durante el reintento.
3. Registrar solo tipos/códigos y tiempos permitidos, nunca líneas completas,
   cuentas, tokens, direcciones de memoria o contenido del proceso. Mantener un
   resumen del último hito y último error para que los escaneos no los expulsen de
   la lista acotada del overlay.
4. Registrar T0 desde la acción que pulsa Login con la cuenta preparada, usando un
   marcador de control o una anotación con incertidumbre explícita, sin capturar
   los campos. Distinguirlo del timestamp de Glue y del instante en que se lee.
   Correlacionar relojes si el marcador procede del host; no restar directamente
   tiempos de relojes distintos. Registrar inicio/fin de cada scan, primer bloque
   estrictamente validado, apply y postverificación como deltas respecto de T0.
   La primera detección acota la aparición del almacén, no mide necesariamente su
   creación exacta. Una llamada nativa larga también puede retrasar la observación:
   medirlo antes de atribuir el retraso exclusivamente al flush.
5. Si el cliente no expone una fase, marcarla `NO_OBSERVABLE`. Ajustar el parser a
   formatos realmente observados y fixtures saneados, sin inventar una línea que
   luego se use para afirmar que faltó la fase.

#### P2 — Ensayo físico discriminante

1. Con feed e instrumentación verificados, preparar un intento con envío controlado
   desde el formulario y cuenta configurada, registrando el estado anunciado.
   Observar brevemente antes del envío y pulsar Login una vez, marcando T0. Un
   autologin previo invalida ese tramo como control «antes del primer login»; usar
   un lanzamiento de prueba con envío manual conservando las credenciales guardadas,
   o declarar ese control no disponible si no se puede preparar con el flujo actual.
   Mantener inicialmente el worker actual y sus 90 s desde la detección de Glue,
   documentando también esa diferencia respecto de T0.
2. Correlacionar descubrimiento, cobertura elegible, candidatos, escrituras y eventos
   de conexión, con especial atención a los primeros segundos después de T0. Si
   hace falta observar antes del gate actual, preparar una sonda de solo lectura
   del mismo proceso propio antes de la pulsación y medir su cobertura/cadencia.
   Esta observación sincronizada tiene un objetivo distinto a repetir los barridos
   tempranos genéricos ya realizados. Registrar «no observado» por separado de
   «rechazado»; ausencia antes del envío no cuenta como fracaso del parche.
3. Aplicar la siguiente decisión según la evidencia:

| Resultado | Siguiente acción |
|---|---|
| Se detecta un almacén válido tras T0 y antes de que el worker lea Glue. | Priorizar el retraso del gate y la preparación del scanner; comprobar la vida del candidato y aplicar P3 según lo observado. |
| Respuesta explícita de reinos vacíos/rechazados antes de conectar al reino. | Investigar producto/build/configuración/subregión/variante y disponibilidad real del servidor; no cambiar las claves para solucionar ese resultado. |
| Se conecta al reino y aparece rechazo explícito de identidad del grupo 8. | Priorizar scanner/timing y aplicar la propuesta P3 si el candidato no llega a validarse/aplicarse. |
| Se observa un almacén válido, pero apply no lo usa o llega demasiado tarde. | Comparar retrasos y vida del candidato; corregir el camino inspect→apply. |
| Hay escritura verificada, pero persiste 309 u otro error. | Reintentar una vez sin cerrar el proceso y comprobar mantenimiento; investigar por separado la etapa de conexión que falla. |
| No hay almacén ni visibilidad suficiente de reinos. | Resultado inconcluso. Buscar una observación adicional o control positivo antes de repetir barridos idénticos o adaptar el contrato. |

4. Si existe un entorno de control disponible, comparar la misma build actual:
   RealmDeck ARM64 en el mismo dispositivo es el control más directo, siempre que
   ya pueda lanzar esa instalación. Un éxito x86 de la misma build solo confirma
   una ruta de servidor/cliente x86. No equiparar el éxito histórico 70450 a un
   control contemporáneo 70862 ni modificar otro repositorio para fabricarlo.
5. Verificar configuración efectiva: producto `wowf`, ruta `_forever_`, EXE ARM64,
   argumentos/cwd, fichero privado realmente seleccionado y portal por nombre.
   Comparar únicamente parámetros relevantes y no secretos con un control válido.
   Una corrección de configuración necesita una discrepancia observada; no cambiar
   región, arquitectura anunciada o protocolo por conjetura.

#### P3 — Correcciones nativas propuestas, condicionadas al diagnóstico

**Excepción autorizada por el usuario (2026-11-07), limitada al gate Kotlin:**
tras observar «ESPERANDO LOGIN» sin inicio de FIND, el usuario pide iniciar la
búsqueda al arrancar WoW y solucionar esa dependencia. Se sustituye únicamente
el gate Glue: búsqueda inmediata, con un presupuesto de 10 min desde el arranque del
worker medido con reloj monotónico, pausas de 500 ms y mantenimiento cada 5 s
tras verificar. El plazo no depende de detectar Login ni se reinicia al leerlo;
su origen es la sesión, **no T0**. El presupuesto conserva margen para la
cinemática/formulario sin una búsqueda indefinida; no se presenta como cadencia
óptima medida. Glue sigue siendo instrumentación, nunca autorización de escritura.
El plazo se comprueba entre operaciones y antes del primer apply; no interrumpe
una llamada nativa ya en curso. Se preservan identidad, validaciones y
apply/verificación actuales. Las demás
filas nativas y el éxito de login/reinos siguen pendientes de evidencia. Esta
decisión reemplaza los 90 s tras Glue solo para este cambio de arranque.

Estas mejoras alinean el comportamiento con el puente funcional de RealmDeck.
Se abordan como cambio nativo propio, después del ensayo discriminante; no se
consideran demostración de que el error 309 desaparecerá.

| Diferencia actual | Corrección propuesta | Prueba decisiva |
|---|---|---|
| Se espera al Glue leído del log para descubrir y escanear. | Preparar el lector y la identidad del proceso antes del envío para cubrir la ventana Login→almacén. Aplicar al validar el bloque y la sesión, con medición desde T0; la mera pulsación no autoriza una escritura. | Almacén disponible tras Login con Glue leído tarde: medir detección/apply respecto de T0; cancelación o sesión ajena impide apply. |
| Selección `rw-p` y barridos que recomienzan desde cero. | Scanner progresivo de memoria privada anónima RW/RWX, ordenado por dirección, cursor/solape entre presupuestos y recuperación acotada ante errores de lectura. | Encontrar un bloque tras un límite de lectura y con un hueco ilegible anterior; excluir memoria compartida/de fichero. |
| Inspect y apply repiten un barrido completo. | Retener el candidato exclusivamente dentro de una sesión nativa y aplicar mediante token, revalidando proceso, mapa y los 480 bytes en el instante de uso. | Cambio de mapa/preimagen o PID reutilizado rechaza el candidato; apply no necesita otro barrido global. |
| La escritura depende de completar todo el barrido. | Adoptar el contrato de candidato local del puente funcional, con cobertura explícita y rechazo de ambigüedad observada. No basta con eliminar el chequeo de `complete`. | Un hueco ajeno no invalida automáticamente un candidato local revalidado; candidatos ambiguos o caducados no escriben. No se afirma unicidad global. |
| La cancelación Kotlin no interrumpe directamente el trabajo/escritura nativos. | Cancelación y vigencia dentro de la sesión nativa, coordinadas con apply; comprobarlas antes de escribir y al renovar/cerrar sesiones. | Tras el acuse de cancelación no comienza ninguna escritura; una sesión antigua no actúa sobre un lanzamiento nuevo. |
| Tras escribir se releen solo los 32 bytes destino. | Releer el bloque entero y exigir que solo cambien los 32 bytes del grupo 8; contabilizar bytes escritos y bloquear nuevos applies de esa sesión tras escritura parcial o postcondición fallida. | Mutación colateral o escritura corta produce error terminal verificable, sin restauración ciega; `ALREADY_PATCHED` escribe cero. |
| Mantenimiento mediante nuevos escaneos completos y salida si se pierde el almacén. | Revalidar primero el candidato conocido; si desaparece sin escritura incierta, volver a búsqueda y retirar el estado «parcheado» hasta verificarlo de nuevo. | Recreación del almacén se detecta; un proceso terminado pierde inmediatamente el estado y el reintento habilitado. |

Preservar la identidad robusta adaptada a Wine de Mali (UID, proceso, inicio,
pertenencia al lanzamiento y PE/mapeos), la validación de 12×40 bytes, el ancla
intacta y la escritura limitada a la clave 8. Reutilizar las partes pertinentes de
`functional_full_scan.rs`/`functional_session.rs` con su procedencia, no importar
todo el launcher ni sustituir la identificación corregida por una búsqueda genérica.

Para el primer A/B de esta ruta, proponer pases de hasta 5 s, pausa de 1 s entre
pases de búsqueda y revalidación de mantenimiento cada 5 s. Revisar esa pausa según
la ventana post-Login medida, evitando añadir una espera antes de observar el envío.
La búsqueda sin parche termina como máximo a los 180 s de T0 medido, o antes si
acaba/cancela la sesión; espera previa al login limitada a 10 min. Si T0 no se puede
medir, declarar el origen temporal alternativo y no presentarlo como latencia desde
la pulsación. Tras verificar el parche, el mantenimiento continúa durante P4. Estos
son límites de ensayo. La política de producción que sustituya a los 90 s se decide
con los tiempos medidos y se añade al plan antes de integrar esa decisión.

#### P4 — Reintento y validación de extremo a extremo

- Revisar y probar el `ClassicForeverLoginRetry.kt` ya existente; actualmente exige
  parche verificado y confirmación separada de campos vacíos/enfocados.
- Tras `PATCHED/ALREADY_PATCHED`, completar un reintento con las credenciales
  privadas guardadas y el mismo proceso vivo. Verificar que no duplica campos,
  mezcla cuentas de Battle.net o envía la contraseña a otra ventana/sesión.
- Distinguir: parche verificado, lista de reinos, selección de personaje, entrada
  al mundo y permanencia breve. Si hay éxito, observar 5 minutos y repetir un
  arranque frío una vez para comprobar reproducibilidad. Esto no acredita sesiones
  largas, FPS, audio o compatibilidad general de dispositivos.

### 4. Matriz de verificación

| ID | Prueba | Resultado esperado |
|---|---|---|
| F1 | Feed válido con build local presente y ausente. | Clasificación exacta y estados login/mundo/mantenimiento independientes. |
| F2 | Feed con timeout/HTTP error/JSON inválido/schema desconocido o lista ausente/vacía. | Estado desconocido sin bloquear Play; conservar última caché válida. |
| F3 | Caché o `updated` antiguos, timestamp inválido/futuro incoherente. | Datos explícitamente antiguos/desconocidos, nunca confirmación actual. |
| F4 | Sin acceso a Blizzard, pero `.build.info` válida; producto equivocado o fila ambigua. | Comparación local disponible en el primer caso y desconocida en los demás. |
| F5 | Cambiar modo/carpeta, autoarranque, cancelar consulta y refrescar repetidamente. | Sin resultados cruzados ni llamadas duplicadas; arranque independiente del feed. |
| F6 | Nueva build latest no anunciada; feed incluye URLs de otros launchers. | Actualización al último cliente sigue disponible; ninguna URL ajena se usa para APK, cliente o contrato. |
| D1 | Marcador de pulsación y eventos de conexión nuevos, fragmentados, rotados, antiguos y de otro portal. | T0, timestamp de Glue y lectura diferenciados; solo eventos atribuibles al intento privado y salida saneada. |
| D2 | Glue y fatal en lotes distintos; segundo login en el mismo proceso. | Observación continua y error asociado al intento correcto. |
| N1 | Candidato válido RW/RWX, cruce de chunk/presupuesto, hueco ilegible y cambio de mapas. | Progreso, validación íntegra, cobertura honesta y caducidad de candidatos. |
| N2 | Cancelación, sesión sustituida, proceso cambiado, candidato ambiguo o preimagen alterada. | Cero escrituras nuevas no autorizadas. |
| N3 | Apply correcto, ya parcheado, escritura parcial y postimagen alterada. | Solo 32 bytes cambian; idempotencia y bloqueo tras error incierto. |
| E1 | Ensayo real con tramo previo al envío, pulsación Login y worker original, contrastado con observación de solo lectura cuando sea necesaria. | Medir T0→primer almacén→apply y T0→lectura de Glue; ausencia pre-Login no es fallo y los huecos de cobertura quedan explícitos. |
| E2 | Reintento tras parche, ventana cambiada y recreación del almacén. | Mismo proceso y destino correcto; una sesión inválida pierde la autorización de reenvío, conservando las credenciales guardadas. |
| E3 | Entrada al mundo y arranque frío posterior, si se alcanza ese punto. | Éxito reproducido y evidencia acotada al hardware/build/runtime ensayados. |

Aprovechar fixtures y tests existentes; añadir casos que cubran estos contratos y
fallos observables, sin duplicar todas las permutaciones ni depender de la red real
en los tests unitarios. El GET público y la prueba física son verificaciones aparte.

Comandos previstos, desde la raíz del repositorio y solo durante la ejecución:

```bash
./gradlew :app:testModernDebugUnitTest --tests 'app.gamenative.ui.screen.wow.*' --no-daemon
~/.cargo/bin/cargo test --manifest-path native/forever-patcher/core/Cargo.toml --locked
~/.cargo/bin/cargo test --manifest-path native/forever-patcher/Cargo.toml --locked
tools/build_forever_patcher.sh app/src/main/jniLibs/arm64-v8a/libforever_patcher_jni.so
./gradlew :app:assembleModernDebug --no-daemon
```

Ejecutar comprobaciones nativas/reconstrucción JNI cuando corresponda a sus cambios;
verificar que el APK contiene el JNI esperado antes de instalarlo preservando datos.
Los artefactos/capturas van fuera del control de versiones; los informes se reducen
a evidencia saneada en `MALI_PORT.md`. El directorio `docs/` está ignorado en este
repositorio. Al cerrar cada ensayo, preservar datos descargados y credenciales
guardadas, retirando únicamente el login transitorio según el flujo existente.

### 5. Referencias y archivos afectados previstos

- Estado y política actuales: [MALI_PORT.md](../../MALI_PORT.md), especialmente
  «Latest-version policy and read-only store investigation» y «Overlay patch
  diagnostics»; [README.md](../../README.md).
- UI/worker: `app/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt`.
- Lectura local/actualización: `WowClientDownloader.kt` en el mismo paquete.
- Diagnóstico/reintento: `ClassicForeverLoginSignal.kt`,
  `ClassicForeverPatchDebug.kt`, `ClassicForeverLoginRetry.kt` y sus tests.
- Nuevos archivos propuestos: `ClassicForeverStatus.kt` y
  `ClassicForeverStatusTest.kt`; separar otros helpers solo si simplifica probarlos.
- Fase nativa condicional: `native/forever-patcher/src/production.rs`, componentes
  de sesión/scan que se deriven de RealmDeck y
  `app/src/main/java/com/wowforever/launcher/ForeverPatchBridge.kt`.
- Referencia de diseño, no aprobación trasladada automáticamente desde otro repo:
  [US-002 de RealmDeck](../../../realmdeck-performance/.agents/specs/US-002.md),
  sus archivos `crates/forever-patcher-jni/src/functional_full_scan.rs` y
  `functional_session.rs`, y
  [evidencia ARM64](../../../realmdeck-performance/docs/arm64-forever-connection-progress.md).
- Feed: <https://cdn.gpon.com.co/status.json>. Contrato público contrastado:
  <https://cdn.gpon.com.co/linux/classic-forever-linux.py>.

## Implementation / Action Items

- [x] 1. Continuar el plan con feed no bloqueante y cambios nativos condicionados.
- [x] 2. Fijar baseline y procedencia, preservando el trabajo previo sin incorporarlo
  a commits nuevos.
- [ ] 3. Implementar feed, caché, comparación local y UI; verificar F1–F6.
- [ ] 4. Añadir hitos de conexión y cronología por intento; verificar D1–D2.
- [ ] 5. Ejecutar P2/E1 en el dispositivo original y documentar la rama resultante.
- [ ] 6. Corregir la discrepancia concreta de configuración/protocolo si se observa;
  si depende del servidor o falta visibilidad, documentar el bloqueo y siguiente
  dato necesario en lugar de declarar resuelto el login.
- [ ] 7. Si P2 justifica P3, ejecutar la paridad nativa y N1–N3, hacer el A/B y
  resolver con los resultados la política de tiempo de producción.
- [ ] 8. Verificar el reintento existente y, cuando haya parche, E2–E3.
- [ ] 9. Actualizar `MALI_PORT.md`/README con resultados y límites. Revisar diff,
  tests y procedencia; commits atómicos de feed, diagnóstico y corrección nativa
  cuando esta corresponda, incluyendo únicamente trabajo propio/autorizado.
- [ ] 10. Registrar qué hipótesis quedó confirmada/refutada/inconclusa. Completar o
  marcar bloqueadas las pruebas dependientes con motivo explícito; al terminar el
  trabajo aprobado, poner `state: done` y mover el plan a `.agents/planning/done/`.

## Open Issues

1. **Política aplicada:** el feed informa sin bloquear «Jugar», incluso con build
   no anunciada o información caída/antigua, conservando actualización latest.
   No se ha introducido bloqueo ni selección de descargas por `clientBuilds`.
2. **Orden mantenido:** feed e instrumentación antes de cualquier cambio nativo;
   sin evidencia discriminante no se reescribe el scanner como solución al 309.
3. **Baseline reconciliado:** APK instalado y local `.3`/235 coincidentes antes de
   editar, con cambios previos preservados y sin nuevos commits. La copia temporal
   inicial se perdió al reiniciarse el entorno; no se reconstruye una separación
   del trabajo previo a partir del diff completo ni se incorpora este a un commit.
4. **Dato técnico pendiente:** latencia desde pulsar Login hasta detectar/aplicar el
   almacén, relación con autenticación/reinos y disponibilidad de un control positivo
   con la misma build. La observación «justo después» no se convierte en un umbral
   numérico sin medición. Lo resolverán P1/P2; el feed por sí solo no lo resuelve.
5. **Decisión condicionada a P3:** duración/cadencia final de búsqueda en producción.
   Los límites del A/B no se convierten automáticamente en política del launcher.

### Estado de ejecución y bloqueos

- Feed, lectura local y UI implementados; pruebas de parser, frescura, límite de
  respuesta y selección local verificadas. No se han inyectado todos los fallos
  de transporte/caché/cancelación de F2/F5, por lo que no se marca F1–F6 completo.
- Instrumentación de Glue, autenticación, rechazo de identidad y fatal añadida;
  tiempos de evento/lectura y duración nativa diferenciados. La revisión corrigió
  la atribución tras rotación/truncado y la visualización del resultado de auth.
  Las 18 pruebas finales de señal/overlay pasan. Reinos siguen `NO_OBSERVABLE`.
- La captura del ensayo físico no sobrevivió al reinicio del entorno y no fue
  recuperable de logcat. No acredita apply, rechazo, tiempos ni éxito de login.
  Se detuvo el juego y se retiró solo `login.txt`, conservando datos y credenciales.
- El APK final se compiló e instaló preservando datos y verificando su hash;
  procedencia en `MALI_PORT.md`. No se arrancó después de la instalación final.
- El bloqueo de espacio se resolvió mediante la limpieza aprobada: se detuvieron
  dos capturas logcat y se borraron sus dos logs y cuatro APKs temporales. Se
  recuperaron 5,91 GiB y quedaron 14,04 GiB libres. No se desinstalaron aplicaciones
  ni se tocaron las descargas de WoW o las credenciales.
- Con autorización posterior se desinstalaron dos aplicaciones multimedia del
  usuario actual, liberando otros 3,15 GiB: quedaron 17,19 GiB. Se conservan
  WoW, sus descargas, las credenciales y las aplicaciones del sistema.
- La limpieza adicional solicitada recuperó otros 10,28 GiB: una carpeta de
  descargas ajena a WoW, 27 instaladores antiguos y una aplicación conservando
  sus datos locales (`uninstall -k`). Ahora quedan 27,48 GiB libres; no se tocaron
  documentos personales ni los datos necesarios para las pruebas de WoW.
- P2/E1 sigue bloqueado además por el control del primer envío manual con cuenta
  guardada. Sin T0 ni visibilidad suficiente de reinos, la hipótesis sigue
  **inconclusa**; P3/N1–N3 y el reintento físico E2–E3 no se ejecutan por conjetura.
- El vencimiento en primer plano solo retira la etiqueta de dato actual. La
  consulta se renueva al entrar/volver o manualmente, como define este plan;
  no se añade polling automático continuo al caducar un feed ya antiguo.
- En ensayos posteriores con el mismo APK se mantuvo el colector hasta el corte
  de 190 s y se capturó el panel: **ESPERANDO LOGIN — SIN PARCHEAR**, sin señal
  privada Glue nueva ni eventos de escaneo/aplicación/verificación. `Connecting`
  se vio en otro intento, no simultáneamente con el panel; Escape pudo cancelar
  la conexión. Evidencias y límites en `MALI_PORT.md`, sección «Patch-phase
  capture with a continuous collector». No se cambia el gate ni se marca P2/E1
  completo: siguen faltando T0 controlado y evidencia de reinos. Limpieza final
  verificada: cero procesos del UID y sin `login.txt`; cuenta y descargas intactas.
- Excepción posterior solicitada por el usuario: **implementado y probado el
  escaneo al arrancar**, sin gate Glue, con presupuesto monotónico de 10 min y
  comprobación antes del primer apply. No cambian el scanner nativo ni sus
  validaciones. Pasan 26 tests y el build; APK final instalado conservando datos.
  Ensayo `trial20261107T223838Z-a534b486`: 9 FIND y 42 INSPECT sin Glue privado,
  cero APPLY; no hubo almacén validado. La cinemática sí es observable, no el
  login ni los reinos; el intento de capturar el panel falló. Se resuelve el
  arranque del escaneo, **no** se dan P2/E1 ni el parche/login por completados.
  Guard de 190 s, cero procesos propios y sin `login.txt` al terminar; detalles
  y procedencia del APK en `MALI_PORT.md`, «User-authorized startup scanning».
- Recordatorio del usuario (2026-11-08): en nuestras pruebas «la clave solo
  aparecía justo después de intentar un login». El ensayo limitado a la
  cinemática valida el arranque del escaneo, no esa ventana posterior al intento.
  La siguiente validación debe observar un intento real de login, manteniendo
  el scanner activo antes, durante e inmediatamente después; no se vuelve a
  introducir Glue como gate ni se espera la clave durante la cinemática.
- Ensayo posterior `trial20261108T081445Z-acb51576`: tras confirmar y saltar la
  cinemática con Escape breve, se observó **Connecting** en el login real. Con el
  scanner ya activo, INSPECT validó el almacén y APPLY devolvió **PATCHED**, seguido
  de `patch-verified` y cuatro pares de mantenimiento INSPECT/APPLY con
  **ALREADY_PATCHED**, cobertura completa y cero errores de lectura. Se acredita
  el parche real en esa sesión, no solo el arranque de la búsqueda. El colector
  continuo conservó 117 eventos saneados sin truncado/salida inesperada; no capturó
  señales nuevas de Glue/auth/fatal ni un T0 de pulsación (autologin). No se marca
  P2/E1 completo ni se infiere la latencia desde Login o la creación exacta de la
  clave. Al final se vio el formulario vacío, no reinos; P4/E2 sigue pendiente de
  un reintento explícito con el mismo proceso parcheado. El guard de 190 s terminó
  el ensayo; verificados cero procesos propios, ausencia de `login.txt` y más de
  23 GiB libres. Evidencia en `MALI_PORT.md`, «Post-attempt store validation», y
  en `build/classic-forever-diagnosis-20261107/trial20261108T081445Z-acb51576/verified-result-summary.json`.
- Ensayo extendido `trial20261108T084210Z-a3ad882c`, mismo APK: almacén validado
  aproximadamente a +109,1 s y parche verificado a +113,7 s desde el worker,
  **no desde Login**. Se completaron otros 13 pares de mantenimiento con
  `ALREADY_PATCHED`. El panel capturado confirmó «PARCHEADO Y VERIFICADO» y
  mostró el botón de reintento, pero no se rellenaron credenciales ni se envió
  ese reintento. A +322,6 s, tras otro INSPECT `ALREADY_PATCHED`, APPLY devolvió
  `INCOMPLETE/read_coverage` con dos errores de lectura; el worker terminó y
  retiró la autorización de reintento. Esto no demuestra que desapareciera el
  parche ni autoriza relajar la cobertura. Sin T0 ni hitos nuevos de conexión,
  P2/E1 y P4/E2–E3 siguen pendientes. El guard terminó a 480 s; comprobación
  posterior: cero procesos propios, sin `login.txt` y 22,12 GiB libres. Resumen
  saneado en el `verified-result-summary.json` de ese ensayo y detalles en
  `MALI_PORT.md`, «Extended maintenance and retry-panel observation».
- Revisión de prioridad solicitada por el usuario (2026-11-08): recuerda que
  RealmDeck encontraba el almacén pocos segundos después del primer intento de
  login y propone usar Glue para detectarlo. La
  [referencia histórica](../../../realmdeck-performance/.agents/planning/patch-search-priority-plan.md)
  priorizaba memoria privada anónima RW/RWX,
  con fallback; los resúmenes no permiten identificar una región ganadora ni
  justificar direcciones fijas o tamaños aprendidos. La ruta fuente actual de
  RealmDeck limita el ámbito a esa clase, recorre en orden ascendente y conserva
  un candidato validado para apply/mantenimiento. Mali ya limita su búsqueda a
  anónima `rw-p`; no se inventa una subclase de prioridad a partir de esos logs.
- Comprobación temporal adicional, sin dispositivo: entre la captura local de
  **Connecting** y la recepción de `PATCHED` transcurrieron 11,477 s en el ensayo
  081445 y 6,073 s en el 084210. Son intervalos de recepción del host, **no T0**.
  En el último, INSPECT duró 4,602 s y APPLY repitió el barrido durante 4,621 s;
  los 113,7 s desde el arranque no son una demora medida desde Login.
- Siguiente diseño considerado, **no implementado en esta revisión**: conservar
  la búsqueda inmediata y tratar únicamente un `Glue login started` nuevo,
  atribuible al portal privado y a la sesión vigente, como señal de urgencia
  para la siguiente pasada. `ClassicForeverLoginSignal` ya reconoce esa línea,
  pero hoy se sondea en el mismo hilo entre operaciones JNI: su lectura puede
  retrasarse un barrido entero. Observarla independientemente permitiría medir
  ese retraso y despertar la siguiente pasada sin esperar la pausa; no interrumpe
  por sí solo un JNI en curso ni evita su barrido completo. No reiniciar plazos,
  invalidar el progreso repetidamente o crear workers/applies concurrentes.
  Glue no autoriza escrituras ni prueba disponibilidad del almacén; si falta o
  llega tarde, la búsqueda de arranque continúa. Los dos ensayos recientes no
  comunicaron Glue nuevo, por lo que no puede ser requisito. Retener y revalidar
  el candidato para eliminar el segundo barrido sigue siendo un cambio P3
  separado, sujeto a sus guardas y pruebas, no una consecuencia automática de
  cambiar el disparador Kotlin. No se ha cambiado código ni accedido al móvil.
- Investigación ampliada de los artefactos C136 guardados, solicitada por el
  usuario: se localizaron cuatro ejecuciones con candidato y apply positivo en
  `client136-priority-scan-20261022`, incluida su fuente histórica
  `recipe-snapshot` (no confundirla con el código actual de RealmDeck). En tres
  positivos el candidato se comunica en el primer sondeo de una pasada nueva.
  Los finales de esos sondeos acumulan aproximadamente el 48–57 % de los bytes
  del recorrido total, pero el scanner sigue leyendo después del primer hit;
  esos contadores **no identifican su región ni una franja para priorizar**.
  Los eventos no conservan dirección/rango/permisos/ordinal del almacén y no
  se localizaron snapshots de mapas de esas mismas sesiones. No se reconstruye
  una ubicación estable a partir de mapas de otras ejecuciones ni de múltiples
  `ALREADY_PATCHED` de una sola sesión. El resumen guided declara expresamente
  que falta el timestamp de Login; sus 83 529 ms son desde `SEARCH_STARTED`.
  Se comprobó además que `forever/contract.json` de RealmDeck y
  `app/src/main/assets/forever/contract.json` de Mali son exactamente iguales,
  sin imprimir claves: bloque de 480 B y escritura de los 32 B del grupo 8
  a offset relativo 284. La evidencia adicional necesaria para confirmar la
  ubicación aproximada es registrar, en el primer hit, metadatos saneados de
  su mapeo y progreso por grupo junto a los hitos de login/hallazgo/apply.
  Esta revisión sigue siendo de archivos existentes, sin cambios de código,
  pruebas nuevas, lecturas de memoria viva ni acceso al dispositivo.
- Nueva decisión del usuario para controlar el primer intento: «podemos tener un
  botón que introduzca los credenciales guardados, empiece a escanear y pulse
  login». Sustituye para Classic Forever el autologin por archivo y el escaneo
  automático de arranque: se conserva la detección del proceso propio al lanzar,
  pero la inspección de memoria espera una acción explícita de la sesión vigente.
  Secuencia implementada: confirmar formulario y cuenta vacíos/enfocados, rellenar
  cuenta, Tab, contraseña, solicitar el único worker de búsqueda y enviar Enter.
  Validar ambas credenciales antes de escribir; un cambio de sesión/foco, fallo
  parcial o armado rechazado impide Enter. Sin portapapeles ni registro de datos
  de cuenta; no se detectan automáticamente campos ni diálogos. El primer envío
  no exige PATCHED; el reintento previo mantiene esa exigencia. La solicitud del
  scanner y el despacho de Enter son hitos instrumentados distintos, no prueba
  de procesamiento del cliente ni de aceptación del servidor. No se cambia el
  scanner nativo, su ámbito `rw-p`, ni sus guardas de escritura; ampliar a RWX o
  retener candidatos sigue siendo trabajo separado.
- Implementación local cerrada: botón «Enviar login y escanear», una sola
  autorización por sesión y marcas duraderas de solicitud/fin del despacho de
  Enter. La revisión detectó carreras de fase y titularidad del intento; se
  corrigieron. La activación solo se publica después de registrar SEARCHING,
  no pierde el despertar y no añade el sueño normal antes de la primera
  inspección. Las guardas se revalidan entre DOWN/UP y se intenta liberar UP.
- Verificación: pruebas focales `ClassicForever*`, `BattleNetSignInTest` y
  `GameConfigTest`, más `:app:assembleDebug`: BUILD SUCCESSFUL, 43 pruebas,
  cero fallos/errores/omitidas. Comprobación de XML y APK realizada sin repetir
  la suite. Artefacto: `app/build/outputs/apk/modern/debug/app-modern-debug.apk`.
  En ese checkpoint local el foco/teclado reales de Android/XServer, ensayo
  físico, autenticación y reinos seguían pendientes; todavía no se había
  instalado ni hecho login en un dispositivo.
- Después el usuario autorizó instalar el APK en ambos dispositivos y probar
  el conectado por USB, dejando la prueba WiFi a su cargo. Instalación `-r
  --no-incremental` sin borrar datos: POCO X4 GT USB (`22041216G`, SDK 34) y
  POCO X8 Pro Max WiFi (`2602BPC18G`, SDK 36). Los dos alias mDNS WiFi son del
  mismo teléfono.
- El usuario comunicó que no veía el botón y parecía haber escaneo al arrancar.
  Reproducido en USB: acción bajo el viewport de Tools, no un fallo de la guarda
  de foco en ese ensayo. Se subieron confirmación/acción antes de los detalles,
  se mantienen visibles deshabilitadas cuando no están disponibles, y el log
  FIND pasó a denominarse Process discovery. APK de ese checkpoint instalado y
  hash comprobado en ambos:
  `471c8b08710497bb8b3a02bd38d508e23da6c498be6e2bb2ff70409ad232d323`.
- Ensayos USB `trial20261108T102156Z-c4fce4e7` y
  `trial20261108T103057Z-39af1130`: nueve FIND y cero INSPECT/APPLY cada uno.
  En el segundo, ESPERANDO LOGIN, confirmación disponible sin marcar y botón
  visible sin scroll, deshabilitado antes de confirmar. Sin capturas ni volcado
  de UI guardado; no se recibió confirmación física del formulario y no se
  envió ninguna credencial ni Enter de login. Guarda independiente 240 s y
  suelo 9 GiB; cierre y ausencia del archivo transitorio comprobados.
- Nueva incidencia del usuario: casilla/botón no se pueden pulsar por táctil en
  el X8. La pérdida intermitente de ADB WiFi impidió observar ese estado en vivo;
  no atribuir al X8 la evidencia de foco válida solo para USB. La revisión de
  código encontró disponibilidad no observable y texto sin acción de toggle.
  Se conserva toda la validación de destino al despachar. El usuario prefiere
  ahora un botón tipo overlay, manteniendo el apartado de diagnóstico: acceso
  flotante al mismo flujo explícito, no un nuevo autologin. Autenticación,
  parche tras login y reinos siguen pendientes.
- Checkpoint 2026-11-08, petición de instalar y registrar las incidencias:
  instalado en el POCO X8 Pro Max WiFi mediante `-r --no-incremental`, sin borrar
  datos. SHA-256 local e instalado coincidentes:
  `89895ca7f500fe8cb8d1f41b97b922eeb8984433bb37f83c0d7e014b91c355f8`.
  No se lanzó el X8 ni se enviaron entradas durante esta instalación. Su problema
  táctil no está verificado como resuelto.
- USB `trial20261108T113314Z-8a1180dc`: apertura/cierre del overlay con toque
  UHID comprobados; botón inferior parcialmente recortado en horizontal.
  Cinemática sin avance visible tras Esc/toque, con procesos Wine activos;
  causa no determinada. Nueve FIND, cero INSPECT/APPLY, sin envío de credenciales,
  T0 ni reinos. Ensayo cerrado mediante guarda (`host-stop`); colector finalizado,
  app/guest ausentes y `login.txt` ausente, sin borrar credenciales guardadas.
- Resumen consolidado en `PRUEBAS_Y_PROBLEMAS.md`; evidencia de instalación en
  `build/classic-forever-diagnosis-20261107/poco-x8-pro-max-overlay-install-20261108.json`.
  P2/P4 permanecen pendientes; no se ha alterado el scanner nativo para esta entrega.
- Checkpoint X8, 2026-11-08 14:13 UTC: revisión actual con el botón
  **Enviar login y escanear** directamente sobre el juego, sin menú ni casilla.
  Se conserva el diagnóstico de Tools y el orden ya decidido de cuenta → Tab →
  contraseña → Enter → solicitud de parcheo, sin esperar FIND para enviar Login.
  APK local y `base.apk` del X8 WiFi con SHA-256 coincidente
  `c96ff2f6061b13173902f5f1c0029ef2304bb8add960e693a0dd77690d73a2c3`.
- Ensayo X8 `trial20261108T140327Z-x8-pro-max`, 14:03:27–14:13:03 UTC:
  botón completo y habilitado en captura/árbol previo, bounds
  `[2056,52][2720,208]`. Un toque ADB activó la acción y mostró «Login enviado;
  parcheo solicitado». La captura posterior muestra la cuenta guardada completa
  y contraseña vacía; `Connection.log` seguía en 0 bytes. No se verificaron
  procesamiento de Login por el cliente, autenticación, T0 ni reinos. UHID no
  acreditó activación en el intento previo; el táctil físico continúa sin probar.
- 1131 FIND, cero INSPECT y cero APPLY en el X8. WoW estaba activo (PID 19943,
  `Wow-ARM64.exe`, UID 10532 igual que la app); mapas e identidad conservados.
  El descubrimiento no llegó a VALIDATED. Se cerró manualmente con
  `am force-stop`, sin guarda independiente: colector finalizado, app/Wine
  ausentes y `login.txt` ausente, sin borrar datos ni credenciales guardadas.
  Evidencia en `build/classic-forever-diagnosis-20261107/`
  `trial20261108T140327Z-x8-pro-max/`; resumen actualizado en
  `PRUEBAS_Y_PROBLEMAS.md`. En este ensayo no se modificó código ni se repitieron
  builds o pruebas unitarias; las causas de los dos fallos siguen por establecer.
- Checkpoint posterior X4, 2026-11-08: **login funcional conseguido y confirmado
  por el usuario**; «Choose Your Experience Preset» es la pantalla posterior al
  login, no una mera señal Connecting. A petición del usuario se pausa la
  optimización para analizar y registrar la combinación positiva antes de seguir.
- Se restauraron el scanner nativo anterior a las optimizaciones, el autologin
  `login.txt` con credenciales CLASSIC_FOREVER y el escaneo automático al
  arrancar. APK final positivo SHA-256:
  `9665138c6b878d049c77e180c56f1aba8a07338f7704722f25bbb3ea4ba762a4`.
  Copia instalada conservada en `trial20261108T152313Z-restored-preopt/` bajo
  `build/classic-forever-diagnosis-20261107/`; no confundir con APK intermedios.
- Ese ensayo registró `PATCHED` a +127.038 ms del arranque del scanner y tres
  mantenimientos `ALREADY_PATCHED`. El intervalo incluye la cinemática, no mide
  T0 de Login. Un `INCOMPLETE/read_coverage` posterior terminó el worker, pero
  no deshizo el parche: el reenvío de login en la misma ejecución funcionó.
- Continuación `trial20261108T-current-login/`: toque UHID acreditado a las
  17:40:05 UTC+01:00 sobre **Enviar login y escanear**, con Connecting inmediato.
  La app envió Enter antes de rechazar la reactivación del worker terminado.
  Captura final conservada: `post-login-experience-preset.png`. PID de la app
  `21474`, sin reiniciar para ese reenvío.
- Análisis completo y límites en `PRUEBAS_Y_PROBLEMAS.md`, «Login conseguido en
  el X4». Login real queda acreditado; primer intento desde un arranque nuevo,
  T0 efectivo, latencia, entrada al mundo y login en el X8 no se dan por medidos
  ni completados. No hay A/B para atribuir el resultado a una sola restauración.
  En este checkpoint solo se han actualizado registros y conservado evidencias,
  sin cambiar código, compilar, repetir pruebas ni enviar otro login.
