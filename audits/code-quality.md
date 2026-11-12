# Auditoría técnica — Fase 3

## Alcance y método

Fecha: 2026-11-12. Fuentes versionadas sobre `1d2d7de`, más la documentación local de Fase 2 todavía sin commit. Esta auditoría no modifica código, dependencias ni pruebas, y no implementa las recomendaciones. El backlog temporal corresponde a la Fase 4.

Se combinan inspección estática focalizada, inventario de fuentes/pruebas y comprobaciones locales identificadas abajo; no es una revisión exhaustiva ni una certificación de seguridad. Los informes de dispositivos anteriores conservan su condición de [evidencia reportada](../docs/domain/compatibility-evidence.md), no de ejecución realizada en esta auditoría.

### Lectura de hallazgos

- **Defecto demostrado:** mecanismo localizado y resultado reproducido por una comprobación concreta; se indica si la reproducción no alcanza dispositivo/servicio real.
- **Riesgo sustentado:** ruta y precondiciones identificadas, sin demostrar un incidente real.
- **Señal estática:** propiedad medible que orienta revisión, no prueba de fallo funcional.
- **Brecha de verificación:** comprobación o suite no localizada en el alcance inspeccionado; no prueba de que el comportamiento esté roto.
- **Severidad:** alta si puede comprometer datos, credenciales o una función esencial; media si afecta robustez, coste operativo o capacidad de cambio; baja si el efecto es acotado. La exposición efectiva se explica por hallazgo.
- **Confianza:** alta con evidencia directa y mecanismo claro; media si depende de una condición no comprobada; baja si es una hipótesis pendiente, que no se presenta como defecto confirmado.
- **Prioridad:** P1 atender antes de ampliar la exposición o depender del flujo afectado; P2 abordar al trabajar esa capacidad; P3 mejora localizada no bloqueante. No son plazos ni autorizaciones de implementación.
- **Esfuerzo:** pequeño, medio o grande, estimación orientativa de corrección y validación, no compromiso de entrega.

## Inventario medido

Conteo de líneas físicas mediante `git ls-files` y lectura de fuentes `.kt`, `.java`, `.rs` y `.ts`; no mide complejidad ciclomática ni cobertura. Excluye C/C++, dependencias descargadas, binarios, código generado de build y archivos fuera de las rutas indicadas.

| Conjunto | Archivos fuente | Líneas físicas |
|---|---:|---:|
| `app/src/main/java/` y `app/src/modern/java/` — Kotlin/Java | 343 | 73.861 |
| `native/forever-patcher/src/` y `core/src/` — Rust | 6 | 2.286 |
| `services/backend/{api,src,lib}/` — TypeScript | 9 | 959 |

Archivos de pruebas versionados: 58 fuentes en `app/src/test/`, 2 en `app/src/androidTest/` y 3 en `native/forever-patcher/core/tests/`. Son archivos, no casos ejecutados ni porcentaje de cobertura; el directorio JVM también contiene recursos que no entran en ese conteo.

## Hallazgos

| ID | Hallazgo | Naturaleza | Severidad | Prioridad |
|---|---|---|---|---|
| CQ-001 | La suite Rust no compila por ausencia de `store_holder` | Defecto demostrado en pruebas | Media | P2 |
| CQ-002 | El vigilante de login no tiene propietario por lanzamiento | Riesgo sustentado | Media | P2 |
| CQ-003 | Coordinación concentrada en pantallas extensas | Señal estática | Media | P2 |
| CQ-004 | Contratos backend sin suite propia localizada | Brecha de verificación | Media | P2 |

### CQ-001 — La suite Rust no compila por ausencia de `store_holder`

