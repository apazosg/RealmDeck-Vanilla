# 013 — Module boundaries

Target dependency direction: `:realmdeck-forever → :realmdeck-core ← :realmdeck-vanilla`. Each app supplies its own entry point, configuration and client adapters. Core must not select a client by package name, import an app's `BuildConfig` or instantiate its launcher.

| Capability | Core | Forever | Vanilla | Feature specs |
|---|---|---|---|---|
| Mobile experience | Touch routing, HUD contract, wheel, editing, chat UI and shared settings | Modern Lua bindings, secure actions, controller integration | Lua 1.12 callbacks and bindings | [004](../004-input-controls/spec.md), [010](../010-mobile-experience/spec.md) |
| Game launch | Only identical session primitives | Windows ARM64, ARM64EC, DXVK 3.2 ARM64 | Windows x86, WoWBox64, DXVK 2.7.1 GPLAsync x32 | [002](../002-runtime-launch-graphics/spec.md), [012](../012-realmdeck-vanilla/spec.md) |
| Installation and login | Reused UI and download primitives | Battle.net, Classic Forever, Forever Plus, native patcher | OctoWoW, ClassicAPI and loader | [001](../001-client-installation-update/spec.md), [003](../003-login-classic-forever/spec.md), [011](../011-classicapi/spec.md), [012](../012-realmdeck-vanilla/spec.md) |
| Addons | Shared touch assets; no catalog selection | Forever manager, WowUp, ForeverGo controller and touch adapter | OctoWoW manager, Questie-Octo | [005](../005-addons/spec.md), [012](../012-realmdeck-vanilla/spec.md) |
| Android updates | Common release parsing and download logic | `app.wowforever.mali`, Forever feed | `app.realmdeck.vanilla`, Vanilla feed | [007](../007-apk-update/spec.md) |

Keep client-only files out of the other APK, not merely disabled at runtime. Distinguish the Android ABI from the Windows executable architecture. Before removing a bundled component, trace its consumers in container creation and launch. If both clients demonstrably need it, record which role it serves in each before classifying it as shared.

Keep the current update destinations until a separate distribution change is agreed. Backend and website remain outside the Android module graph.
