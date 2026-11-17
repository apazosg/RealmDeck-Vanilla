# Versiones actuales del runtime

Actualizado: **2026-11-17**. Configuración en uso en el **POCO X8 Pro Max** (`2602BPC18G`, `dash`, Android 16).

## Versiones, origen y parches

| Componente | Versión en uso | Origen | Parches o adaptación |
|---|---|---|---|
| Proton/Wine | `proton-11.0-90624-arm64ec` | [The412Banner/proton-wine, `e5fa703`](https://github.com/The412Banner/proton-wine/tree/e5fa703ed7f7329e20d7ede481ab185cf8b1a8b2) | Build ARM64EC/Bionic con corrección ARM64 de copied-syscall y parche de asignación NLS fallback, según la procedencia del proveedor. |
| DXVK | `3.1.1-upstream-arm64-c6f453f` | [doitsujin/dxvk, `c6f453f`](https://github.com/doitsujin/dxvk/tree/c6f453f710a6be3246e893068b44ec5136929d8e) | **Sin parches de fuente.** Compilación Windows ARM64 y empaquetado WCP propios. |
| PanVK Mali | Zenith `26.3.1`, revisión declarada `795ca7ff3e8` | [panvk-kbase-android](https://github.com/zenithblue-oss/panvk-kbase-android/releases/tag/panvk-kbase-v26.3.1) | Adaptación externa de Mesa para Android/kbase. El launcher reempaqueta el binario sin modificarlo. `minApi=35`. |
| Wrapper Vulkan | GameNative `wrapper.tzst`; versión y commit de fuente no identificados | [Paquete GameNative](https://downloads.gamenative.app/graphics_driver/wrapper.tzst) | Se usa el binario del proveedor. Sus parches de fuente no están identificados; no se puede clasificar como upstream sin cambios. |
| Hooks | `libmain_hook.so`, `libhook_impl.so`; sin versión identificada | Mismo paquete GameNative | Integración externa conservada sin cambios locales. |
| Control no-OpenGL Mali | `libGL.so.1`, compilado con NDK `24.0.8215888` | [`no_opengl_shim.c`](../../tools/no_opengl_shim.c) | Artefacto local para el subproceso Wine Mali; no es un parche de PanVK ni de DXVK. |

**Upstream sin parches de fuente: DXVK.** Proton y PanVK incorporan las adaptaciones de sus proveedores. En wrapper y hooks falta identificar la revisión de fuente y sus modificaciones. La presencia de un parche en un build no demuestra que siga siendo necesario en cualquier otra versión.

## Perfiles Adreno del proyecto

| Perfil | Base | Parches declarados por el proveedor |
|---|---|---|
| `Turnip-WoW-scheduler-test` — Adreno 740 | Mesa `fe067b17d9` | Corrección del scheduler barycentric: limita las esperas al bloque actual. |
| `Turnip-V32-RP6sched` — Adreno 8xx | `whitebelyash/mesa-unified`, `turnip/gen8` v32 | Corrección del scheduler barycentric y exports ICD. |

Procedencia: [README](../../README.md#credits-and-how-it-works). Estos perfiles no forman parte de la configuración Mali indicada arriba.

## Identidad de los binarios en uso

SHA-256 de los archivos instalados, no de los paquetes WCP/ZIP:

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
