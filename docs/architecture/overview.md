# Arquitectura: visión general

**Implementado (inspección estática).** La aplicación Android combina una capa de interfaz Compose y coordinación del juego con el runtime Winlator heredado, que ejecuta el cliente ARM64 de World of Warcraft dentro de un entorno Windows/Wine. El flujo identificable es `MainActivity` → `PluviaMain` → `WoWForeverScreen` (instalación y coordinación, delegando preparación a `WowLaunchPreparation.kt`) → `XServerScreen` (sesión gráfica e interacción). Puntos de entrada: [`MainActivity`](../../app/src/main/java/app/gamenative/MainActivity.kt#L45), [`PluviaMain`](../../app/src/main/java/app/gamenative/ui/PluviaMain.kt#L110), [`WoWForeverScreen`](../../app/src/main/java/app/gamenative/ui/screen/wow/WoWForeverScreen.kt#L98), [`prepareLaunch`](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt#L34) y [`XServerScreen`](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L403).

```mermaid
flowchart LR
  A[Android / Compose] --> B[PluviaMain]
  B --> C[WoWForeverScreen<br/>instalación y configuración]
  C --> D[WowLaunchPreparation.kt<br/>prepareLaunch]
  D --> E[XServerScreen / Winlator]
  E --> F[Cliente WoW ARM64 en Wine]
  C --> G[CDN Blizzard]
  C --> H[Classic Forever JNI]
  C --> I[API backend]
```

El contenedor Winlator y el juego son capas distintas de la presentación Android: `WowGraphicsProfile` elige configuración de renderer del juego, mientras el X server ofrece el contexto gráfico de la aplicación/runtime. El parche Classic Forever se integra como JNI Rust independiente; no es una fase Gradle `externalNativeBuild` en la configuración inspeccionada. El backend Vercel presta endpoints de addons, diagnóstico y rendimiento; no constituye el almacenamiento principal de preferencias o archivos de juego. La landing pública es otro componente: HTML estático publicado desde un proyecto Vercel independiente, aunque su fuente esté bajo `services/backend/`; no es el backend ni despliega sus API ([integraciones](integrations.md#web-pública-y-backend), [publicación](../development/deployment.md#web-pública)).

**RealmDeck Vanilla flow (static inspection).** The separate `app.realmdeck.vanilla` build starts in `PluviaMain` → `RealmDeckVanillaScreen` → `prepareVanillaLaunch` → `XServerScreen` with container `realmdeck_vanilla_112`. `VanillaDownloadService`/`VanillaClientDownloader` fetch the OctoWoW client under the selected game folder; `VanillaAddonsScreen` manages the OctoWoW catalog and bundled Questie-Octo; `VanillaChat` mounts the touch chat overlay. Its domain and contracts are in [012](../../specs/012-realmdeck-vanilla/spec.md).

Versiones y límites del runtime nativo: [runtime-native.md](runtime-native.md). Entidades y archivos persistidos: [data-model.md](data-model.md). Servicios externos: [integrations.md](integrations.md). Especificaciones funcionales separadas están en [instalación](../../specs/001-client-installation-update/spec.md), [runtime](../../specs/002-runtime-launch-graphics/spec.md), [login](../../specs/003-login-classic-forever/spec.md), [addons](../../specs/005-addons/spec.md) y [diagnóstico](../../specs/006-diagnostics-performance/spec.md); RealmDeck Vanilla en [012](../../specs/012-realmdeck-vanilla/spec.md); guías de desarrollo en [`development/`](../development/getting-started.md).

**Pendiente.** Los documentos históricos y pruebas puntuales no prueban ejecución general en dispositivos, compatibilidad global de GPU ni estabilidad en partida. Véase [evidencia de compatibilidad](../domain/compatibility-evidence.md); no se atribuye aquí ninguna verificación dinámica propia.
