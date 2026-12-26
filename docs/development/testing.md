# Pruebas y comprobaciones

Las pruebas descritas aquí son las encontradas en el árbol y la configuración; no se ejecutaron en la preparación de esta guía. Ningún resultado debe interpretarse como una afirmación de que la suite pasa.

## Android

Desde la raíz, con JDK 17 y Android SDK configurado:

```bash
./gradlew :realmdeck-forever:testModernDebugUnitTest --tests 'app.gamenative.ui.screen.wow.WowGraphicsProfileTest'
./gradlew :realmdeck-forever:testModernDebugUnitTest
```

El primer comando focaliza `app/src/test/java/app/gamenative/ui/screen/wow/WowGraphicsProfileTest.kt`; se muestra también la tarea de suite unitaria para `modernDebug`. En `app/build.gradle.kts`, `testOptions.unitTests.isIncludeAndroidResources = true`; el catálogo declara JUnit, Robolectric, Mockito y MockK. La suite incluye pruebas Kotlin de componentes y utilidades, por ejemplo `WowClientDownloaderTest`, `PanvkRuntimeFilesTest` y `GameConfigTest`.

Las dos pruebas instrumentadas están bajo `app/src/androidTest/` (`ExampleInstrumentedTest.kt` y `CryptoTest.kt`). La configuración declara el runner AndroidX; requieren dispositivo/emulador y no son equivalentes a unit tests. Desde la raíz:

```bash
./gradlew :realmdeck-forever:connectedModernDebugAndroidTest
./gradlew :realmdeck-forever:lintKotlin
./gradlew :realmdeck-forever:lintModernDebug
```

`lintKotlin` comprueba Kotlin; `lintModernDebug` ejecuta Android Lint, cuya configuración desactiva `ExtraTranslation`. Existe también `formatKotlin`, que **modifica fuentes**: no es una comprobación de solo lectura ni debe ejecutarse para validar documentación.

**Verificado en ejecución (descubrimiento de tareas, 2026-11-12):** `./gradlew --offline :realmdeck-forever:tasks --all`, desde la raíz, terminó `BUILD SUCCESSFUL` y listó los comandos anteriores, `testModernDebugUnitTest` y `assembleModernDebug`. No compiló el APK ni ejecutó tests, lint o instrumentación; la existencia de tareas no demuestra que pasen.

## Rust

Desde `native/forever-patcher/`, usando el crate `core`:

```bash
cargo test --manifest-path core/Cargo.toml --locked
```

Los tres archivos de `core/tests/` cubren contrato/escaneo/parcheo sintéticos (`patch_tests.rs`), detección en frontera de chunks (`scan_overlap.rs`) y una prueba Linux cross-process (`process_integration.rs`). Esta última ejercita `/proc/<pid>/mem` con proceso hijo; según sus comentarios, puede omitirse si el entorno no permite ese acceso. No representa ejecución contra el cliente WoW ni Android. El build JNI Android es distinto: consulta `tools/build_forever_patcher.sh` y no lo confundas con `cargo test` del core.

## Backend

Desde `services/backend/`:

```bash
npm ci
npm run typecheck
npm run build
npm test
```

Estos scripts están configurados en `package.json`. `build` emite TypeScript compilado en `dist/` según `tsconfig.json`; `npm test` ejecuta ese build y las pruebas de contrato de búsqueda con el runner nativo de Node. Una compilación o estas pruebas con fetch inyectado no verifican integración con CurseForge, Supabase, cron ni despliegue.

## Cobertura y evidencia

**Implementado (inspección estática):** los inventarios y scripts citados. Las ejecuciones registradas abajo acreditan solo las comprobaciones seleccionadas en sus entornos; quedan fuera integración/end-to-end, hardware y servicios. La inspección inicial no encontró workflow versionado; el seguimiento posterior registra la automatización añadida y su ejecución en GitHub. El README incluye comandos de build, pero su presencia tampoco prueba que hayan pasado.

## BL-004 — Validación local compartida y GitHub Actions

Esta sección conserva el alcance y las ejecuciones anteriores a BL-005, cuando el backend solo disponía de typecheck/build. La incorporación posterior de sus pruebas se registra por separado al final.

**Alcance y aceptación:** ofrecer un único comando local que ejecute selecciones existentes (cuatro clases unitarias JVM, suite completa del core Rust y typecheck backend) y un workflow mínimo para push/pull_request que invoque exactamente ese comando. Sin modificar el comportamiento de la aplicación, instalar dependencias desde el script, compilar APK/JNI, ejecutar instrumentación, ni llamar servicios externos. Aceptación: comando reproducible desde cualquier directorio, fallo inmediato ante una comprobación fallida, workflow versionado y una ejecución local registrada con resultados y límites explícitos.

**Enfoque mínimo:** `tools/check.sh` determina la raíz por su ubicación; `.github/workflows/validation.yml` prepara toolchains en Ubuntu, instala las dependencias npm bloqueadas y llama al script. La ejecución local inicial y la validación estática del workflow no implicaban ejecución remota; esta consta por separado en el seguimiento posterior. No se publica ni despliega la aplicación.

Con el JDK/SDK de [puesta en marcha](getting-started.md), Rust/Cargo y Node/npm disponibles, prepara una vez las dependencias backend con `npm ci` desde `services/backend/`. Después, desde la raíz:

