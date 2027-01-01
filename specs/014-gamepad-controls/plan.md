# 014 — Physical gamepad controls for Vanilla 1.12

**Plan only · 2027-01-01.** Extend [input controls](../004-input-controls/spec.md) and [Vanilla](../012-realmdeck-vanilla/spec.md) within the [shared modules](../013-realmdeck-monorepo/design.md). Findings below are static inspection, not device verification. All proposed behavior and tests are pending.

## Decision

Port RealmDeckInput's session switch into the installed RealmDeckVanilla addon. Keep both presentations loaded and show **one** at a time, without `/reload`. Reuse the touch action resolver and icons for a non-clickable pad legend. Android owns the physical device and translates it to X11 keyboard and mouse input. Vanilla Lua owns bindings and presentation, never polls a controller. Neither a virtual Xbox device in Wine nor a modern WoW CVar makes 1.12 understand a pad.

### Addons investigated

Local reference: `realmdeck-forever` at `f62c584`, `realmdeck-go/assets/wow/addons/`. The packaged tree has RealmDeckInput and RealmDeckController; `realmdeck-go/legacy-touch/` is historical. The local checkout search found no better standalone Vanilla controller base.

| Forever source (Interface 16001) | Reuse and limits |
| --- | --- |
| `RealmDeckInput/Settings.lua`, `Core.lua` | The app generates settings with a heartbeat. Core checks app presence, migrates preferences into `ForeverGoDB` / `ForeverGoCharDB`, remembers character mode and loads touch or controller separately to avoid taint. Port the session value, not the database, modern addon loader or reload requirement. Keep `RealmDeckTouchLayout` intact. |
| `Control.lua`, `Bindings.lua` | Explicit touch/pad/desktop commands, resync, camera and interface style. Pad turns the touch session **off**. Touch overrides for interact and autorun are removed in pad mode; this is not an ABXY keymap. Port explicit commands, not override APIs, `INTERACTTARGET`, `C_CVar` or `InputDeviceInterfaceStyle`. |
| `Beacon.lua`, `Haptics.lua` | The optical status strip (31 cells, 25 payload bits) reports UI hover, cursor payload, session, native pad state, reload and rate-limited touch press/error feedback. It does not move the cursor. Replace `GetMouseFoci`, `GetCursorInfo`, `InputUtil` and `C_GamePad` assumptions with Vanilla HUD status and X11 pointer control. No vibration dependency for beta. |
| `Options.lua`, `Art/`, `RealmDeckController/Controller.lua` | Option rows and tab artwork are not button prompts. Controller is load-on-demand, depends on Input and leaves native gamepad UI alone. Its own edit mode moves only the app voice button (`MIC`), stamps `ForeverGoDB.keys` and requests reload, without moving Blizzard frames. Keep that separation; no MIC editor or modern `C_EditMode` port for Vanilla. |

Upstream README and manifest checks (not installed or played):

