# Versiones actuales del runtime

Actualizado: **2026-12-02**. Configuración actual observada en fuentes de la rama experimental; no equivale a soporte verificado para todos los dispositivos. El ensayo DroidDeck Bionic del 25 de noviembre y la captura de binarios del 17 de noviembre en el **POCO X8 Pro Max** se conservan abajo como evidencia histórica.

## Versiones, origen y parches

| Componente | Versión configurada | Origen | Parches o adaptación |
|---|---|---|---|
| Proton/Wine | `proton-11.0-14.1-arm64ec`, código `18`; WCP `DroidDeck-proton-11.0-14.1-arm64ec.wcp` | [The412Banner/proton-wine, `build-bionic-layers-20261124-v18`](https://github.com/The412Banner/proton-wine/releases/tag/build-bionic-layers-20261124-v18), fijado en [`fetch_components.sh`](../../tools/fetch_components.sh#L26-L27) | SHA-256 del WCP: `bf94176180e96584185835f9e80b168666f9fa752aa9583cfedb8fe493134ff6` ([manifiesto](../../tools/components.sha256)). |
| DXVK | `3.2-upstream-arm64-1011dd9` | [doitsujin/dxvk, `1011dd97474a1c8c2608f3466429e4df45b36b7c`](https://github.com/doitsujin/dxvk/tree/1011dd97474a1c8c2608f3466429e4df45b36b7c), versión por defecto de [`build_dxvk_upstream.sh`](../../tools/build_dxvk_upstream.sh#L16-L17) | **Sin parches de fuente.** Compilación Windows ARM64 y empaquetado WCP propios; SHA-256 `c1a22ad24fbe03ff115a0061e080829ef70d3656b09cc91514b230b4d2c4ea57` ([manifiesto](../../tools/components.sha256)). |
| PanVK Mali (default) | Zenith `27.0.0` (`521d5e60aa`), Mesa `27.0.0-devel`, 2026-12-26 | [panvk-kbase-v27.0.0](https://github.com/zenithblue-oss/panvk-kbase-android/releases/tag/panvk-kbase-v27.0.0) | Prerelease `universal-v6-v14`, `minApi=35`. Saved Zenith 26.3.1 and beta.17 selections resolve to `PanVK-Mali-27.0.0`. |
| PanVK Mali (SM-G998B default) | JimVulkan `1.7.0` (r11), Mesa `27.0.0-devel`, 2026-12-16 | [mali-panvk v1.7.0](https://github.com/JimVulkan/mali-panvk/releases/tag/v1.7.0) | Saved 1.5.0 and 1.6.0 selections resolve to `PanVK-Mali-JimVulkan-1.7.0` so r10 files are not reused. Upstream reports fixes for D3D9 memory leaks, placed mappings in 32-bit Wine, exact BC7 decoding and MediaTek coherency. |
| Wrapper Vulkan | GameNative `wrapper.tzst`; versión y commit de fuente no identificados | [Paquete GameNative](https://downloads.gamenative.app/graphics_driver/wrapper.tzst) | Se usa el binario del proveedor. Sus parches de fuente no están identificados; no se puede clasificar como upstream sin cambios. |
| Hooks | `libmain_hook.so`, `libhook_impl.so`; sin versión identificada | Mismo paquete GameNative | Integración externa conservada sin cambios locales. |
| Control no-OpenGL Mali | `libGL.so.1`, compilado con NDK `24.0.8215888` | [`no_opengl_shim.c`](../../tools/no_opengl_shim.c) | Artefacto local para el subproceso Wine Mali; no es un parche de PanVK ni de DXVK. |

La app configura el contenedor `wow_forever` y selecciona Proton/DXVK indicados arriba en [`WowLaunchPreparation.kt`](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt#L25-L29). **Upstream sin parches de fuente: DXVK.** Proton y PanVK incorporan las adaptaciones de sus proveedores. En wrapper y hooks falta identificar la revisión de fuente y sus modificaciones. La presencia de un parche en un build no demuestra que siga siendo necesario en cualquier otra versión.

## Ensayo histórico DroidDeck Bionic (2026-11-25)

Esta configuración ya no es la actual. El ensayo usó `proton-11.0-12.8-arm64ec-16`, WCP `DroidDeck-Proton-11.0-12.8-arm64ec.wcp` del build [Bionic `build-bionic-layers-20261118-v16-unwind`](https://github.com/The412Banner/proton-wine/releases/tag/build-bionic-layers-20261118-v16-unwind), con SHA-256 `3cc74b877bc8707d75aa2cc22e335373b6a6c0b6b1937c7b3c2cd98e55de2e89`; `WineInfo` obtenía su identidad del perfil normalizado para admitir el código `16`. DXVK era `3.1.1-upstream-arm64-c6f453f`, compilación Windows ARM64 propia y no las DLL x86-64 de DroidDeck. Se usaba el contenedor independiente `wow_forever_droiddeck`, sin reutilizar el prefijo `wow_forever`. Resultados y límites: [spec 002](../../specs/002-runtime-launch-graphics/spec.md#ensayo-droiddeck-bionic-2026-11-25).

En los ensayos de esa configuración se reportó un error fatal CSF de Mali, `VK_ERROR_DEVICE_LOST` en DXVK y `DeviceLost:PresentFailed` en WoW con PanVK beta17; las trazas no aislaron la causa. El usuario reportó que JimVulkan `1.6.0` (r10), Mesa `27.0.0-devel`, permitió entrar al mundo con ese Proton y DXVK 3.1.1. Esto no verifica el runtime actual ni demuestra estabilidad prolongada, mejora de FPS o tiempo de arranque. Zenith `26.3.1` siguió siendo el perfil PanVK predeterminado. La compilación upstream DXVK histórica `c6f453f710a6be3246e893068b44ec5136929d8e` y el WCP `dxvk-3.1.1-upstream-arm64-c6f453f.wcp` (SHA-256 `a2fca1c4d5613c32ff1b9cab303cbebb53a9946c42e43c0556a33a4e2b79248f`) también quedan registrados en [spec 002](../../specs/002-runtime-launch-graphics/spec.md#ensayo-droiddeck-bionic-2026-11-25).

## Perfiles Adreno del proyecto

| Perfil | Base | Parches declarados por el proveedor |
|---|---|---|
| `Turnip-V32-RP6sched` — Adreno 8xx | `whitebelyash/mesa-unified`, `turnip/gen8` v32 | Corrección del scheduler barycentric y exports ICD. |
| `Turnip-v27.0.0-r2` — all Adreno GPUs | [Banners-AIO r2](https://github.com/The412Banner/Banners-Turnip/releases/tag/v27.0.0-20270101-r2) | Manual only. The new ID prevents an existing `meta.json` from skipping extraction. Automatic keeps V32 on Adreno 800–849 and System Vulkan on other Adreno models. |

Procedencia: [README](../../README.md#credits-and-how-it-works). Estos perfiles no forman parte de la configuración Mali indicada arriba.

## Bundled Mali drivers

System Vulkan uses no bundled driver. Both PanVK archives include the no-OpenGL shim. Installation checks the following SHA-256 hashes of `libvulkan_panfrost.so`, not the ZIP files:

| Driver | Asset | SHA-256 |
|---|---|---|
| Zenith 27.0.0 | `panvk-mali-27.0.0.zip` | `96529f74c4e7d2eb0200c557e50c887157823b50ef68b264abf36a5c70f63388` |
| JimVulkan 1.7.0 (r11) | `panvk-mali-jimvulkan-1.7.0.zip` | `7ec4ffa9cfd141f3e38f9b1999a9ed8e17d4acce4fa0cce88edb1567fe926482` |

## Identidad histórica de los binarios (2026-11-17)

SHA-256 de los archivos instalados en el POCO X8 Pro Max en esa fecha, no de los paquetes WCP/ZIP ni del nuevo ensayo DroidDeck en xaga:

| Archivo | SHA-256 |
|---|---|
| Proton `bin/wine` | `389c7e15f699471042845a24fa47ce7d4e3276fd23181e0afb78b63b91cecc3f` |
| DXVK `dxgi.dll` | `d5208a6f592f28490040bba1ec11cd3998ab9342f1aef73d929bd3038f64cb81` |
| DXVK `d3d11.dll` | `34678e0c165b1e86a931a5768fafc276aa57801a72036b179ab79b1143c1a303` |
| PanVK `libvulkan_panfrost.so` | `62c2b3f98ca987d5ab50b6f01e2d2c1c5b3ee995fe93666aa5da9415f65c3348` |
| Wrapper `libvulkan_wrapper.so` | `b598a54166790a6fc071f08495f141f92dc192f1eb339e029bfc7a303c7486ce` |
| `libmain_hook.so` | `de9418db319242ad08e2c0d52ecfefb1eeede5341989ef1aa20cba8dca8fb926` |
| `libhook_impl.so` | `63d5960e97119a93a00c0d5b7fa1c4e4a84ec47f7dd7c15024142f1943487632` |

Preparación: [build DXVK](../../tools/build_dxvk_upstream.sh), [componentes generales](../../tools/fetch_components.sh), [componentes Mali](../../tools/fetch_mali_components.sh). Hashes de paquetes: [`components.sha256`](../../tools/components.sha256).
