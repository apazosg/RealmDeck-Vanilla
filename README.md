# Realmdeck

An independently developed Android launcher for WoW Forever, originally based on and inspired by [WoW Forever for Android](https://github.com/jaredgei/wow-forever-android), plus the separate RealmDeck Vanilla build for Vanilla 1.12 on OctoWoW. It supports official Battle.net play, Classic Forever and Forever Plus, with Mali/PanVK and Adreno/Turnip graphics profiles.

The **Windows ARM64** client runs through DroidDeck Proton 11 ARM64EC (`proton-11.0-14.1-arm64ec`) and an experimental Windows ARM64 build of DXVK 3.2 (`3.2-upstream-arm64-1011dd9`). Mali uses a pinned private PanVK 26.3.1 driver through Wine's Vulkan wrapper, not Turnip or a system-driver replacement. Adreno keeps the upstream Turnip profiles. No root is required.

**Experimental port:** An earlier Realmdeck prototype reached login and in-game on POCO xaga / Mali-G610 / Android 14 with an earlier Classic Forever client. In a separate earlier device trial, this fork reached character selection and entered Ironforge with the then-selected Proton runtime and DXVK upstream ARM64. Neither result establishes support for every Mali GPU, stable gameplay, sustained FPS, audio, or controls. See [MALI_PORT.md](MALI_PORT.md).

The app is named **Realmdeck** and keeps package `app.wowforever.mali`. App update checks use the public [Realmdeck releases](https://github.com/apazosg/Realmdeck-Android/releases), not upstream Snapdragon APKs. Public versioning starts at **0.0.1**; see the [release numbering and notes format](https://github.com/apazosg/Realmdeck-Android/blob/main/docs/releases.md). The latest published release is [0.1.0](https://github.com/apazosg/Realmdeck-Android/releases/tag/v0.1.0), featuring Realmdeck Go touch controls, frame generation and voice-to-text chat. Public repository documentation, the repository description, and all release notes must be written in **English**. Always present the complete release notes to the user and obtain their explicit approval before publishing them or changing published notes. Game files and credentials are not migrated automatically.

**Public website:** [realmdeck.fyi](https://realmdeck.fyi), with the APK downloads, public README and [Ko-fi support](https://ko-fi.com/realmdeck). Its source is [`services/backend/public/index.html`](services/backend/public/index.html), published as the separate static Vercel project `realmdeck-website`, not as a backend deployment. See [website scope](specs/009-public-website/spec.md) and [deployment evidence](docs/development/deployment.md#web-pública).

**RealmDeck Vanilla (OctoWoW):** a separate Android build (`app.realmdeck.vanilla`) for Vanilla 1.12 on OctoWoW, distributed through [RealmDeck-Vanilla releases](https://github.com/apazosg/RealmDeck-Vanilla/releases). It downloads the OctoWoW client, bundles Questie-Octo and the touch-first RealmDeckVanilla addon, integrates the OctoWoW addon catalog and touch chat, and uses ClassicAPI. Latest release: [RealmDeck Vanilla 0.1.0](https://github.com/apazosg/RealmDeck-Vanilla/releases/tag/v0.1.0). See [spec 012](specs/012-realmdeck-vanilla/spec.md).

Technical documentation: [architecture](docs/architecture/overview.md), [domain](docs/domain/overview.md), [development setup](docs/development/getting-started.md), [compatibility evidence](docs/domain/compatibility-evidence.md) and [specification catalog](specs/README.md).

> Unofficial community project. Not affiliated with or endorsed by Blizzard Entertainment. Official play requires your own Battle.net account with WoW Forever access. The optional private-server mode requires a separate account for that server. This repo and its releases contain **no** Blizzard game files.

---

## Supported devices

The Mali candidate targets the **kbase/CSF** stack exercised on Mali-G610, not arbitrary Mali/Valhall/Bifrost devices. Kernel UAPI and Android compatibility matter; an unsupported kernel may fail even when the GPU is detected as Mali. No device is yet qualified for this fork.

### Upstream Adreno results (not re-tested in this fork)

| Device | Status |
| :--- | :--- |
| AYN Thor (Snapdragon 8 Gen 2 / Adreno 740) | Tested, reaches the game world with controller support |
| Retroid Pocket 6 (Snapdragon 8 Gen 2 / Adreno 740) | Tested by the original community setup |
| AYN Odin 2 / Mini (Snapdragon 8 Gen 2) | Expected to work |
| OnePlus 15r (Snapdragon 8 Gen 5 / Adreno 829) | Tested in-world by Nathangarl |
| AYN Odin Portal (Snapdragon 8 Elite / Adreno 830) | Supported via bundled Turnip v32 driver |
| RedMagic 11 Pro (Snapdragon 8 Elite / Adreno 840) | Tested in-world by arusiasotto |
| Poco F7 (Snapdragon 8s Gen 4 / Adreno 825) | Tested by gusebus |
| Samsung Galaxy S23/S24/S25 / Z Fold series | Supported (with automatic Samsung UBWC optimization) |

Requirements:

- Mali with a compatible kbase/CSF kernel (experimental), or upstream Snapdragon 8 series / Adreno 7xx or 8xx.
- Android 10 or newer for upstream Adreno; the RealmDeck Mali control ran on Android 14, while the PanVK producer declares API 35. Earlier Android versions are not qualified for Mali.
- About **60 GB** free for the game data (internal storage or SD card), plus about 4 GB of internal storage for the app and its Windows environment.
- Wi-Fi. A computer is optional: it only speeds up the first install by copying the game data over instead of streaming it.

---

## Installation

### 1. Install the app

Download [Realmdeck 0.1.0](https://github.com/apazosg/Realmdeck-Android/releases/download/v0.1.0/Realmdeck-Android-0.1.0.apk) (**about 177 MiB**), visit [realmdeck.fyi](https://realmdeck.fyi), or build this fork using the instructions below. Realmdeck Go is a GPLv3 fork of [ForeverGo by racha](https://github.com/racha/ForeverGo). Upstream APKs do **not** include this Mali port. The package name is `app.wowforever.mali`, installable alongside upstream, GameNative, and Winlator.

### 2. Install the game

Open **Realmdeck** and grant **All files access** when asked; the app needs it to read and write the game folder. The launcher then shows **Install World of Warcraft** with the install location, which defaults to `/storage/emulated/0/WoW Forever/`. Tap **Change Install Location** to use another folder, such as one on an SD card (picking a folder that isn't empty, like the card's root, installs into a new `WoW Forever` folder inside it), then tap **Download & Install**.

The app downloads the Windows ARM64 client and the CASC archive indexes (about 250 MB) from Blizzard's CDN, checking every hash. The rest of the game data isn't downloaded up front: the game client streams it from Blizzard's CDN as you play and keeps it on disk. Expect longer loading screens the first time you visit a zone. The data grows to about 50 GB once you've been everywhere.

#### Optional: copy the game from a computer instead

If you have WoW Forever installed through Battle.net on a Mac or PC, copying its data skips the streaming. Copy two things from the install root (on a Mac that's `/Applications/World of Warcraft/`) into a `WoW Forever` folder at the root of internal storage or an SD card, where the launcher finds it automatically. Any other folder works too: tap **Locate Existing Files** and pick it.

```
WoW Forever/
├── .build.info                   <- from the install root
└── Data/                         <- the whole Data folder
```

- `Data/` is the same on every platform, so a Mac, Windows, or ARM install all work.
- `.build.info` is a hidden file. Copy it too. Without it the game fails with *"CAS system was unable to initialize"*.
- You don't need `Wow-ARM64.exe`. Mac and x86 installs don't ship it, so the app downloads the matching Windows ARM64 client from Blizzard's CDN when you press Play, and checks its hashes.
- **Change Location** switches folders later.

Ways to get the files onto the device:

- **SD Card:** Insert the microSD card into your computer and copy the files over (make sure your file manager shows hidden files so `.build.info` is included).
- **USB File Transfer:** Connect your device to your computer via USB (in File Transfer / MTP mode) and copy the files directly to internal storage (default: `/storage/emulated/0/WoW Forever/`).
- **ADB Script:** If you have ADB installed and this repo checked out, you can use the sync script to copy initial files easily over USB:

```bash
WOW_SRC="/Applications/World of Warcraft" tools/sync_wow_to_device.sh
```

#### Upgrading from the WoW Forever beta

Blizzard replaced the beta (`wow_classic_beta`, in `_classic_beta_/`) with the full release (`wowf`, in `_forever_/`). Both use the same game archives, so there's nothing to copy again. When the launcher finds a beta install it shows **WoW Forever Has Launched**. Tap **Upgrade Now** and the app:

- downloads the full-release ARM64 client (about 100 MB) into `_forever_/`
- adds a `wowf` entry to `.build.info`
- carries over your settings from `_classic_beta_/WTF/Config.wtf`

Your existing `Data/` folder is reused. The `_classic_beta_/` folder can be deleted afterwards.

### 3. Play

Choose official Battle.net, Classic Forever, or Forever Plus in the launcher. Each server uses its own saved credentials; they are not copied between servers. Once the selected server's credentials and game files are configured, the app automatically launches the game. If credentials are not yet configured, the launcher stops at the setup screen so you can enter them before playing. The first launch downloads the ARM64 game client and installs the Windows environment, which takes a few minutes and needs an internet connection.

When Forever Plus is selected, its player count is shown below **Play** alongside the selected server.

- **Setup screen:** to access folder settings, forget credentials, check environment status, or view updates, hold **Start + Select + L2 + R2** (or tap the back button) during the loading splash to cancel boot and return to the setup screen.
- The app creates a basic `WTF/Config.wtf` on first run and always sets `gxApi "D3D11"`, the renderer that works with DXVK.
- **Region:** tap **Region** on the setup screen to choose Americas, Europe, Korea or Taiwan. The game logs straight into that region without showing its region picker. New installs default to a guess based on the phone's country.
- **Resolution:** tap **Resolution** on the setup screen to choose 720p or 1080p. Mali and Adreno 8xx default to 720p; Adreno 740 defaults to 1080p. The game's resolution is set from this on every launch and reshaped to fit non-16:9 screens.

#### Private servers: Classic Forever and Forever Plus

The setup screen offers official Battle.net (the default), Classic Forever, and
Forever Plus. Select **Classic Forever** before Play to use `auth.gpon.com.co` with a separate
`WTF/ClassicForever.wtf`. Process discovery and memory scanning start when the
launcher visually detects the general login screen, including while Connecting
or an error dialog is shown. Patching does not depend on sending credentials,
pressing Enter, `Connection.log` or a Glue event. The official
`Config.wtf` is not redirected to the private server. No executable on disk or
Android system component is patched, and root is not required.

**Experimental:** The earlier Realmdeck prototype's reference contract covers earlier beta clients,
not the current full-release `1.60.1.70862`. The patcher refuses unrecognized
memory layouts or incomplete scans. Even a successful patch does not establish
server-protocol compatibility or successful login. Selecting Classic Forever does not change
the client download channel or install an older client.
Earlier bounded tests validated and patched a compatible store in the 70862
process without establishing successful authentication or world entry. A later
user report confirms visual patching and automatic re-login from character
selection; see the [current evidence and limits](docs/domain/compatibility-evidence.md)
and the historical trials in [MALI_PORT.md](MALI_PORT.md).

The setup screen also shows the public Classic Forever status feed and the local
`wowf` build independently of Blizzard's version service. This is informational:
an announced build is not ARM64 or patch verification, and missing, stale or
unavailable status never blocks Play. Old data is labelled **LAST KNOWN** after
15 minutes; refresh it manually or return to the screen. The latest-client
updater remains available and does not select downloads from the feed.

Overlay diagnostics distinguish connection-event time, log-read time and native
operation duration. Unknown realm phases are not treated as failures; Glue or
autologin timing is not a measurement of the actual Login button press.

Classic Forever starts bounded process discovery and memory scanning automatically
on visual login detection, not at session startup. The search has a ten-minute monotonic budget which is
not extended by repeated clicks. Budgets are checked between operations and
before first apply; they do not interrupt an in-flight native call. The native
scanner and write policy are unchanged: memory inspection currently covers
anonymous private `rw-p` mappings, and writing requires a validated store and a
live, owned process. After patch verification, maintenance continues until
shutdown.

The login dialog works in each mode, with separate saved credentials for
Battle.net, Classic Forever, and Forever Plus. Credentials are never copied
between servers. Only enter private-server credentials while that private
server is selected; each is a separate trust destination, not Battle.net.

### Controls and signing in

- **Controller:** built-in handheld controllers work in-game. WoW's own gamepad mode handles the mapping.
- **In-game menu:** press Back (the button or the back swipe gesture) to open the sidebar. It has **Keyboard**, on-screen controls, performance overlay and **Exit**.
- **Keyboard:** the sidebar's **Keyboard** opens the Android keyboard. On dual-screen devices like the Thor it appears on the bottom screen. Symbols like `@` work, and so does pasting.
- **Saved credentials:** configure credentials for the selected server directly on the launcher setup screen (**Configure Login** / **Update Login**). Passwords are encrypted on-device via Android Keystore; the account name is stored in private app preferences. Official, Classic Forever, and Forever Plus modes stage a temporary plaintext `_forever_/login.txt` using their separate saved credentials. Staging occurs after client download/container preparation; its watcher removes the file after ten minutes or when `Logs/Hotfix.log` exceeds 50,000 bytes. An older watcher cannot remove a newer attempt's login. Use **Forget Saved Login** on the launcher setup screen to clear the selected server's credentials and remove the login file. Device reports do not establish universal private-server compatibility; see the [evidence and limits](docs/domain/compatibility-evidence.md).
  - **Classic Forever login and reconnection:** visual login detection triggers patch scanning independently of credential submission. The key-icon **Send login and scan** action retains its label but now only sends the saved account, Tab, password and Enter to the focused game window; use it for the initial saved-login submission. On subsequent returns to the login screen, including from character selection without entering the world, the launcher automatically replaces both fields and submits once per return. Automatic submission waits for a stable, focused credential form without a modal dialog; remaining on the same screen does not repeat it. No `PLAYER_ENTERING_WORLD` event or log file is required. Do not capture or share the screen while credentials are visible. Dispatch timing alone does not prove server acceptance; the user's successful patch/reconnection report and verification limits are recorded in [spec 003](specs/003-login-classic-forever/spec.md#seguimiento--parcheo-visual-y-reconexión-automática). The existing post-patch guided retry still requires a verified patch.
  - Authenticator codes still have to be entered by hand. The game keeps running when you switch apps, so you can grab a code from an authenticator app on the same device.

---

## Updating the game

WoW Forever v2.0 features a native in-app game updater connected directly to Blizzard's public edge CDNs. **You no longer need a computer or USB cables to keep your game updated.**

Whenever Blizzard patches the game:
1. **Live Version Check:** The launcher automatically checks the live version against Blizzard's public patch service on startup.
2. **Update Gate:** If an update is detected, auto-launch cancels and displays the update card with the remote build version, plus a secondary *Launch Anyway (Outdated)* override.
3. **One-Tap Update:** Tapping **UPDATE TO {version}** downloads the new ARM64 client binaries (`Wow-ARM64.exe` and companion DLLs), saves remote configs to `Data/config/`, syncs new CASC index archives to `Data/indices/`, and atomically updates `.build.info` on disk over Wi-Fi.
4. **Instant Boot:** Once the update completes, the launcher automatically transitions into booting World of Warcraft.
5. **In-Game Streaming:** The game engine's internal streaming client seamlessly streams any newly introduced assets from Blizzard's edge CDNs during gameplay.

*(Optional fallback: If you ever want to re-seed or mirror your full PC installation over USB, `tools/sync_wow_to_device.sh` is still available.)*

---

## Troubleshooting

| Symptom | Fix |
| :--- | :--- |
| *CAS system was unable to initialize: no active install info entries* | `.build.info` or `_forever_/.flavor.info` is missing on the device. |
| *No realms available* / no servers listed | The device client is out of date. Tap **Update** on the launcher setup screen, or restart the app with Wi-Fi enabled. |
| Keyboard doesn't appear | Force-stop Gboard (Settings → Apps → Gboard → Force stop) and open **Keyboard** again. It can get stuck on the second screen. |
| Returns to the launcher after "Launching Game…" | Check the files under `_forever_/Errors/` on the device. |
| Handheld frontend (e.g. Cocoon) shows the wrong icon | The frontend cached an old icon. Set it with the frontend's "Edit App Artwork", or reinstall the app. |

**RealmDeck Vanilla diagnostics:** Builds configured with Sentry send error reports, anonymous app sessions, and sampled performance traces. Graphics monitoring continues after the first WoW window update. `graphics_driver_error` reports a kbase queue-group progress timeout, `VK_ERROR_DEVICE_LOST`, or GPU hang/fault/reset once per signature per game. While the game is foregrounded and not suspended or exiting, a watchdog reports `graphics_stall` (15 seconds without updates after the first), `graphics_severe_degradation` (below 5 fps for 20 seconds), or `graphics_first_frame_timeout` (60 seconds with a mapped WoW window and no first update). `graphics_degraded_exit` only reports pending degradation not already reported. These are nonfatal reports; window updates are a proxy for frames, not proof of on-screen presentation.

Vanilla also reports `download_failed` once when a client install fails permanently, with download progress and a redacted error message, without attachments. Retries that recover and cancelled installs do not report a failure.

Startup failure and graphics reports include the device, effective guest graphics/runtime settings and, when available, SHA-256 fingerprints of extracted Vulkan driver files. Attachments include recent guest output and up to 24 KiB of filtered app-UID logcat (64 KiB combined); logs are not uploaded periodically. Credentials and private paths are redacted; screenshots and view hierarchies are not sent. RealmDeck Forever does not use this integration.

---

## Building from source

Requirements: JDK 17+, Android SDK (platform 36, build-tools and platform-tools), Python 3.10+, curl, unzip, and **NDK 24.0.8215888 on Linux x86_64** to reproduce the pinned no-OpenGL control. Set `ANDROID_HOME` to the SDK directory (or `ANDROID_NDK_HOME` to that NDK).

The optional private-server bridge also needs Rust/Cargo and the
`aarch64-linux-android` Rust target (`rustup target add aarch64-linux-android`).

This public repository contains `:realmdeck-core` and `:realmdeck-vanilla` and builds Vanilla alone. The private Forever companion lives in a separate `realmdeck-forever` repository that uses this checkout through a Gradle composite build.

```bash
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
./gradlew :realmdeck-vanilla:assembleModernDebug       # unminified debug build, faster to iterate on
```

Forever build, patcher and release commands are documented in the private companion repository.

Release builds are signed with `app/keystores/keystore.properties` when it exists (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). Otherwise they fall back to the debug key. Builds signed with different keys can't update each other, so switching between them means uninstalling first.

For the published 0.0.4 artifact, signing evidence and targeted asset regeneration after deleting runtime archives, see [Android release deployment](docs/development/deployment.md#apk-android). A cached asset merge can retain deleted archives; a successful incremental build alone does not establish the APK's contents.

`fetch_components.sh` downloads the Wine/Turnip runtime archives and builds DXVK from its pinned official upstream commit when absent, then checks `tools/components.sha256`. The DXVK recipe requires Meson, Ninja, glslang and LLVM-MinGW 20261104 (`LLVM_MINGW_DIR`). If you already have the archives, pass a folder instead: `tools/fetch_components.sh /path/to/components`.

`fetch_mali_components.sh` also verifies the PanVK 26.3.1 producer ZIP and stages a deterministic `panvk-mali.zip`. To reuse RealmDeck's local controls instead, run `python3 tools/stage_mali_components.py /path/to/libvulkan_panfrost.so /path/to/libGL.so.1` after fetching the upstream components. Both payloads must match the pinned hashes. Generated archives stay ignored; no game files are included.

The Forever patcher source, prebuilt JNI library and private-mode instructions are kept in the private companion repository. They are no longer part of this public checkout.

---

## Credits and how it works

This project packages other people's work into a single-purpose app. None of it would exist without:

- **[GameNative](https://github.com/utkarshdalal/GameNative)** by Utkarsh Dalal and contributors (GPL-3.0). The Android app, the Wine container management and the X server are all GameNative, based on v1.2.1. GameNative in turn builds on **[Pluvia](https://github.com/oxters168/Pluvia)**, **[Winlator](https://github.com/brunodev85/winlator)**, **[Winlator Cmod](https://github.com/coffincolors/winlator)** and the **[Bionic Vulkan wrapper](https://github.com/leegao/bionic-vulkan-wrapper)**.
- **The WoW Forever RP6 community bundle**, which first got the beta running on a Retroid Pocket 6 in GameNative and established the original runtime setup. The current runtime components include:
  - **DroidDeck Proton 11.0-14.1 ARM64EC** from [The412Banner/proton-wine](https://github.com/The412Banner/proton-wine/releases/tag/build-bionic-layers-20261124-v18). Earlier Proton/SDK 28 trials remain recorded in [MALI_PORT.md](MALI_PORT.md); those obsolete archives are not included in the corrected 0.0.4 APK.
  - **DXVK 3.2 Windows ARM64** built without source patches from [doitsujin/dxvk](https://github.com/doitsujin/dxvk/tree/1011dd97474a1c8c2608f3466429e4df45b36b7c), using `tools/build_dxvk_upstream.sh`. Earlier device trials with a different runtime pair reached character selection and Ironforge; they do not establish compatibility or sustained stability for the current pair. See [compatibility evidence](docs/domain/compatibility-evidence.md).
    - **Mesa Turnip (Adreno 740)** built from Mesa [`fe067b17d9`](https://github.com/mirror/mesa/tree/fe067b17d9) with a patch limiting barycentric waits to the current block, which fixes a shader scheduler assertion on Adreno 740.
  - **Mesa Turnip (Adreno 8xx / Snapdragon 8 Elite)** built by **[arusiasotto](https://github.com/arusiasotto/wow-forever-a840)** from **[whitebelyash/mesa-unified](https://github.com/whitebelyash/mesa-unified)** (`turnip/gen8` v32) with the barycentric scheduler fix and ICD exports.
- **[Wine](https://www.winehq.org/)**, **[Proton](https://github.com/ValveSoftware/Proton)**, **[DXVK](https://github.com/doitsujin/dxvk)**, **[Mesa](https://mesa3d.org/)**, **[FEX-Emu](https://github.com/FEX-Emu/FEX)**, **[box64](https://github.com/ptitSeb/box64)** and **[PulseAudio](https://www.freedesktop.org/wiki/Software/PulseAudio/)**.
- **Blizzard Entertainment** for World of Warcraft and its Windows ARM64 client. The app icon and splash art come from Blizzard's official [WoW Forever page](https://worldofwarcraft.blizzard.com/en-us/forever). Blizzard owns them and the World of Warcraft marks.

Full third-party license details are in [`THIRD_PARTY_NOTICES`](THIRD_PARTY_NOTICES).

### What this fork changes from GameNative

GameNative is a general game library with Steam, GOG, Epic, Amazon, EA and Rockstar stores, mod management, VR support and per-game container settings. This fork turns it into a launcher for one pre-configured container:

- **Standalone identity:** Realmdeck branding, package `app.wowforever.mali`, icons, banners and splash screen, installable next to upstream and GameNative.
- **Direct launch & instant boot:** the app opens to a WoW splash screen (`ui/screen/wow/WoWForeverScreen.kt`) and automatically boots straight into the game once configured. Holding **Start + Select + L2 + R2** or pressing Back on the loading screen cancels boot to return to the setup screen.
- **Pre-configured container:** bionic, DroidDeck Proton 11.0-14.1 ARM64EC, private PanVK on Mali or Turnip on Adreno through the Vulkan wrapper, DXVK 3.2 upstream ARM64 (`1011dd9`), WINEESYNC off, and `G:` mapped to `/storage/emulated/0/WoW Forever`.
- **Native ARM64 launch:** GameNative wraps every Windows program in `winhandler.exe`, an x86-64 helper that needs x86 emulation. ARM64 executables now launch directly, so the game never goes through FEX, and the working directory is set from the mapped drive.
- **Game file setup:** the launcher installs the client from Blizzard's CDN or upgrades a beta install in place, writes `_forever_/.flavor.info` and a basic `WTF/Config.wtf` if they're missing, forces `gxApi "D3D11"` (so a copied Mac config that says Metal can't break it), and refuses to start without `.build.info`.
- **Package-name fixes:** several paths were hard-coded to `app.gamenative`: the bionic library path rewrite (`WINEMU_HOST_PKG` / `HOST_PKG`), the gamepad shared-memory files, the DXVK state cache and the default drives. The controller path was the reason controllers didn't work.
- **Small robustness fixes:** non-numeric container IDs no longer crash the ID parser, and the bionic redirect library is copied in if it's missing.
- **Keyboard fixes:** GameNative's on-screen keyboard dropped shifted symbols (`@` came through as `2`), because it sent key codes without the character or the Shift key. The fix is in `Keyboard.java` and `IMEInputReceiver.kt`. The keyboard now always goes through the IME receiver, so it appears on the Thor's bottom screen.
- **Saved login:** official Battle.net, Classic Forever, and Forever Plus stage the client's native `login.txt` from separate saved credentials, as described above. Credentials are managed via Android Keystore (`ui/screen/wow/BattleNetSignIn.kt`), with configuration available directly from the launcher setup screen.
- **Native In-App Game Updater (v2.0):** Live version check against Blizzard patch services, direct-from-CDN ARM64 binary and manifest downloads, CASC index synchronization, and atomic `.build.info` updates on-device over Wi-Fi without any PC dependency.
- **Lean runtime & startup:** eliminated continuous background accelerometer polling during gameplay in favor of native OS window management, removed cold-boot bitmap allocations, guarded background performance metric collection loops, and switched DNS to native platform resolution.
- **Removed:** every store backend (Steam and JavaSteam, GOG, Epic, Amazon, EA, Rockstar), library, login, settings, custom game scanner, and downloads screens, ExoPlayer and browser dependencies, `DownloadService`, `ContainerMigrator`, Nexus mod management, the Meta Quest/XR build, PostHog analytics, Play Integrity, the Room database, the notification prompt, extra bundled Box64/FEX/DXVK versions and the legacy (Android 9) build. That's roughly 135k lines of code and about half the APK size. The app APK updater remains active: it checks GitHub releases, downloads an APK and opens Android's installer; it is separate from the game-file updater above.
- **Tooling:** `tools/download_wow_arm64.py` fetches the ARM64 client from Blizzard's CDN, `tools/sync_wow_to_device.sh` handles updates, and `tools/fetch_components.sh` downloads the runtime archives.

## License

GPL-3.0, the same as GameNative. See [`LICENSE`](LICENSE). The bundled runtime components carry their own licenses (LGPL, MIT and others). See `THIRD_PARTY_NOTICES` and the notices inside each component archive.
