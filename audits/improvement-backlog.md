# Backlog de mejoras — Fase 4

Plan inicial: 2026-11-12, basado en la [auditoría técnica](code-quality.md) y la [evaluación agéntica](agent-readiness.md) del árbol sobre `1d2d7de`. La Fase 4 fue documental; los seguimientos posteriores de BL-001–BL-008 registran los trabajos autorizados y sus límites, sin reatribuir sus resultados a las auditorías.

## Criterio de priorización

Primero recuperar una comprobación rota y contrastar el riesgo funcional localizado; después mejorar la validación compartida y la reproducción del entorno. Las señales de tamaño o la ausencia de locks no justifican por sí solas proyectos de refactorización o cambios de dependencias.

**Corto, medio y largo plazo expresan orden sugerido, no fechas comprometidas.** El esfuerzo es orientativo. Las prioridades P2/P3 de los hallazgos se conservan como referencia; el orden aquí añade valor, coste y dependencias. BL-001–BL-008 están completados en los alcances autorizados y con los límites de cada seguimiento. BL-006 combina construcción/toolchain, ELF y carga/ejecución JNI verificadas directamente con la confirmación posterior del usuario de que el parche quedó confirmado en la APK que ya había probado. El intento fallido por ADB permanece registrado, sin atribuirle ese éxito. BL-004 cuenta con una ejecución anterior correcta en GitHub y el usuario reportó funcionamiento del APK de BL-008. La continuación de BL-005–BL-007 y la prueba Android fueron autorizadas expresamente; el backlog no autoriza otras ampliaciones por sí solo.

- **Recomendado:** siguiente trabajo de mayor utilidad según la evidencia disponible.
- **Oportunista:** cambio pequeño que puede aprovechar una edición pertinente; no bloquea otros trabajos.
- **Condicional:** actuar cuando exista la necesidad indicada; puede permanecer sin ejecutar. No se convierten los ocho hallazgos automáticamente en ocho obligaciones.

## Resumen y trazabilidad

| ID | Horizonte | Resultado propuesto | Origen / prioridad de auditoría | Disposición | Esfuerzo |
|---|---|---|---|---|---|
| BL-001 | Corto | Recuperar la suite completa del core Rust | CQ-001 / P2 | **Completado** | Pequeño–medio |
| BL-002 | Corto | Evitar que un watcher obsoleto borre un login posterior y empezar el plazo tras preparación | CQ-002 / P2 | **Completado; JVM/build local y funcionamiento reportado por usuario** | Pequeño–medio |
| BL-003 | Corto | Corregir las afirmaciones documentales contradictorias | AR-003 / P3 | **Completado** | Pequeño |
| BL-004 | Medio | Compartir una ejecución automatizada mínima de comprobaciones existentes | AR-001 / P2 | **Completado; comando local y workflow ejecutados correctamente en GitHub** | Medio |
| BL-005 | Medio | Proteger con pruebas el contrato de búsqueda backend | CQ-004 / P2 | **Completado para búsqueda; 7 pruebas y typecheck local** | Medio |
| BL-006 | Medio | Registrar una toolchain JNI efectivamente reproducida | AR-002 / P3 | **Completado: build/ELF/JNI verificados; usuario confirma el parche** | Pequeño para registrar; validación dependiente del entorno |
| BL-007 | Largo | Comparar resoluciones Gradle y evaluar locking si aporta valor | AR-004 / P3 | **Evaluación completada; no adoptar locking ahora** | Medio si se adopta locking |
| BL-008 | Largo | Separar solo una responsabilidad que dificulte un cambio real | CQ-003 / P2 | **Completado para preparación del launcher; JVM/build local y funcionamiento reportado por usuario** | Medio–grande según el cambio |

## Corto plazo

### BL-001 — Recuperar la suite completa del core Rust

