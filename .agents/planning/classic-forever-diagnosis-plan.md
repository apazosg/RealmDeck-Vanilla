---
id: classic-forever-diagnosis-2026-11-07
state: draft
date: 2026-11-07
---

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

**Pendiente de aprobación.** Este documento propone el trabajo; su creación no
ejecuta pruebas en dispositivos ni modifica la aplicación.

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
| El árbol de trabajo contiene cambios previos, incluidos el bridge nativo y el reintento de credenciales. El código declara `2.3.3-mali.3`/235; el último apartado de pruebas documenta `.2`/234. | Fijar procedencia del APK realmente probado y reconciliar evidencia antes de editar. No asumir que el reintento sigue sin implementar. |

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

- [ ] 1. Aprobar el plan y resolver las decisiones de `Open Issues`.
- [ ] 2. Fijar baseline y procedencia; resolver la separación del trabajo previo.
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

1. **Decisión de producto pendiente de aprobación:** se recomienda que el feed
   informe sin bloquear «Jugar», incluso con build no anunciada o información
   caída/antigua, conservando actualización latest. Un bloqueo por `clientBuilds`
   sería una política diferente y requiere cambiar el plan.
2. **Orden propuesto pendiente de aprobación:** integrar feed e instrumentación,
   ejecutar la prueba discriminante y condicionar la corrección nativa a su
   evidencia. No comprometer de antemano una reescritura como solución al 309.
3. **Baseline pendiente antes de editar:** confirmar cuál de los cambios previos
   y APKs representa el estado a continuar. Si no se puede separar trabajo ajeno
   con seguridad, pedir su resolución; no incorporarlo a un commit por conveniencia.
4. **Dato técnico pendiente:** latencia desde pulsar Login hasta detectar/aplicar el
   almacén, relación con autenticación/reinos y disponibilidad de un control positivo
   con la misma build. La observación «justo después» no se convierte en un umbral
   numérico sin medición. Lo resolverán P1/P2; el feed por sí solo no lo resuelve.
5. **Decisión condicionada a P3:** duración/cadencia final de búsqueda en producción.
   Los límites del A/B no se convierten automáticamente en política del launcher.
