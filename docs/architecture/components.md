# Componentes y responsabilidades

| Componente | Responsabilidad observada | Evidencia |
|---|---|---|
| `MainActivity` / `PluviaApp` | Entrada Android y configuración de aplicación/Hilt. | [`MainActivity`](../../app/src/main/java/app/gamenative/MainActivity.kt#L45), [`PluviaApp`](../../app/src/main/java/app/gamenative/PluviaApp.kt#L31) |
| `PluviaMain` | Navegación y coordinación de lanzamiento, estado de la aplicación y pantalla activa. | [`PluviaMain`](../../app/src/main/java/app/gamenative/ui/PluviaMain.kt#L110) |
| `WoWForeverScreen` | Selección de modo, instalación/actualización del cliente, ruta del juego, ajustes y coordinación de la sesión. Delega la preparación; conserva UI y worker Classic. | [`WoWForeverScreen`](../../app/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt#L98), [`GamePath`](../../app/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt) |
| `WowLaunchPreparation` (funciones top-level) | Preparación de lanzamiento, configuración del juego/contenedor e instalación del runtime, sin Compose. Mantiene staging del login al final. | [`prepareLaunch`](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt#L34-L97), [extracción BL-008](../../specs/002-runtime-launch-graphics/spec.md#bl-008--separación-autorizada-de-la-preparación) |
| `XServerScreen` y paquete Winlator | Renderizado de sesión, eventos de entrada y puente con el runtime heredado; pantalla con lógica extensa. | [`XServerScreen`](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L403), `app/src/main/java/com/winlator/` |
| `WowClientDownloader` | Descarga y actualización del cliente desde CDN; lee y actualiza `.build.info`. | [`WowClientDownloader`](../../app/src/main/java/app/gamenative/ui/screen/wow/WowClientDownloader.kt#L21) |
| `BattleNetSignIn` / `Crypto` | Credenciales guardadas separadas por modo y preparación/limpieza de `login.txt`. | [`BattleNetSignIn`](../../app/src/main/java/app/gamenative/ui/screen/wow/BattleNetSignIn.kt#L41), [`Crypto`](../../app/src/main/java/app/gamenative/Crypto.kt#L13) |
| `forever-patcher` | Núcleo Rust que inspecciona/aplica parches de Classic Forever, expuesto por JNI y contrato JSON. | [`README nativo`](../../native/forever-patcher/README.md), [`contract.json`](../../native/forever-patcher/forever/contract.json) |
| Addons y backend | Gestión local de addons; el servicio remoto actúa como proxy de CurseForge y conserva reportes en Supabase. | [`ForeverAddonsService`](../../app/src/main/java/app/gamenative/ui/screen/wow/addons/ForeverAddonsService.kt#L16), [`backend addons`](../../services/backend/src/addons.ts#L315) |
| Web pública | Landing estática de descarga y soporte; comparte directorio fuente con el backend, pero se publica como proyecto Vercel independiente y no despliega sus API. | [Fuente HTML](../../services/backend/public/index.html), [despliegue web](../development/deployment.md#web-pública) |

**Implementado (inspección estática).** Hilt aparece en la aplicación y la actividad; estado de UI se distribuye además entre Compose, `ViewModel`, `PrefManager` y preferencias Android. No se encontró entidad Room en los componentes revisados; no debe inferirse una base relacional. La pantalla grande no implica una arquitectura modular por capas que el código no defina explícitamente.

La relación de inicio y capas de gráficos está en [overview.md](overview.md) y [runtime-native.md](runtime-native.md). Contratos de servicio y fallos observados: [integrations.md](integrations.md).
