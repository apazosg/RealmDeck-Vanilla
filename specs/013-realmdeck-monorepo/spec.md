# 013 — RealmDeck Android monorepo

**Decision: 2026-12-26. Migration in progress.** One source repository, two independent applications and one shared Android library. Share the mobile experience without coupling the game runtimes.

## Migration status

[Settings](../../settings.gradle.kts) register three modules. The apps share a [build script](../../app/build.gradle.kts) but have separate launcher entries, assets and outputs. The core library provides touch Lua, textures, MobileUI and shared HUD decoding. The former `:app` directory remains a shared source root, not a fourth module. Launcher and addon screens, server status and the Vanilla download service belong to their respective apps. Both applications still compile shared launcher state, login and runtime code; their complete isolation is pending.

Before migration, both APKs included the Forever patcher and Questie-Octo. [Launch preparation](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt) still selects a common DXVK wrapper for Vanilla while installing its own x32 DLL. Do not remove the wrapper until the loaded DLL is verified on device.

## Acceptance criteria

| ID | Required outcome | Evidence for completion |
|---|---|---|
| AC-1 | Forever and Vanilla each depend on `realmdeck-core`, never on one another. Core depends on neither application. | Build core alone and inspect the three Gradle dependency graphs. No client source tree is compiled into the other app. |
| AC-2 | Build either app alone or both together without changing a global client selector. Preserve existing Android IDs, signing compatibility and separate update channels. | Inspect both manifests, artifact paths, signing certificates and update selection per app. A release of one app does not require releasing the other. |
| AC-3 | Each app owns its runtime selection and exclusive files. A clean Vanilla build needs no Forever patcher. | Check both APK inventories against the [ownership table](design.md). Confirm the runtime actually loaded in each game separately. |
| AC-4 | Vanilla is the reference for touch interaction. One implementation drives both clients; API differences stay local. | Verify camera plus movement, wheel assignment and activation in combat, edit persistence, chat, bags and loot in both games. Check Forever controller mode separately. |
| AC-5 | Addon catalogs, authentication and game installers remain client-specific. | Open each catalog and verify its source, installation destination and login flow. Classic Forever is not Vanilla. |

## Maintaining the specs

This spec owns module boundaries, not feature behavior. For a feature change, update its existing spec with the owning module, shared scenario, client exceptions and evidence per affected client. Link to the shared scenario instead of copying it. If ownership changes, update the [design](design.md) in the same change. Record untested cases as pending.

Example: a wheel gesture belongs in [004](../004-input-controls/spec.md) and applies to both games. A Forever combat restriction is an exception to that scenario, not a second wheel spec. A Vanilla DXVK change belongs in [002](../002-runtime-launch-graphics/spec.md) with the Vanilla-specific evidence linked from [012](../012-realmdeck-vanilla/spec.md).

Moving local checkouts, merging unrelated worktrees, renaming remotes and publishing releases are outside this migration specification.