- **Valor:** desbloquear el comando de validación del parcheador con un alcance acotado. Es el único fallo de compilación demostrado en la auditoría; no implica que el juego esté fallando.
- **Resultado y ámbito:** restituir la fuente y el target auxiliar `store_holder` que espera `process_integration.rs`, respetando su protocolo. Revisar `native/forever-patcher/core/Cargo.toml`, el auxiliar y su integración; no cambiar la lógica productiva del parcheador para ocultar el fallo. Contexto: [spec 003](../specs/003-login-classic-forever/spec.md).
- **Dependencias:** Cargo/Rust y dependencias del lockfile; Linux y permisos de proceso para ejecutar la integración. No depende del resto del backlog ni de disponer de un dispositivo Android.
- **Riesgos:** un auxiliar incompatible puede dar falsa confianza; convertir la prueba en una omisión permanente solo escondería la rotura.
- **Finalización verificable:** `cargo test --manifest-path native/forever-patcher/core/Cargo.toml --locked` compila la suite completa; las 15 pruebas previamente aprobadas se mantienen y se registra por separado si la integración se ejecuta o se omite por una condición legítima del entorno. No declarar parcheo en Android verificado a partir de este resultado.

**Seguimiento — completado:** se registró el target en [Cargo.toml](../native/forever-patcher/core/Cargo.toml) y se añadió el [auxiliar `store_holder`](../native/forever-patcher/core/tests/support/store_holder.rs). Además, fue necesario corregir en [la integración existente](../native/forever-patcher/core/tests/process_integration.rs#L30-L33) la ruta del contrato: `../../forever/contract.json` apuntaba fuera del paquete y provocaba un `SKIP`; ahora usa `../forever/contract.json`. No se alteraron las aserciones, la lógica productiva ni las dependencias.

Verificación ejecutada desde la raíz:

```bash
PATH="$HOME/.cargo/bin:$PATH" cargo test --manifest-path native/forever-patcher/core/Cargo.toml --locked --offline -- --nocapture
```

Resultado: **17 pruebas aprobadas, 0 fallos y 0 omisiones**: 1 de biblioteca, 10 de `patch_tests`, 1 de integración y 5 de `scan_overlap`. La integración ejecutó realmente el escaneo, la escritura entre procesos, la confirmación `PATCHED` del hijo y la segunda pasada idempotente. Log local no versionado: `/tmp/opencode/wow-bl001-rust.log`. El auxiliar no está ignorado por Git. `rustfmt --check` no pudo ejecutarse porque el componente no está instalado; no se instalaron herramientas. No se reconstruyó JNI ni se verificó el juego en Android.

### BL-002 — Propiedad y ciclo de vida del vigilante de login

- **Valor:** evitar que una vigilancia anterior elimine un login nuevo y que la preparación consuma el plazo antes de iniciar el cliente.
- **Resultado y ámbito:** asociar watcher y limpieza al intento vigente de la raíz mediante propiedad sincronizada; mover staging y comienzo del plazo al final de la descarga/preparación del contenedor. Mantener vaults, limpieza estricta previa, timeout y umbral. Sin controles de usuario ni cambios Rust/JNI. Requisitos y diseño: [spec 003](../specs/003-login-classic-forever/spec.md), [design](../specs/003-login-classic-forever/design.md), [tasks](../specs/003-login-classic-forever/tasks.md).
- **Dependencias:** prueba JVM y build Android disponibles offline; no requiere servicio remoto ni credenciales reales.
- **Riesgos/límites:** pruebas JVM/build local no establecen frecuencia o comportamiento en dispositivo, UI o cliente real. El staging final se verificó por inspección del flujo productivo; no se ejecutó `prepareLaunch` en Android.
- **Finalización verificable:** prueba focalizada `BattleNetSignInTest` y `WowClientDownloaderTest`, APK `modernDebug` construido localmente y evidencia en la spec. No se instaló/publicó ni reconstruyó JNI.

**Seguimiento — diagnóstico histórico:** se confirmó localmente el mecanismo de CQ-002 con credenciales sintéticas; la secuencia, instrumentación, comando, resultado y límites quedan preservados en el [seguimiento de diagnóstico de la spec 003](../specs/003-login-classic-forever/spec.md#seguimiento-bl-002--diagnóstico-local).

Comando ejecutado desde la raíz, con harness temporal externo al repositorio:

```bash
./gradlew --offline -I /tmp/opencode/bl002/init.gradle :app:testModernDebugUnitTest
```

Resultado diagnóstico histórico: **BUILD SUCCESSFUL; 1 prueba diagnóstica aprobada, 0 fallos, errores u omisiones**, con harness temporal e instrumentación tal como se detalla en la spec. No fue prueba de `prepareLaunch`, UI, Android ni cliente real.

**Seguimiento — corrección implementada:** el watcher valida bajo sincronización que conserva el token vigente de la raíz antes del borrado; staging/reemplazo y limpieza explícita invalidan/cancelan el watcher anterior. `prepareLaunch` escribe el login e inicia los 10 minutos después de descargar (si hace falta) y de preparar/verificar el contenedor. Las regresiones finales sincronizan el vencimiento de A y su terminación posterior a B; no dependen de pausas cortas. `BattleNetSignInTest`: 5 pruebas, 0 fallos; `WowClientDownloaderTest`: 11 pruebas, 0 fallos. Comando offline y log: `./gradlew --offline :app:testModernDebugUnitTest --tests 'app.gamenative.ui.screen.wow.BattleNetSignInTest' --tests 'app.gamenative.ui.screen.wow.WowClientDownloaderTest' :app:assembleModernDebug`, `/tmp/opencode/bl002-verification.log`. APK `app/build/outputs/apk/modern/debug/app-modern-debug.apk`, 245.223.279 bytes; SHA-256 `f9b61783809aa05b410ac70eb37470123668c8cae8cb38c1fa37fd559bf7c2d2`. Sin ejecución en dispositivo ni verificación de cliente/JNI; lint no ejecutado.

**Reporte posterior del usuario:** «instalada y probada funcionando», tras recibir la ruta de ese APK. Es funcionamiento **Reportado**, sin modelo ni escenarios detallados; no una prueba propia en Android ni un ensayo instrumentado del timeout o la concurrencia.

### BL-003 — Alinear las descripciones históricas con el código actual

- **Valor:** evitar que README y AGENTS conduzcan a interpretaciones distintas del login Classic y del actualizador APK; beneficio pequeño pero de bajo coste.
- **Resultado y ámbito:** corregir únicamente los párrafos contradictorios del README y delimitar el estado histórico del plan de diagnóstico. Conservar fechas, procedencia de reportes y límites de compatibilidad. Referencias: [AR-003](agent-readiness.md#ar-003--documentos-históricos-aún-contradicen-el-flujo-actual), [matriz de evidencia](../docs/domain/compatibility-evidence.md), specs [003](../specs/003-login-classic-forever/spec.md) y [007](../specs/007-apk-update/spec.md).
- **Dependencias:** contraste con el código vigente; independiente de BL-001 y BL-002. Las discrepancias ya están advertidas en Fase 2, por lo que no bloquean el trabajo actual.
- **Riesgos:** borrar antecedentes útiles o transformar un login reportado en compatibilidad universal. Una corrección documental no acredita un nuevo resultado funcional.
- **Finalización verificable:** lectura consistente desde README y AGENTS; enlaces válidos y afirmaciones de comportamiento contrastadas con `prepareLaunch` y `AppUpdater`. Sin cambios de código ni de reportes históricos.

**Seguimiento — completado:** el [README](../README.md#controls-and-signing-in) describe staging de login en ambos modos, scan automático de inicio y control manual como alternativa; también corrige el resumen de login y mantiene el actualizador APK como activo, distinto del actualizador del juego. El [plan de diagnóstico](../.agents/planning/classic-forever-diagnosis-plan.md#carácter-histórico) conserva íntegros sus metadatos y cuerpo original, precedidos de una delimitación histórica. Se actualizaron las referencias de las specs 003/007 y la matriz de evidencia para no seguir presentando esas diferencias como actuales. Contraste estático: `prepareLaunch`, `ForeverPatchWorker.start`, `runClassicForeverLoginSequence` y las llamadas a `AppUpdater`. Verificación documental: enlaces/fragmentos, trazabilidad, formato y alcance; no se ejecutaron tests, build ni servicios para esta alineación, ni se modificaron código, dependencias o reportes históricos.

## Medio plazo

### BL-004 — Automatizar una referencia mínima de validación

- **Valor:** disponer de resultados compartidos y repetibles de las comprobaciones elegidas, en lugar de depender solo de comandos locales recordados por cada agente.
- **Resultado y ámbito:** comprobar si existe automatización externa y representar o añadir solo lo necesario en el repositorio. Usar comprobaciones existentes de [la guía](../docs/development/testing.md): pruebas JVM pertinentes, core Rust y/o typecheck backend, según el entorno disponible. No incorporar despliegues, publicación, nuevas reglas de aprobación ni objetivos de cobertura.
- **Dependencias:** BL-001 para incluir una suite Rust completa operativa; las comprobaciones Android/backend no dependen de esa reparación. El entorno Android requiere SDK y las entradas indicadas en [puesta en marcha](../docs/development/getting-started.md). BL-005 no es requisito para automatizar el typecheck existente.
- **Riesgos:** duplicar CI externo, agotar recursos con descargas innecesarias o presentar una selección parcial como validación integral. No hacen falta secretos de producción para las comprobaciones propuestas.
- **Finalización verificable:** una ejecución del flujo definido registra entorno, comandos, fallos y omisiones, sin atribuirse validación de hardware ni servicios. No se da por ejecutado hasta contar con su resultado real.

**Seguimiento — completado:** `tools/check.sh` ejecuta las cuatro clases JVM seleccionadas, el core Rust completo con `--locked -- --nocapture` y el typecheck backend; `.github/workflows/validation.yml` usa el mismo comando en push/pull_request tras preparar Ubuntu y `npm ci`. Alcance, resultado local, versiones, recuentos y límites están registrados en [la guía de pruebas](../docs/development/testing.md#bl-004--validación-local-compartida-y-github-actions). Tras autorización posterior, se subió la rama `validation/plan-closure`, sin modificar ni fusionar `main`. El [run 43275534186](https://github.com/apazosg/wow-forever-mali/actions/runs/43275534186), commit `f9b40aa77ad7f093e6f28c227dcbb076df75a846`, aprobó las comprobaciones JVM, 17 pruebas Rust y typecheck backend. Dos fallos previos de configuración del runner se corrigieron únicamente en el workflow; detalle y límites en el [seguimiento remoto](../docs/development/testing.md#seguimiento--ejecución-en-github). Se confirmó que no había workflows GitHub previos; otros proveedores de CI no se inspeccionaron.

### BL-005 — Añadir protección focalizada al contrato backend que cambie

- **Valor:** detectar regresiones que TypeScript no identifica en validación HTTP, autorización, respuestas upstream o persistencia/idempotencia.
- **Resultado y ámbito:** al modificar una ruta o su lógica compartida en `services/backend/{api,src,lib}/`, cubrir unos pocos casos representativos de ese contrato. Contexto: specs [005](../specs/005-addons/spec.md) y [006](../specs/006-diagnostics-performance/spec.md). No abrir una campaña exhaustiva sobre todo el servicio ni elegir ahora un framework.
- **Dependencias:** un cambio concreto de backend que determine el contrato y el alcance. No depende de CI para ejecutarse localmente; BL-004 puede incorporar después su comando si corresponde.
- **Riesgos:** fixtures que no representen el contrato, acoplamiento a detalles internos o llamadas accidentales a Blob/servicios reales. La ausencia de suite localizada no demuestra un defecto actual de autorización.
- **Finalización verificable:** casos válidos e inválidos del contrato afectado y, si cambia persistencia, reintentos/conflictos condicionales. Las pruebas deben detectar la regresión concreta y ejecutarse sin producción; typecheck debe seguir pasando.

**Seguimiento — completado para búsqueda:** tras la autorización posterior «seguimos con los que nos quedan por cerrar?» se acotó el trabajo a caracterizar `/api/addons/search`, sin inventar un cambio funcional. La [spec 005](../specs/005-addons/spec.md#bl-005--protección-focalizada-de-la-búsqueda-backend) registra requisitos y aceptación. `npm test` aprobó **7 pruebas, 0 fallos y 0 omitidas**; `npm run typecheck` terminó correctamente (Node 26.7.0/npm 11.19.0/TypeScript 5.9.3). Se añadieron al comando compartido sin modificar la lógica de producción, dependencias o lockfiles. Logs y límites en [la guía de pruebas](../docs/development/testing.md#bl-005--contrato-de-búsqueda-de-add-ons). No se ejercitaron otros endpoints, persistencia, Blob ni upstream real; los cambios nuevos no se subieron ni ejecutaron en GitHub.

### BL-006 — Registrar una toolchain JNI reproducida

- **Valor:** reducir diferencias entre agentes que construyen con distintos Rust/NDK, sin imponer versiones escogidas arbitrariamente.
- **Resultado y ámbito:** en el próximo build JNI necesario, registrar versiones exactas de Rust/Cargo y NDK, host y comando usado en `tools/build_forever_patcher.sh`; actualizar la guía pertinente con el resultado realmente obtenido. No cambiar el selector ni actualizar herramientas por anticipado.
- **Dependencias:** SDK/NDK, target Android Rust y componentes necesarios para construir y comprobar el JNI. El NDK 24 del shim y el NDK 27.3 declarado por Gradle tienen funciones distintas, no una incompatibilidad demostrada.
- **Riesgos:** llamar «reproducible» a una construcción solo porque compila; no comprobar ABI/carga, o confundir el binario generado con uno versionado y verificado.
- **Finalización verificable:** una construcción limpia documenta herramientas y artefacto; se contrastan ABI, carga JNI y flujo afectado en el entorno disponible. Cualquier comprobación en dispositivo no realizada queda explícitamente pendiente. No se exige identidad byte a byte sin un objetivo concreto que lo requiera.

**Seguimiento — construcción y JNI Android verificados:** se compiló en un target temporal vacío, con fuentes y lockfiles intactos, Rust/Cargo 1.98.1 y NDK 28.2.13676358, que elegiría el selector actual. Se invocó Cargo con los parámetros del script, no su copia final. Build correcto y ELF64/DYN/AArch64, cuatro segmentos LOAD de alineación `0x4000` y ambos exports JNI definidos. Artefacto **827656 bytes**, SHA-256 `1d2f76e7bcc3af7a0efd562c574d5a25e84fbeca8218732e34ba53c042ab8dbf`. La comparación posterior corrigió una afirmación previa: la biblioteca empaquetada y la entrada JNI de la APK existente ya eran idénticas al build aislado; no había un binario distinto que sustituir.

Tras «hazlo», `./gradlew --offline :app:assembleModernDebug` confirmó el build (41 tareas actualizadas), APK **245223823 bytes**, SHA-256 `cfd10a8a4995a9e6f5bd2244e168333398e104cb7b958c5989f7a586a7a0fd67`. Se instaló con `adb install -r` en `22041216G`/`xaga`, Android 14/API 34, ARM64, sin desinstalar ni borrar datos. Los hashes de APK instalado y biblioteca cargada coinciden con los locales; cuatro segmentos JNI están presentes en el proceso. Ambas funciones nativas se ejecutaron: `find` llegó a `VALIDATED`, mientras `apply` devolvió `NOT_FOUND/store_not_found` e `INCOMPLETE/read_coverage`. El cliente terminó antes de confirmar el parche; no hubo `PATCHED`/`ALREADY_PATCHED`. **No se da por cerrado el resultado funcional ni se atribuye una causa a esa salida.** Entorno, cronología, comandos y logs en el [registro nativo](../native/forever-patcher/README.md#verificación-android-autorizada-posteriormente). No se cambiaron fuentes, driver, dependencias ni archivos del juego.

**Cierre posterior — reportado por el usuario:** aclaró que la APK de las 18 ya estaba probada y, al preguntarle expresamente si había visto confirmado el parche de Classic Forever con ella, respondió **«Sí, parche confirmado»**. Esta confirmación cubre el pendiente funcional y completa BL-006, junto con las verificaciones directas de construcción/carga. No convierte el ensayo ADB anterior en satisfactorio ni identifica la causa de su salida; no se indicó modelo o detalle adicional del ensayo del usuario. Evidencia y límites en el [cierre nativo](../native/forever-patcher/README.md#confirmación-del-usuario-y-cierre-bl-006). No se necesita otra APK sin cambios ni una corrección especulativa para este cierre.

## Largo plazo y reserva condicional

### BL-007 — Evaluar locking Gradle ante una necesidad concreta

- **Valor:** poder explicar diferencias de resolución entre entornos, si aparecen o si una entrega requiere fijar el grafo completo.
- **Resultado y ámbito:** comparar primero los grafos resueltos y determinar si locking aporta una mejora efectiva en las configuraciones relevantes. No actualizar dependencias ni introducir otra herramienta de gestión. Referencia: [AR-004](agent-readiness.md#ar-004--sin-instantánea-versionada-del-grafo-de-dependencias-gradle).
- **Dependencias:** dos resoluciones comparables o un requisito concreto de reproducibilidad. BL-004 puede aportar registros, pero no es requisito. No hay deriva demostrada que obligue a ejecutar esta propuesta ahora.
- **Riesgos:** añadir mantenimiento sin beneficio, omitir configuraciones importantes o confundir caché offline con bootstrap limpio.
- **Finalización verificable:** documentar la comparación y la decisión, incluida la opción de no adoptar locking. Si se adopta, verificar que se respetan las resoluciones fijadas y cómo se actualizan deliberadamente.

**Alcance autorizado posterior:** evaluar `modernDebugRuntimeClasspath` comparando una resolución del árbol de trabajo y otra de la configuración del commit `f9b40aa77ad7f093e6f28c227dcbb076df75a846` de la rama de validación, reconstruida en una raíz temporal. Se usa el mismo wrapper y caché local, sin descargas, actualización de dependencias ni locks. Aceptación: ambas resoluciones completas sin `FAILED`, comparación del árbol íntegro de esa configuración y decisión fundamentada. No certifica independencia de caché, bootstrap limpio ni reproducción del runner remoto; la limitación AR-004 no desaparece por una comparación local.

**Seguimiento — evaluación completada:** ambas ejecuciones terminaron correctamente y sin nodos `FAILED`/no resueltos. El árbol completo de cada configuración, incluidas jerarquía, sustituciones de versión, constraints y referencias repetidas, tiene **1205 líneas** y SHA-256 idéntico `df22bd85047ac33e9b58a9f95eae5d38f2d653ab11e0ab233419947fb0e7c284`. Se excluyó solo el envoltorio de logs, sin ordenar ni aplanar dependencias. Las cinco entradas de configuración y los parámetros del wrapper coincidían byte a byte con el commit de referencia. Entorno: JDK 21.0.13, Gradle 8.12.1, AGP 8.8.0, SDK 36 y caché local compartida. Comandos desde la raíz:

```bash
./gradlew --offline --no-configuration-cache --console=plain \
  :app:dependencies --configuration modernDebugRuntimeClasspath
./gradlew --project-dir /tmp/opencode/bl007.ujyu8P/reference \
  --offline --no-configuration-cache --console=plain \
  :app:dependencies --configuration modernDebugRuntimeClasspath
```

Evidencia temporal en `/tmp/opencode/bl007.ujyu8P/`: `inputs.json` (revisiones y huellas de entradas), `environment.log`, `working.log`, `reference.log` y ambos `*.tree.txt`. La raíz de referencia contiene únicamente la configuración real del commit y la ruta local del SDK; no necesita fuentes o binarios para este informe. **Decisión: no adoptar locking ahora**, al no observar divergencia en esta comparación ni existir un requisito adicional de congelación de una entrega. No se modifican dependencias, catálogo, repositorios o políticas Gradle. Es repetibilidad local de `modernDebugRuntimeClasspath`, no reproducción entre hosts, verificación del contenido de artefactos o de configuraciones release/tests/KSP/plugins. La ausencia de locks de AR-004 sigue siendo una limitación conocida, no un defecto funcional corregido ni una garantía futura.

### BL-008 — Reducir concentración solo donde un cambio lo justifique

- **Valor:** simplificar un cambio concreto cuyo estado, I/O o ciclo de vida resulte difícil de aislar; no reducir líneas como fin en sí mismo.
- **Resultado y ámbito:** seleccionar la única responsabilidad que dificulte esa solicitud en `WoWForeverScreen`, `XServerScreen` o componentes relacionados. Las specs [002](../specs/002-runtime-launch-graphics/spec.md), [003](../specs/003-login-classic-forever/spec.md) y [004](../specs/004-input-controls/spec.md) sirven de contexto. El conteo de líneas CQ-003 no autoriza una modularización global.
- **Dependencias:** una solicitud real y evidencia de que la separación facilita su implementación/validación. BL-002 puede motivar una separación local del vigilante si se confirma y resulta necesaria, sin iniciar por ello esta propuesta completa.
- **Riesgos:** ampliar el alcance, alterar orden/cancelación de la sesión o esconder reglas detrás de abstracciones innecesarias.
- **Finalización verificable:** responsabilidad y archivos acotados, sin cambio observable ajeno al solicitado, con pruebas del comportamiento tocado y validación pertinente de sesión/entrada. No medir éxito por tamaño de archivo ni exigir una reescritura para cerrar el hallazgo.

**Seguimiento — extracción acotada completada:** el usuario autorizó empezar por la preparación del lanzamiento de `WoWForeverScreen.kt`. Se trasladaron `prepareLaunch`, configuración e instalación de runtime a [WowLaunchPreparation.kt](../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt), sin Compose, nuevas capas, dependencias ni tests. La pantalla mantiene UI, modelos y worker Classic; las declaraciones trasladadas y el código restante se compararon con la fuente previa, con revisión independiente sin hallazgos. Se conservaron el orden de operaciones y el staging final de BL-002. La pantalla pasó de 1.846 a 1.552 líneas; no se tocaron `XServerScreen` ni `QuickMenu` ni se autoriza una modularización general.

**Verificado en ejecución:** 37 pruebas JVM existentes aprobadas, sin fallos, errores ni omisiones, y `assembleModernDebug` correcto. [Spec, comando y artefacto](../specs/002-runtime-launch-graphics/spec.md#resultado-y-evidencia-bl-008); log temporal `/tmp/opencode/bl008-validation.log`. En esa verificación local no se instaló ni publicó el APK, ni se ejecutaron suite global, lint, instrumentación, JNI, Rust/backend o servicios. **Reportado posteriormente por el usuario:** probó este APK y confirmó funcionamiento perfecto; no indicó modelo ni escenarios concretos. No se atribuye este reporte a una prueba propia ni a compatibilidad universal.

## Siguiente paso recomendado y uso del backlog

**Cierre del alcance autorizado:** las fases 1–4 y los seguimientos BL-001–BL-008 quedan completados con sus evidencias y límites. La confirmación expresa del usuario de que el parche Classic Forever quedó confirmado cubre el último pendiente BL-006; no queda trabajo pendiente de este plan. El resultado fallido por ADB y su causa no establecida se conservan como evidencia de ese intento, no como una nueva corrección autorizada o un bloqueo adicional al resultado reportado por el usuario. La rama de validación previa está subida, sin fusión con `main`, publicación de APK ni despliegue; la instalación autorizada en el dispositivo de pruebas no es una publicación. Las pruebas backend y registros BL-005–BL-007 nuevos permanecen locales; el run GitHub anterior no los acredita. No se atribuye compatibilidad universal a este cierre ni se amplía el encargo automáticamente.

Al emprender un cambio se aplica el [flujo SDD existente](../specs/README.md#flujo-para-un-cambio): concretar el resultado y usar especificación, diseño y tareas proporcionales. Los vínculos anteriores aportan contexto, no convierten baselines en requisitos aprobados.

Los resultados de Fase 3 —28 pruebas JVM y 15 Rust seleccionadas aprobadas, typecheck correcto y suite Rust completa bloqueada— son antecedentes históricos. La entrega inicial de Fase 4 se verificó mediante enlaces, trazabilidad de los ocho hallazgos, formato y alcance documental. La recuperación y ejecución posterior de la suite completa constan en el seguimiento de BL-001. El diagnóstico BL-002 ejecutó una prueba JVM temporal distinta; su corrección posterior ejecutó las 16 pruebas focalizadas y el build indicados arriba, no la selección completa de Fase 3 ni el typecheck backend.

BL-004 ejecutó posteriormente el comando compartido local: **31 pruebas JVM, 17 Rust y typecheck backend correctos**. Esa ejecución no recompiló el APK ni validó hardware, JNI o servicios; el seguimiento posterior registra por separado la ejecución correcta del workflow en GitHub.