| Campo | Evaluación |
|---|---|
| Categoría | Pruebas y verificabilidad del parcheador |
| Estado | Defecto demostrado al compilar la suite existente |
| Severidad / confianza | Media / alta |
| Ubicación | [`process_integration.rs:61–90`](../native/forever-patcher/core/tests/process_integration.rs#L61-L90), [`core/Cargo.toml`](../native/forever-patcher/core/Cargo.toml) |
| Evidencia | La línea 75 usa `env!("CARGO_BIN_EXE_store_holder")`. El crate no declara el target binario ni contiene su fuente. La ejecución offline de la suite completa falla con `environment variable CARGO_BIN_EXE_store_holder not defined at compile time`. Los retornos `SKIP` anteriores se evalúan en ejecución: no evitan el fallo de expansión de la macro. |
| Impacto | El comando de pruebas del core documentado no llega a ejecutar la suite. No demuestra un fallo del JNI en Android ni del parcheo en juego. El diagnóstico acotado confirma que **15 pruebas de `patch_tests` y `scan_overlap` sí pasan** cuando se seleccionan sin compilar esta integración. |
| Recomendación | Restituir el binario auxiliar que espera la prueba, con fuente y target Cargo coherentes con su protocolo. No silenciar el error convirtiendo la prueba en un `SKIP` permanente ni atribuirlo a permisos de `/proc`. |
| Esfuerzo / prioridad | Pequeño o medio según la recuperación del auxiliar / P2 |
| Validación propuesta | Ejecutar de nuevo la suite completa con `--locked`; comprobar que compila y que la integración ejecuta realmente el proceso auxiliar en Linux cuando el entorno lo permite. Distinguir un `SKIP` legítimo de una prueba aprobada. |

### CQ-002 — El vigilante de login no tiene propietario por lanzamiento

| Campo | Evaluación |
|---|---|
| Categoría | Concurrencia y robustez del lanzamiento |
| Estado | Riesgo sustentado por inspección estática; no reproducido en dispositivo |
| Severidad / confianza | Media / alta sobre el mecanismo; incidencia real no medida |
| Ubicación | [`BattleNetSignIn.kt:101–115`](../app/src/main/java/app/gamenative/ui/screen/wow/BattleNetSignIn.kt#L101-L115), [`prepareLaunch:1307–1337`](../app/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt#L1307-L1337) |
| Evidencia | `startLoginWatcher` lanza una corrutina en un `CoroutineScope(Dispatchers.IO)` independiente y no devuelve/conserva el `Job`. A los diez minutos, o al superar `Hotfix.log` 50.000 bytes, borra el `login.txt` de la ruta compartida sin comprobar qué lanzamiento lo escribió. `prepareLaunch` escribe el archivo e inicia el vigilante antes de una posible descarga del ejecutable y de preparar el contenedor. |
| Impacto | Si la preparación supera la ventana, el archivo puede desaparecer antes de que el juego lo consuma. Si un vigilante anterior sigue activo durante un nuevo intento sobre la misma raíz, puede borrar el archivo recién escrito por este último. Afecta al autologin de las credenciales seleccionadas; no implica pérdida del vault ni filtración demostrada. |
| Recomendación | Vincular la vida e identidad del vigilante al lanzamiento que creó el archivo y al momento en que el cliente puede consumirlo; impedir que una limpieza anterior actúe sobre credenciales de otro intento. Mantener la limpieza de credenciales sin añadir pasos de usuario. |
| Esfuerzo / prioridad | Medio, incluyendo prueba de temporización/ciclo de vida / P2 |
| Validación propuesta | Probar preparación demorada y dos lanzamientos consecutivos sobre la misma raíz, con tiempo controlado. Un vigilante anterior no debe borrar el login vigente y la limpieza del intento propietario debe seguir funcionando. No se localizó referencia a `startLoginWatcher` en `app/src/test/` ni `app/src/androidTest/`; las pruebas existentes de credenciales aprobadas abajo no cubren este riesgo. |

### CQ-003 — Coordinación concentrada en pantallas extensas

| Campo | Evaluación |
|---|---|
| Categoría | Mantenibilidad y arquitectura |
| Estado | Señal estática; impacto de mantenimiento inferido |
| Severidad / confianza | Media / alta sobre la concentración medida; no se afirma defecto funcional |
| Ubicación | [`XServerScreen.kt`](../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt), [`WoWForeverScreen.kt`](../app/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt), [`QuickMenu.kt`](../app/src/main/java/app/gamenative/ui/component/QuickMenu.kt) |
| Evidencia | 4.839, 1.847 y 2.391 líneas respectivamente. Los cinco Kotlin Android más extensos concentran 12.054 de 35.762 líneas Kotlin (33,7 %). El launcher reúne UI, instalación y `prepareLaunch`; la pantalla XServer coordina sesión, entrada y ciclo de vida, como describe el [mapa de componentes](../docs/architecture/components.md). |
| Impacto | **Inferido:** cambios aparentemente locales pueden requerir revisar estado Compose, I/O y ciclo de vida juntos. El tamaño por sí solo no demuestra errores, mal rendimiento ni necesidad de reescritura. |
| Recomendación | Cuando una solicitud toque esa lógica, delimitar primero sus llamadas y estado; separar únicamente la responsabilidad necesaria si el cambio lo justifica. No iniciar una modularización global por este conteo. |
| Esfuerzo / prioridad | Medio o grande según el cambio concreto / P2 |
| Validación propuesta | Conservar escenarios de las specs [002](../specs/002-runtime-launch-graphics/spec.md), [003](../specs/003-login-classic-forever/spec.md) y [004](../specs/004-input-controls/spec.md), probar el área modificada y comprobar que no cambia la secuencia de preparación/sesión. |

### CQ-004 — Contratos backend sin suite propia localizada

| Campo | Evaluación |
|---|---|
| Categoría | Pruebas de contratos e integración |
| Estado | Brecha de verificación observada; no defecto funcional demostrado |
| Severidad / confianza | Media / alta sobre el inventario; no se presupone ausencia de pruebas externas |
| Ubicación | [`package.json`](../services/backend/package.json), [`api/`](../services/backend/api/), [`lib/`](../services/backend/lib/), [`src/addons.ts`](../services/backend/src/addons.ts); contratos en [spec 006](../specs/006-diagnostics-performance/spec.md) y [spec 005](../specs/005-addons/spec.md) |
| Evidencia | El paquete declara `typecheck` y `build`, pero no una tarea de pruebas ni una suite propia localizada. `npm run typecheck` pasa; comprueba tipos, no el rechazo efectivo de cuerpos inválidos, la autorización HTTP, las respuestas upstream ni los reintentos/actualizaciones condicionales de Blob. |
| Impacto | Una modificación puede compilar sin preservar contratos consumidos por Android o la idempotencia del almacenamiento. La revisión estática de esos mecanismos no sustituye su ejecución. No se ha demostrado un fallo actual de autorización o pérdida de reportes. |
| Recomendación | Al autorizar trabajo en el backend, añadir pocas pruebas dirigidas a los contratos que cambien —validación, autorización o persistencia/reintentos— con infraestructura mínima, sin crear por esta auditoría un framework ni una matriz exhaustiva. |
| Esfuerzo / prioridad | Medio / P2 |
| Validación propuesta | Ejecutar casos válidos e inválidos representativos y, para persistencia afectada, reintentos de la misma operación y conflicto condicional. Mostrar que el test detecta la regresión concreta, sin llamar a servicios de producción. |

## Fortalezas constatadas y límites técnicos

- El backend separa lectura autenticada y purgas con secreto del cron, valida esquemas y tamaños y usa Blob privado. La ingesta POST sin token es el contrato observado; **no se ha demostrado una vulnerabilidad explotable** ni se ha medido exposición, abuso o coste de la instancia desplegada. Tampoco se certifica su seguridad por una inspección estática.
- El parcheador JNI comprueba identidad/contrato y verifica la escritura. Las pruebas sintéticas aprobadas respaldan operaciones del core, no el estado concurrente de memoria en un juego Android real ni la correspondencia entre binario empaquetado y fuentes.
- El inventario incluye pruebas JVM y dos archivos instrumentados, pero no se midió cobertura. No se infiere que las capacidades sin un test dedicado estén rotas.
- No se realizaron perfiles de CPU/GPU, memoria, tiempos de arranque o red. No hay evidencia nueva para afirmar un cuello de botella ni un objetivo de FPS/latencia.
- Reproducibilidad del entorno, automatización y documentación histórica se evalúan en [agent-readiness.md](agent-readiness.md), sin duplicar estos hallazgos como incidencias diferentes.

## Verificación ejecutada en esta fase

| Comprobación | Resultado real | Alcance / evidencia |
|---|---|---|
| Inventario con `git ls-files`, conteo de líneas físicas y búsqueda de referencias al vigilante en pruebas | Completado | Cifras y ubicaciones arriba; no se añadió ninguna herramienta al repositorio. |
| `npm run typecheck`, desde `services/backend/` | Correcto (`tsc --noEmit`, salida 0) | Log local `/tmp/opencode/wow-audit-backend.log`; no instala dependencias ni llama a endpoints. |
| Suite Rust completa: comando siguiente | **Falla en compilación**, CQ-001 | Cargo 1.98.1 / rustc 1.98.1. El error se obtuvo en la revisión; no se guardó log de esa ejecución ni se repitió para generarlo. |
| Diagnóstico Rust: selección de dos suites, comando siguiente | **15 aprobadas**, 0 fallidas | 10 `patch_tests` y 5 `scan_overlap`; log local `/tmp/opencode/wow-audit-rust-focused.log`. No incluye `process_integration`. |

Desde la raíz, con Cargo disponible en `$HOME/.cargo/bin`:

```bash
PATH="$HOME/.cargo/bin:$PATH" cargo test --manifest-path native/forever-patcher/core/Cargo.toml --locked --offline
PATH="$HOME/.cargo/bin:$PATH" cargo test --manifest-path native/forever-patcher/core/Cargo.toml --locked --offline --test patch_tests --test scan_overlap
```

El segundo comando es diagnóstico del alcance del fallo, no sustituto de la suite completa. Error exacto de la primera ejecución:

```text
error: environment variable `CARGO_BIN_EXE_store_holder` not defined at compile time
  --> tests/process_integration.rs:75:18
   |
75 |     let holder = env!("CARGO_BIN_EXE_store_holder");
   |                  ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
```

Selección JVM ejecutada desde la raíz:

```bash
./gradlew --offline :app:testModernDebugUnitTest \
  --tests 'app.gamenative.ui.screen.wow.BattleNetSignInTest' \
  --tests 'app.gamenative.ui.screen.wow.WowClientDownloaderTest' \
  --tests 'app.gamenative.ui.screen.wow.WowGraphicsProfileTest' \
  --tests 'app.gamenative.utils.AppUpdaterTest'
```

Resultado: **28 pruebas aprobadas**, 0 fallos, 0 errores y 0 omitidas; `BUILD SUCCESSFUL in 18s`. Desglose de los XML en `app/build/test-results/testModernDebugUnitTest/`: 2 `BattleNetSignInTest`, 11 `WowClientDownloaderTest`, 4 `WowGraphicsProfileTest` y 11 `AppUpdaterTest`. Log local `/tmp/opencode/wow-audit-android.log`. Es una selección de pruebas existentes, no toda la suite Android ni instrumentación. Los logs en `/tmp/opencode/` son evidencia local de esta sesión, no artefactos versionados ni enlaces portables.

No se ejecutaron APK en dispositivo, ADB, servicios remotos, despliegues, scripts de sincronización, descargas de componentes ni reconstrucción JNI. No se generó APK ni se ejecutó lint/formateo como parte de esta auditoría. La ejecución Gradle sí preparó/compiló las pruebas necesarias.
