# Agent entry point

RealmDeck Vanilla is an Android launcher for the OctoWoW Vanilla 1.12 client, with shared Android and core sources, Wine/Proton and DXVK, GPU-specific graphics profiles, and the public website at [realmdeck.fyi](https://realmdeck.fyi). Device support varies; an implemented configuration does not mean the game has been verified.

## Map and essential context

| Path | Responsibility / entry document |
|---|---|
| `app/src/main/java/app/gamenative/ui/screen/wow/` | Launcher, installation, login, and addons; [domain](docs/domain/overview.md) |
| `app/src/main/java/app/gamenative/ui/screen/xserver/`, `app/src/main/java/com/winlator/` | Session, containers, input, and presentation; [components](docs/architecture/components.md) |
| `app/src/main/cpp/`, `app/src/{main,modern}/jniLibs/` | Native sources and packaged binaries; [runtime](docs/architecture/runtime-native.md) |
| `native/forever-patcher/` | Rust JNI/core and Classic Forever contract; local instructions in `native/forever-patcher/AGENTS.md` |
| `services/backend/` | Addon, assistant, and report APIs using Supabase; [local instructions](services/backend/AGENTS.md) |
| `services/backend/public/index.html` | Public landing page, APK download, and Ko-fi; separate Vercel static project `realmdeck-website`; [spec 009](specs/009-public-website/spec.md) and [deployment](docs/development/deployment.md#web-pública) |
| `tools/` | Runtime preparation, JNI builds, and ADB synchronization |
| `app/src/test/`, `app/src/androidTest/` | JVM and instrumented tests; [testing](docs/development/testing.md) |
| `specs/` | [Catalog, templates, and SDD process](specs/README.md) |
| `docs/architecture/`, `docs/domain/`, `docs/development/` | [Architecture](docs/architecture/overview.md), [observed rules](docs/domain/business-rules.md), [getting started](docs/development/getting-started.md) |

Historical material in `.agents/planning/` has differing statuses; consult [compatibility evidence](docs/domain/compatibility-evidence.md). Do not treat a historical plan as a current instruction or a baseline as an approved requirement.

## Technologies and commands

Kotlin 2.1.21/Java 17, Compose/Hilt, Gradle 8.12.1/AGP 8.8.0; `modern` variant, ARM64, minimum API 29, and target 36. Rust JNI is built separately; the TypeScript backend uses an npm lockfile. Android requirements, setup, and execution: [getting started](docs/development/getting-started.md).

From the repository root, after preparing the SDK and components:

```bash
./gradlew assembleModernDebug
./gradlew :app:testModernDebugUnitTest --tests 'app.gamenative.ui.screen.wow.WowGraphicsProfileTest'
cargo test --manifest-path native/forever-patcher/core/Cargo.toml --locked
```

From `services/backend/`: `npm ci`, `npm run typecheck`, `npm run build`. These are documented commands, not results from this phase. See [testing](docs/development/testing.md) for lint, instrumentation, and test boundaries. See [deployment](docs/development/deployment.md) for signing and publishing.

## Conventions and architectural boundaries

- **Permanent RealmDeck criterion:** Forever and Classic (Vanilla) should share a single codebase as much as possible. Implement the launcher, touch UI, settings, chat, addons, and other shared logic once. Reuse existing code in both clients; separate only what real client differences require (startup, Lua API, CVars). This criterion also applies to existing code.
- **Permanent UI style criterion:** Similar UI components (selectors/dropdowns, buttons, dialogs, cards, text fields) share one style and one reusable composable per component type (same radius, border, height, colors, typography and overlay/layer treatment). Extract or extend a shared component instead of creating one-off variants; document any intentional new visual pattern in the affected spec.
- Follow the [configured conventions](docs/development/conventions.md), `.editorconfig`, and patterns in the affected area; make minimal changes without unrelated refactors, tools, or dependencies.
- Distinguish the APK, game files, and runtime components. Gradle packages prebuilt JNI; it is not configured to rebuild CMake or Rust automatically.
- Do not confuse the Android/XServer renderer with the game's Vulkan driver, or the Classic Forever patcher with the graphics driver.
- Preserve the separation between official and Classic Forever credentials, and check both ends of Android/backend or Kotlin/Rust contracts when changing them.
- This repository is public. Write documentation, specs, plans, and code comments in English. Follow Conventional Commits: `type(scope): concise imperative summary` (e.g. `fix(vanilla): restore touch controls on Pixel 10a`).
- Distinguish static inspection, execution with evidence, reports, inferences, and pending work according to the [labels](docs/domain/compatibility-evidence.md#etiquetas); do not invent requirements, support, or results.

## Procedure and completion

1. Scope the request; locate the relevant spec, sources, and tests without rereading the whole repository.
2. Follow the [SDD workflow](specs/README.md#flujo-para-un-cambio): specification, resolution of material ambiguities, design, and tasks proportionate to the change.
3. Implement only what is authorized. In documentation-only phases, do not change functional code, tests, or dependencies.
4. Run checks relevant to the change, not unrelated suites by default. For documentation, check links, references, and the diff; for code, use the relevant tests and build/lint checks described in the guide.
5. Update affected specs/docs; check `git diff --check` and ensure there are no unrelated changes. Report changes, actual command results, and unverified limitations without claiming historical tests as your own.

## Operations with consequences

Do not publish APKs, deploy, publish release notes, or change security settings without user authorization; public release notes require explicit approval according to the README. Explain and confirm incompatible migrations or actions with a real risk of data loss, financial loss, or production impact unless already authorized. Do not reconfirm local work included in the request.

`tools/sync_wow_to_device.sh` **deletes remote files in `Data/` that are absent from the source**; uninstalling to change the signing key can lose local data. Do not run these actions as an implicit part of verification. Do not publish credentials, signing keys, environment values, or game files. See [deployment](docs/development/deployment.md) for details and configuration.
