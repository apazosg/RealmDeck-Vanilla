# 013 — Migration and evidence

IDs refer to the [acceptance criteria](spec.md). Run commands from the repository root. Unchecked items include work still pending.

## Repository split checkpoint — 2026-12-26

- Local public checkout: `/home/adrian/dev/realmdeck-vanilla` keeps `:realmdeck-core` and `:realmdeck-vanilla`; the Forever module, ForeverGo assets and native patcher moved to `/home/adrian/dev/realmdeck-forever`.
- Private companion: `/home/adrian/dev/realmdeck-forever` has its own Git repository and composite build. `:realmdeck-forever` substitutes `app.realmdeck:realmdeck-core:local` with `../realmdeck-vanilla`'s `:realmdeck-core`.
- Verified: `./gradlew :realmdeck-vanilla:assembleModernDebug` passed from the public checkout; `./gradlew :realmdeck-forever:assembleModernDebug` passed from the private companion.
- Pending: T3 permanent source boundaries in the shared `app` tree, doc/CI cleanup, creating a private remote, and rewriting or replacing the existing public remote history (commit `ec4347c` still contains the patcher and Forever sources).

## User-reported device results — 2026-12-26

- **Vanilla:** accepted for now.
- **Forever (POCO X8 Pro Max):** the user reproduced the same 3D texture corruption at login after retesting the APK with the PanVK 26.3.1 BCn workaround. The earlier login failure remains open; whether the in-memory patch was applied on this device is unverified.

## First migration checkpoint — 2026-12-26

- [x] `:realmdeck-core:assembleDebug` passed. The AAR contains the shared wheel, HUD, textures and MobileUI. Debug dependency reports show both apps depend on core and no reverse dependency.
- [x] `:realmdeck-forever:assembleModernDebug` and `:realmdeck-vanilla:assembleModernDebug` passed together and separately. Each app passed the 11 existing `AppUpdaterTest` cases.
- [x] Compared debug APKs to the pre-migration builds with `aapt`, `apksigner` and ZIP inspection. Package IDs, versions and signing certificates match. Only Forever includes the patcher, contract, controller and Lua adapter; only Vanilla includes Questie-Octo and DXVK 2.7.1 x32. Both include the shared touch implementation.

## Second migration checkpoint — 2026-12-26

- [x] Inspected both debug APKs: each contains its own launcher and addon screen classes, not the other client's. Only Vanilla includes `VanillaDownloadService` in DEX and the merged manifest. Both contain the core `MobileHudDecoder`.
- [x] Built core and both debug APKs. `FitScreenSizeTest`, `GameConfigTest`, `AppUpdaterTest` and `WowGraphicsProfileTest` passed on both modules (29 tests each). These tests do not verify HUD behavior in game.

## Remaining work

- [ ] **T1 · AC-2, AC-3.** Capture the two existing `:app` manifests, versions, signing identities, update destinations and APK inventories. Trace the Vanilla wrapper and local `d3d9.dll` in `WowLaunchPreparation.kt` before deciding which runtime files can be removed.
- [ ] **T2 · AC-1, AC-2 · after T1.** Register the three modules in `settings.gradle.kts`. Split `app/build.gradle.kts`, manifests, application entry points and client configuration. Build `:realmdeck-core:assembleDebug` independently and inspect dependencies in all three modules.
- [ ] **T3 · AC-3, AC-5 · after T2.** Separate launcher, runtime, JNI, addon and login sources and assets by [ownership](design.md). Check a clean Vanilla build without `libforever_patcher_jni.so`. Inspect both APKs with `unzip -Z1`: Forever must not contain Questie-Octo; Vanilla must not contain the patcher, Forever Lua adapter or ForeverGo controller. Check positive presence in the owning APK too.
- [ ] **T4 · AC-4 · after T2.** Move shared controls, HUD and chat to core, keeping client bindings in each app. Run the scenarios in AC-4 and record results separately in the feature specs.
- [ ] **T5 · AC-1–AC-5 · after T3 and T4.** Update build and release task references, including [Vanilla CI](../../.github/workflows/vanilla-release.yml). Run `./gradlew :realmdeck-forever:assembleModernDebug :realmdeck-vanilla:assembleModernDebug` and each task independently. Compare identities and artifacts to T1. Verify launch, loaded graphics components, login and catalogs on device. Record build, device, client and observed result; do not infer game compatibility from packaging.