- [ShaguController](https://github.com/shagu/ShaguController) — `11200`, Steam Deck WASD/mouse layout, split bars and glyphs. Closest small Vanilla reference for prompts, but it changes game bindings and expects external translation. Reuse the layout idea, not its global remapping.
- [ConsoleExperienceClassic](https://github.com/pepordev/ConsoleExperienceClassic) — `11200`, explicitly targets 1.12.1/Turtle; recommends Steam Input. Useful reference for cursor navigation and layered bars. Early alpha, with its own UI, keyboard and menus that duplicate RealmDeck. Turtle support does not prove OctoWoW compatibility.
- [ConsolePort](https://github.com/seblindfors/ConsolePort) — current TOC includes `16001` and Classic `11509`, not `11200`. Uses native gamepad support; modern Classic GamePad APIs are not original Vanilla APIs. No verified drop-in 1.12 port found. Borrow interaction conventions only. No external addon or desktop mapper required by this plan.

## Existing integration points (Vanilla `614dcdf`)

- `app/.../wow/WowLaunchPreparation.kt`: `installRealmDeckBridgeAddon` copies Forever addons and writes `RealmDeckInputSettings.session = { v = 'pad'/'touch', at = launchEpoch }` from `hasPhysicalGamepad`. `GamePadEnable` and `InputDeviceInterfaceStyle` belong to other client configuration paths. Vanilla instead calls `ensureVanillaConfig` and `installRealmDeckVanillaAddon`, generating a `11200` TOC and copying `AssistantChatWorldBindings.xml` as `Bindings.xml`. Extend that install, do not install the 16001 TOCs or overwrite the assistant snapshot (`CTRL-F10`).
- `MainActivity.dispatchKeyEvent` / `dispatchGenericMotionEvent` → Android events → `XServerScreen.kt` key and motion handlers (1551–1713). Respect `ControllerNavigation`, `ControllerModalInput` and Compose overlays first, including B to dismiss. Non-P1 assigned slots can bypass mapping to `WinHandler`; P1/unassigned normally tries `PhysicalControllerHandler`, `InputControlsView`, then Wine fallback. The physical handler works independently of the initially invisible overlay (2680–2745).
- `com/winlator/inputcontrols/ExternalController.isGameController` and `ControllerManager` reject virtual devices and classify gamepad keys or joystick X/Y. Activity and session already listen for device changes; manager settles assignments after 300 ms. Reconcile from its detected list, not two independent toggles. Reuse `onInputDeviceRemoved` cleanup.
- `app/src/main/assets/inputcontrols/profiles/controls-{0..5}.icp`: Physical Controller Default (0) uses `GAMEPAD_*`, then RTS, 12-button template, Virtual Gamepad, FPS and Hybrid. None defines the Vanilla contract. `PhysicalControllerHandler` routes virtual `GamepadState` to `WinHandler`, but keyboard bindings use `binding.inject`, pointer buttons use `injectPointerButtonPress/Release`, and cursor motion goes to XServer. Use the latter paths with a Vanilla session mapping; leave stored profiles and other containers alone.

## Session and hotplug contract

1. In `RealmDeckVanillaScreen.kt`, expose **Gamepad** in `WowLauncherSettingsContent` even when disconnected. Use shared `WowChoice` for **Auto** (default: eligible device present), **Force** (pad even without detection), **Off** (always touch, no Vanilla translation) and layout (Xbox ABXY / PlayStation symbols, same physical positions). Reuse the `WowCameraSensitivityControl` slider style, 25–200%, default 100%, separate pad sensitivity. Store in `vanilla` preferences, apply at next launch like existing controls. Force keeps the session drawer accessible for exit. Reuse shared composables, colors, dimensions and overlay treatment; no custom picker.
2. Resolve policy before launch and write the initial session and layout into the generated Vanilla Lua bootstrap before `TouchHUD.lua`. Use the same resolver on world entry, resume and add/change/remove. Prefer P1, otherwise the first eligible device; keep one owner until removal. Transfer to a remaining pad without flashing touch. Auto returns to touch on last removal. Force retains the legend but releases all input. Ignore duplicate notifications.
3. Keep `vanillaHud.enabled` as **world presence**, not touch visibility. `XServerScreen` currently ORs `classicTouchActive` into `mobileTouchActive` and uses it for login. Separate the login predicate from control activation so pad mode never restarts auto-login. Do not copy Forever's punctuation/reload shortcuts blindly.
4. For live changes add idempotent `PAD_ON` and `TOUCH_ON` commands to the existing Vanilla bindings XML. Prototype unused nonprinting chords (e.g. Ctrl+Shift+F11/F12) via `SetBinding` at world entry, using the existing assistant pattern. Check conflicts first; reserve an alternate tested free pair if needed, coordinated with Android through the HUD. Do not save bindings, clear unrelated keys or send chat commands. SavedVariables are persisted across reload/logout, **not** live IPC.
5. Lua applies the mode and acknowledges it via `realmdeck-core/src/main/assets/touch/TouchHUD.lua`: publish cell 15, include it in dirty checks and even parity (64). `MobileHudDecoder.mobileValues` already reads `flag(15)` into `MobileContext.pad`. Preserve D3, profile 4 and valid jump/stick/settings geometry even when hidden, or decoding fails. Keep the optical frame alive. Reconcile desired vs acknowledged state after `/reload` or zoning; retry a lost command on a fresh valid HUD, never every frame. Defer shortcuts during login, IME or modal capture. If switching fails, retain the last confirmed presentation, stop stale input and allow touch recovery via the session drawer. Prove this round trip first.
6. On handoff, focus loss, modal entry, device loss or disposal, release owned keys/buttons, stop camera ticks and cancel active touch gestures. Resume from neutral. Only route gameplay from the owner while pad is confirmed; consume translated events before generic fallback. Never inject both Wine gamepad and X11 for one action.

## Presentation and gameplay

Gate Android joystick, jump, settings hit regions, wheel gestures and touch camera on confirmed touch mode. In `Touch.lua` exit editing, cancel drag previews, close shortcuts and hide/disable action wheel, paging, target buttons, settings and edit proxies. In `RealmDeckAux.lua` close the picker and suppress pet, form and totem controls including subsequent event-driven `Show()` calls. Preserve chat, quests, minimap, bags and the optical HUD. On return recompute visibility, cooldowns and AUX from live state and the character layout, not a blanket `Show()`.

For pad, draw four action icons in a face-button diamond with glyphs, cooldowns and the current bank, plus a compact legend for jump, target, cursor and menu. Reuse `Round.lua` and `Touch.lua`'s `actionSlot` logic (page and bonus forms); use the same resolved slot for display and activation. Keep the existing hidden `MainMenuBar` policy. Update on action/page/form events, not a second per-frame action scan.

| Physical input | Proposed beta translation and result |
| --- | --- |
| Left stick | W/S forward/back, Q/E strafe with diagonals; independent press/release thresholds (start 0.30/0.20). Digital movement, not analog speed. |
| Right stick / R3 | Relative X11 pointer deltas with RMB held only during camera movement. R3 toggles free cursor, releasing RMB first. Scale by elapsed time and sensitivity; stop at neutral. |
| A/B/X/Y (cross/circle/square/triangle) | Slots 1–4; LT bank 5–8, RT bank 9–12. Android selects the bank (RT wins ties), emits one slot command per press; triggers alone never cast. Signal bank changes to Lua for the legend. In cursor mode A/B are left/right click; R3 returns to gameplay. |
| LB / RB | Jump (Space) / next enemy (Tab). D-pad left selects previous enemy (Shift+Tab). |
| L3 | Interact by right-click at the pointer; release camera capture first. Use free cursor to aim at NPCs, loot and objects. Not a guaranteed nearest-target interact. |
| D-pad up / right / down | Map (M), bags (B), chat (Enter plus existing `VanillaChat` IME path). Suspend gameplay while typing. |
| Start / Back (Select) | Escape/game menu / RealmDeck session drawer. Distinguish controller Select from Android system Back. |

Treat listed keys as default WoW bindings. For slots, prefer dedicated temporary `Bindings.xml` actions calling the existing Vanilla `UseAction` path on key-down with a tested free function-key chord per slot; use distinct bank commands for base/LT/RT. Keep layer selection local to Android, not a held OS modifier. Pin releases to the original output even if a trigger changes. Validate free chords and modifier ordering through Wine; never persist over custom binds. Full support should resolve alternate user movement/menu keys and expose any unresolved conflict instead of silently firing a different action.

## Delivery order and proposed commits

1. **Compatibility spike** — `test(vanilla): cover pad session signaling and HUD parity`. Extend `VanillaAddonInstallTest` and `MobileHudDecoderTest` with load order, snapshot preservation, pad on/off and corrupt parity. On 1.12 prove nonprinting key-down/up, mode acknowledgement, one action slot and relative RMB camera through X11 before expanding the map.
2. **Beta** — `feat(vanilla): port RealmDeckInput mode switching and pad legend`. Add Vanilla bindings and bootstrap, reversible touch/AUX suppression and banked legend. Keep shared touch changes conditional on the Vanilla mode contract.
3. **Beta** — `feat(input): map physical controllers to Vanilla keyboard and mouse`. Integrate policy, device ownership, hotplug, cursor and the table above. Extend `PhysicalControllerHandlerTest` for hysteresis, layer releases and disconnect. `feat(vanilla): expose gamepad mode layout and sensitivity` completes beta settings. Beta requires both launch paths and live round trips with no double input.
4. **Full** — `feat(vanilla): support custom bindings and controller auxiliary actions`. Add pad navigation for pet/form/totem actions using existing AUX indices, custom key resolution and device-specific axis normalization based on beta traces. Evaluate optional press/error feedback through Android vibration only where supported, not by importing Forever Beacon. Verify shared behavior separately on Forever.

## Risks and manual acceptance (pending)

| Exercise | Required observation |
| --- | --- |
| Auto cold start with and without USB/Bluetooth; Force without a device; Off while connected | Correct single presentation, drawer reachable, no spurious login input. Layout and sensitivity survive relaunch. |
| Connect during touch drag/edit, then disconnect holding diagonal, trigger and camera; reconnect twice; remove P1 with P2 present | No stuck WASD, modifiers or RMB, duplicate action or invisible hit target. Last removal restores saved wheel and AUX; remaining pad takes over. |
| Zone, reload UI, background/disconnect/resume, open chat and dismiss a modal with B | HUD resyncs without login retry, stray text or spell. Check Vanilla edit-box focus explicitly: current TouchHUD typing detection is Forever-only. |
| Test all slots, trigger overlap, paging, druid forms, pet and shaman picker, in and out of combat | Legend matches executed slot. No Lua errors, taint or dependence on modern secure templates. Touch actions and custom keys still work after return. |
| Aim, loot, open bags/map, turn continuously near screen edges at fitted and fixed resolutions | Check X11 grab, relative vs clamped Wine motion, scaling, accidental RMB clicks and parity/readback under render scaling. Compare frame time and idle CPU to touch; no idle stick loop. |
| USB Xbox-style and Bluetooth PlayStation-style pads; keyboard/mouse only | Check axis ranges, drift, hat vs D-pad keys, trigger key/axis duplicates, Android Back interception and driver reconnect IDs. No false activation or doubled WinHandler events. |

Record device, Android version, controller/transport, client build, renderer and observed result. The main open questions are chord delivery and focus under 1.12, plus camera capture under Wine; manifest compatibility alone resolves neither.
