# 002 — Runtime, inicio y gráficos

**Estado:** baseline descriptivo de implementación observada; no constituye requisito aprobado.

## Objetivo y contexto

Describir la preparación del contenedor Wine/Proton y el renderer elegido por el launcher para ejecutar el cliente ARM64. El driver Vulkan del contenedor es distinto del renderer que declara WoW (`gxApi`).

## Alcance observado y límites

Incluye configuración del contenedor, configuración de juego, runtimes/drivers y puente Classic Forever. No especifica rendimiento esperado, certificación de dispositivos ni éxito de login/personaje/juego; la presencia de un bridge no demuestra compatibilidad binaria del artefacto instalado.

## Comportamiento implementado (inspección estática)

`prepareLaunch` recupera transacciones pendientes de addons/estado del asistente, elimina el login file previo e instala los componentes runtime incluidos. Después verifica `.build.info`, prepara la configuración y el addon puente; en modos no oficiales instala el contrato y configura por separado Classic Forever o Forever Plus. Vuelve a retirar el login file antes de comprobar/descargar el ejecutable. A continuación crea o actualiza el contenedor y fija `execArgs` a `-d3d11`, con argumentos adicionales para cada modo no oficial; finalmente carga y prepara las credenciales del modo escogido.

La configuración común actual reporta `graphicsDriver=Wrapper`, `displayRenderer=vulkan`, `dxwrapper=dxvk-3.2-upstream-arm64-1011dd9-1`, `wineVersion=proton-11.0-14.1-arm64ec-18`, variante `bionic` y `wow64Mode=true`; usa el contenedor `wow_forever` y asigna `G:` a raíz del juego. WoW tiene `gxApi "D3D11"`, para que DXVK traduzca D3D11 a Vulkan. Mali uses Zenith 27.0.0 by default, with separate PanVK profiles and manual Turnip options for Adreno. La biblioteca Mali se carga por la ruta privada del wrapper y no reemplaza el driver Android del sistema. La identidad runtime y los assets seleccionados se declaran en [`WowLaunchPreparation.kt`](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt#L25-L29); los dos WCP Proton anteriores ya no forman parte del bundle actual.

### Presentación y cadencia de WoW (fase 2)

`TfgVkManager` selecciona la capa Vulkan `VK_LAYER_TFG_framegen` para `wow_forever` Bionic con PanVK, Turnip o Mali System Vulkan (`wrapper-gamenative`, p. ej. Pixel 10a). `BionicProgramLauncherComponent` prepara la capa en lugar de LSFG y `XServerScreen` desactiva el limitador heredado. Gradle empaqueta `libtfg.so` ARM64; su [compilación nativa](../../app/src/main/cpp/tfg/build.sh) es independiente.

Con TFG activo el objetivo predeterminado de 45 FPS visuales corresponde a 22,5 originales y generación ×2. Desactivado, se limita directamente la presentación de originales al objetivo elegido. Android recibe una preferencia por el menor refresco compatible de al menos 60 Hz que repita cada fotograma un número entero de veces sin cambiar la resolución. No se garantiza el modo efectivo ni la tasa alcanzada. Turnip sigue pendiente de prueba en Adreno.

## Entradas, resultados y errores

Entradas: `GpuProfile`, tamaño de pantalla, raíz, región y modo de servidor. Resultado: ID de contenedor o error por permisos, metadatos ausentes, contrato no instalable/unsafe, bridge no disponible o creación del contenedor. `ensureGameConfig` conserva ajustes iniciales existentes en gran medida y fuerza renderer/resolución/portal descritos en comentarios; también migra valores de config beta al crear la config nueva.

## Restricciones comprobables

- **Implementado (inspección estática):** build Gradle empaqueta `jniLibs` precompiladas; no se observó `externalNativeBuild` configurado. Runtime nativo y bridge no equivalen a compilación durante Gradle.
- Límite temporal documentado por código: `CLASSIC_FOREVER_STARTUP_BUDGET_NANOS` es 10 minutos; watchdog de login usa 10 minutos (spec 003). No se fija un SLA de inicio ni FPS.

## Criterios de caracterización (no requisitos aprobados)

| Dado / Cuando | Entonces observado en código | Referencia |
|---|---|---|
| Renderer reporta texto Mali aunque hardware de entrada indique Adreno 8xx / `WowGraphicsProfile.detect` | prioriza Mali y da perfil predeterminado PanVK; la detección por renderer no califica kernel/GPU. | [WowGraphicsProfileTest](../../app/src/test/java/app/gamenative/ui/screen/wow/WowGraphicsProfileTest.kt), `maliDetectionIsCaseInsensitiveAndTakesPriorityOverAdrenoHardware`. |
| Modo oficial vs Classic Forever / `prepareLaunch` crea configuración | oficial usa `-d3d11`; Classic agrega `-config ClassicForever.wtf`, configura D3D11/portal clásico por separado. | [GameConfigTest](../../app/src/test/java/app/gamenative/ui/screen/wow/GameConfigTest.kt), `classicForeverConfig_isSeparateAndDoesNotRedirectOfficialConfig`, `resolution_alwaysMatchesContainer`. |
| Runtime PanVK incompleto / validador de instalación | presencia/tamaño/hash/metadata no válidos se rechazan como instalación inválida; el test metadata-first caracteriza extracción parcial/reintento. | [PanvkRuntimeFilesTest](../../app/src/test/java/app/gamenative/ui/screen/wow/PanvkRuntimeFilesTest.kt), `metadataFirstPartialExtractionIsInvalidAndCanBeRetried`. |

Los tests citados son **Implementado (inspección estática)**, no ejecutados; no acreditan GPU real ni inicio del cliente.

## Evidencias, incertidumbres e inconsistencias

- [`prepareLaunch`, `containerConfig`, `ensureGameConfig`, extraídos en BL-008](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt); [`WowGraphicsProfile`](../../app/src/main/java/app/gamenative/ui/screen/wow/WowGraphicsProfile.kt#L3-L46); [`PanvkRuntimeFiles`](../../app/src/main/java/app/gamenative/ui/screen/wow/PanvkRuntimeFiles.kt#L7-L36); [Gradle jniLibs](../../app/build.gradle.kts#L120-L130); bridge Kotlin (`ForeverPatchBridge.kt`).
- Mali options: System Vulkan, Zenith 27.0.0 (`521d5e60aa`) and JimVulkan 1.7.0 (r11). Automatic uses Zenith on Mali, JimVulkan on Vanilla SM-G998B and System Vulkan on Pixel or PowerVR. Resolve `PanVK-Mali-26.3.1` and `PanVK-Mali-beta17` in either preference key to `PanVK-Mali-27.0.0`.
- Resolve JimVulkan 1.5.0 and 1.6.0 in either preference key to `PanVK-Mali-JimVulkan-1.7.0` (r11). Never reuse the extracted r10 directory.
- Adreno offers System Vulkan, `Turnip-V32-RP6sched` and `Turnip-v27.0.0-r2` (Banners-AIO for all Adreno GPUs). Automatic keeps V32 for Adreno 800–849 and System Vulkan elsewhere on Adreno, with Pixel always using System Vulkan.
- **Reportado (no verificado aquí):** el antecedente RealmDeck POCO xaga/Mali-G610 (login/in-game reportados) y el smoke test del launcher de esta bifurcación tienen versiones/artefactos y alcance de prueba distintos, no resultados contradictorios ni soporte universal. No generalizar a POCO X8 ni a todos los Mali.
- **Pendiente:** confirmar runtime empaquetado/instalado y flujo nativo compatible con cada versión de cliente y dispositivo. La lectura estática de la invocación bridge no prueba que el patch alcance login in-game.

## Identidad del runtime y build upstream (2026-11-17)

Los 34–35 FPS observados estaban condicionados por el limitador de FPS, según confirmó el usuario; no representan el rendimiento máximo ni permiten comparar runtimes.

**Implementado (inspección estática, revisión del 17-11-2026):** en esa revisión, el default volvía al runtime previamente usado `proton-11.0-90624-arm64ec`, que el selector referenciaba como `wineVersion=proton-11.0-90624-arm64ec-1`. El runtime experimental SDK28 conservaba su asset, metadata raw `versionName=11.0-2-arm64ec` e identidad normalizada `proton-11.0-2-arm64ec`; en una preparación limpia se descargaban/verificaban ambos WCP de aquella revisión.

**Estado actual (2-12-2026, inspección estática y paquete publicado):** `prepareLaunch` selecciona Proton `proton-11.0-14.1-arm64ec`, código `18`, asset `DroidDeck-proton-11.0-14.1-arm64ec.wcp`, DXVK `3.2-upstream-arm64-1011dd9` y contenedor `wow_forever`. `tools/fetch_components.sh` ya no incluye `proton-11.0-90624-arm64ec` ni `proton-11.0-2-arm64ec-sdk28.wcp`, e incorpora el WCP DroidDeck 14.1. El APK corregido 0.0.4 excluye los dos assets Proton antiguos; la evidencia de build y composición del paquete está en [despliegue](../../docs/development/deployment.md#apk-android). Esto no constituye una prueba de instalación, lanzamiento ni compatibilidad Android del runtime actual.

**Verificado (ADB, trial A):** con Proton previo y DXVK upstream 3.1.1, a las 20:34:00.655 el estado nativo fue `apply PATCHED` y se mostró la selección de personajes (`/tmp/opencode/runtime-upstream/wifi/trial-A-after-patch.png`); luego, la captura `/tmp/opencode/runtime-upstream/wifi/trial-A-world-final.png` mostró personaje en Ironforge/The Great Forge con mundo y UI renderizados. El overlay indicó 34.2 FPS instantáneos, no un benchmark. El hash del prefijo `dxgi` coincide con el DXVK upstream nuevo. En el control anterior, Proton SDK28 con el mismo DXVK permaneció en el splash inicial. El usuario confirmó después que funciona correctamente y que había salido del juego. La observación acredita llegada al mundo en este ensayo, no estabilidad general ni rendimiento sostenido.

**Build upstream (verificado):** doitsujin/dxvk commit `c6f453f710a6be3246e893068b44ec5136929d8e` compiló con Meson 1.12.1/Ninja 1.13.2, glslang 16.6.0 y LLVM-MinGW 20261104, usando cross-file Windows AArch64. Compilación (327 pasos) e instalación completaron con exit 0; `d3d11.dll` y `dxgi.dll` son PE32+ `IMAGE_FILE_MACHINE_ARM64 (0xAA64)`. Se empaquetaron en `dxvk-3.1.1-upstream-arm64-c6f453f.wcp` junto con metadata y licencia; SHA-256 `a2fca1c4d5613c32ff1b9cab303cbebb53a9946c42e43c0556a33a4e2b79248f`. La receta [`build_dxvk_upstream.sh`](../../tools/build_dxvk_upstream.sh) y `fetch_components.sh` regeneran el asset. El trial A reportó `PATCHED` y llegada al mundo con Proton previo; no demuestra estabilidad general ni rendimiento sostenido.

Las [versiones del runtime](../../docs/architecture/runtime-native.md) distinguen la configuración experimental actual y los hashes históricos de binarios instalados.

## Ensayo DroidDeck Bionic (2026-11-25)

- **Implementado (inspección estática):** se selecciona el WCP `DroidDeck-Proton-11.0-12.8-arm64ec.wcp`, código `16`, del build Bionic `build-bionic-layers-20261118-v16-unwind`. Se usa un contenedor independiente para no reutilizar el prefijo anterior. `WineInfo.fromIdentifier` toma `verName` del perfil normalizado, sin truncar incorrectamente el sufijo de dos dígitos. La descarga está fijada por SHA-256 en `tools/components.sha256`.
- **Implementado:** DXVK pasa de `2.4.1-wow-aarch64-test` a la compilación upstream ARM64 `3.1.1-upstream-arm64-c6f453f`; no se importan el runtime glibc ni las DLL x86-64 de DroidDeck. No se cambian los drivers predeterminados ni el parcheador JNI/Rust.
- **Verificado en ejecución (trazas ADB, POCO xaga/Mali-G610, Android 14):** con PanVK beta17 y DXVK 3.1.1 se registró `apply PATCHED` a las 21:57:46, seguido a las 21:58:32 de error fatal CSF de Mali, `VK_ERROR_DEVICE_LOST` en DXVK y `DeviceLost:PresentFailed` en WoW. El cierre manual ocurrió después; no se atribuye el bloqueo al login ni a falta de memoria. Las trazas no aíslan la causa entre DXVK y PanVK.
- **Reportado por el usuario:** manteniendo el nuevo Proton y DXVK 3.1.1, seleccionar manualmente JimVulkan 1.6.0 permitió entrar al mundo. No demuestra estabilidad prolongada ni mejora de FPS o tiempo de arranque.
- **Verificado en local:** descarga/checksums, identidad PE ARM64 de DXVK, compilación `assembleModernDebug` y firma del APK. **Pendiente:** A/B controlado y sesión prolongada; la ampliación posterior de telemetría aún no se ha probado en móvil. Véase [spec 006](../006-diagnostics-performance/spec.md#ampliación-de-telemetría-2026-11-25).

## BL-008 — Separación autorizada de la preparación

El usuario autorizó separar la preparación del lanzamiento de `WoWForeverScreen.kt`, sin cambiar el comportamiento. La baseline anterior es histórica: tras BL-002, el staging del login ocurre al final, después de preparar y verificar el contenedor.

- **FR-01:** trasladar `prepareLaunch` y sus funciones de configuración e instalación a `WowLaunchPreparation.kt`, en el mismo paquete y sin dependencias Compose. La pantalla conserva la llamada, dispatchers, manejo de errores y coordinación de sesión.
- **FR-02:** conservar las operaciones, parámetros, rutas, versiones, mensajes y límites de captura de errores. Mantener limpieza estricta inicial, preparación/configuración/descarga/contenedor y staging final del vault elegido.
- **FR-03:** conservar los símbolos internos utilizados por pruebas y modelos. No modificar UI, watcher, worker Classic, JNI/Rust ni políticas de seguridad o sesión.

| Criterio | Verificación prevista |
|---|---|
| AC-01 / FR-01 | Una única implementación de preparación, fuera de la pantalla; archivo extraído sin Compose. |
| AC-02 / FR-02 | Comparación de las declaraciones trasladadas y del resto de la pantalla con la fuente previa; solo cambian ubicación, visibilidad necesaria e imports. |
| AC-03 / FR-03 | Pruebas existentes de configuración, perfil, runtime PanVK, login, downloader y resolución; compilación `assembleModernDebug`. No equivale a probar el APK en dispositivo. |

### Resultado y evidencia BL-008

**Implementado (inspección estática):** la preparación reside en [WowLaunchPreparation.kt](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt), sin Compose; la pantalla (`WoWForeverScreen.kt`, líneas 320–349) conserva llamada, dispatchers, capturas y arranque del worker. Pasó de 1.846 a 1.552 líneas; el archivo extraído tiene 308. La comparación con la fuente inmediatamente anterior confirmó declaraciones idénticas salvo visibilidades y sustitución del alias por `WowGraphicsProfile`; el resto de la pantalla solo pierde esas declaraciones, imports obsoletos y líneas vacías. La revisión independiente no encontró defectos. Se satisfacen AC-01 y AC-02 mediante esta comparación, no por inferirlos de los tests.

**Verificado en ejecución (JVM y build local):** desde la raíz:

```bash
./gradlew --offline :app:testModernDebugUnitTest \
  --tests 'app.gamenative.ui.screen.wow.GameConfigTest' \
  --tests 'app.gamenative.ui.screen.wow.WowGraphicsProfileTest' \
  --tests 'app.gamenative.ui.screen.wow.PanvkRuntimeFilesTest' \
  --tests 'app.gamenative.ui.screen.wow.BattleNetSignInTest' \
  --tests 'app.gamenative.ui.screen.wow.WowClientDownloaderTest' \
  --tests 'app.gamenative.ui.screen.wow.FitScreenSizeTest' \
  :app:assembleModernDebug
```

`BUILD SUCCESSFUL in 16s`; los XML registraron **37 pruebas, 0 fallos, 0 errores y 0 omitidas**: 8 de configuración, 4 de perfil, 3 de PanVK, 5 de login, 11 del downloader y 6 de resolución. Log temporal no versionado: `/tmp/opencode/bl008-validation.log`. AC-03 está verificado para JVM/build, no para lanzamiento en dispositivo.

APK generado: `/home/adrian/dev/wow-forever-mali/app/build/outputs/apk/modern/debug/app-modern-debug.apk`, 245.223.823 bytes, SHA-256 `cfd10a8a4995a9e6f5bd2244e168333398e104cb7b958c5989f7a586a7a0fd67`; ZIP con `AndroidManifest.xml` presente. En esa verificación local no se ejecutaron JNI, instrumentación, lint, suite global, Rust/backend ni servicios, ni se instaló o publicó el APK.

**Reportado posteriormente por el usuario:** probó el APK de esta extracción y confirmó que funciona perfectamente. Este reporte es distinto del correspondiente a BL-002; no es una ejecución propia ni una prueba instrumentada. No se indicaron modelo del dispositivo ni escenarios concretos, y no acredita compatibilidad universal.