```bash
./tools/check.sh
```

El [script](../../tools/check.sh) no instala dependencias y devuelve un código no cero si falla una comprobación. El [workflow](../../.github/workflows/validation.yml) ejecuta ese mismo comando en push/pull_request. Se versionó y subió a la rama `validation/plan-closure` con autorización posterior del usuario; no se fusionó con `main`. No requiere secretos de producción.

**Verificado en ejecución (local, 2026-11-12):** `tools/check.sh` terminó con código 0 desde la raíz, con JDK 21.0.13, Gradle 8.12.1, Node 26.7.0/npm 11.19.0 y Rust/Cargo 1.98.1 en Linux x86_64. Se usó `CARGO_NET_OFFLINE=true` para Cargo y las dependencias npm ya estaban instaladas. También se estableció `GRADLE_OPTS='-Dorg.gradle.offline=true'`, pero esa propiedad no activa el modo offline de Gradle 8.12.1: no se certifica ausencia de accesos de Gradle a repositorios durante esta ejecución. JVM: las cuatro clases seleccionadas, **31 pruebas, 0 fallos, 0 errores y 0 omitidas**, confirmado en los XML de resultados. Rust core: **17 aprobadas, 0 fallos/ignoradas**; la integración `cross_process_scan_patch_idempotente` se ejecutó realmente. Backend: `npm run typecheck` terminó correctamente; no se ejecuta una suite backend porque no existe una declarada. Log íntegro: `/tmp/opencode/bl004-validation.log`.

El workflow configura JDK 17, Node 26, Rust estable y Android SDK plataforma 36/build-tools 35.0.0, genera `local.properties` con la ruta del SDK, ejecuta `npm ci` en `services/backend` y después el mismo script. Su YAML se parseó y se comprobaron eventos push/pull_request y pasos esperados. La ejecución local inicial no validaba un runner limpio; el resultado remoto posterior se registra a continuación. No incluye lint, build de APK/JNI, instrumentación, publicación ni despliegue.

### Seguimiento — ejecución en GitHub

**Verificado en ejecución (2026-11-12):** [run 43275534186](https://github.com/apazosg/wow-forever-mali/actions/runs/43275534186), rama `validation/plan-closure`, commit `f9b40aa77ad7f093e6f28c227dcbb076df75a846`, terminó **success** en un runner Ubuntu limpio. Entorno registrado: Linux x86_64, JDK 17.0.21, Gradle 8.12.1, Node 26.13.1/npm 11.20.0 y Rust/Cargo 1.99.1. La selección de cuatro clases JVM terminó `BUILD SUCCESSFUL in 6m 35s`; el core Rust aprobó **17 pruebas**, incluida `cross_process_scan_patch_idempotente`, sin omisiones registradas; `npm run typecheck` terminó correctamente. No se descargaron XML de resultados JVM del runner, por lo que el recuento de 31 anterior corresponde a la ejecución local, no a una medición remota independiente.

Hubo dos fallos previos de preparación, antes de ejecutar las pruebas: [run 43274473617](https://github.com/apazosg/wow-forever-mali/actions/runs/43274473617), por el paquete obsoleto `tools` solicitado por defecto por `setup-android@v3`; [run 43274894897](https://github.com/apazosg/wow-forever-mali/actions/runs/43274894897), por faltar `local.properties`. Se corrigió únicamente el workflow: paquetes SDK explícitos y generación de la ruta local. No se desactivaron comprobaciones ni se modificó la aplicación.

La consulta autenticada previa confirmó cero workflows en este repositorio de GitHub; no descarta automatización de otros proveedores. Evidencia local temporal: `/tmp/opencode/wow-github-run-result.json` y `/tmp/opencode/wow-github-validation-logs.zip`. El resultado acredita este commit y runner, no hardware, sesión de juego, servicios, APK/JNI o ejecuciones futuras. El registro final de evidencia se actualizó localmente después del run; no se repitió CI solo para publicar ese registro.

## BL-005 — Contrato de búsqueda de add-ons

Tras la autorización de continuar los elementos restantes, se añadió [una suite focalizada](../../services/backend/test/addons-search.test.mjs) de `routeAddonSearch` sin modificar la lógica de producción. Cubre respuesta válida/filtrado/paginación, rechazo de método/query/índice/configuración, fallo de transporte y paginación upstream inconsistente. Usa `node:test`, claves ficticias y fetch inyectado; no requiere framework, dependencias nuevas ni servicios reales.

**Verificado en ejecución:** `npm test`, desde `services/backend`, compiló y aprobó **7 pruebas, 0 fallos y 0 omitidas**; `npm run typecheck` terminó con código 0. Entorno: Node 26.7.0, npm 11.19.0 y TypeScript 5.9.3. Logs locales: `/tmp/opencode/bl005-tests.log` y `/tmp/opencode/bl005-typecheck.log`. `bash -n tools/check.sh` correcto. El comando compartido ahora ejecuta también `npm test`, después del typecheck; no se repitieron sus selecciones JVM/Rust ni se subieron estos cambios a GitHub. El run anterior no acredita esta suite nueva.

Alcance y aceptación en [spec 005](../../specs/005-addons/spec.md#bl-005--protección-focalizada-de-la-búsqueda-backend). No se cubren otros contratos backend, persistencia/idempotencia de telemetría, clientes de add-ons, upstream vivo o despliegue.
