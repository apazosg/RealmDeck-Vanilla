# RealmDeck Vanilla

RealmDeck Vanilla is an independent Android launcher for [OctoWoW](https://octowow.st).
It downloads the Windows World of Warcraft 1.12 client, sets up the game, and adds
controls designed for a touchscreen. No root access is required.

[Download latest release](https://github.com/apazosg/RealmDeck-Vanilla/releases/latest) ·
[Website](https://realmdeck.fyi) · [GitHub Issues](https://github.com/apazosg/RealmDeck-Vanilla/issues) ·
[Support on Ko-fi](https://ko-fi.com/realmdeck)

**In development: 0.5.0-beta.1** · `app.realmdeck.vanilla` · version code `271`

## Install and play

You'll need an ARM64 device running Android 10 or later, an OctoWoW account,
and about 10 GB of free space for the client in addition to the app. Use Wi-Fi
for the first download. Neither the APK nor this repository includes game files.

1. Download the APK from [GitHub Releases](https://github.com/apazosg/RealmDeck-Vanilla/releases/latest) or the website. The release includes a SHA-256 checksum.
2. Install the APK and open RealmDeck Vanilla.
3. Grant **All files access** when prompted so the launcher can manage the client folder.
4. Tap **DOWNLOAD**. A foreground service shows progress in a notification.
5. For automatic login, save your OctoWoW account and password in Settings.
   The launcher encrypts both using Android Keystore and waits for the game's
   login form before entering them.
6. Tap **PLAY**. The launcher prepares the container, configures the server,
   and installs the bundled add-ons.

The launcher uses OctoWoW's file manifest for downloads and repairs. It checks
file sizes and SHA-1 hashes and can resume partial files with HTTP Range requests.
The current manifest lists 176 files (10.25 GB).

For **app updates**, check Settings and install the new APK over the existing app.
The updater checks the latest GitHub release and only offers `.apk` assets with
`vanilla` in the filename.

## Touch controls

- **Movement and camera:** steer with the floating joystick and drag to look
  around. Adjust camera sensitivity and distance in Settings.
- **Actions:** drag spells and items onto a paged radial wheel. Cooldowns appear
  on the slots, so you can see what's ready without opening another panel.
- **Layout:** move and resize the wheel, joystick, jump, settings, chat, minimap,
  cast bar, and auxiliary controls. Each character keeps its own layout.
- **Inventory:** long-press a bag item to use it. Bags, loot, and the spellbook
  have larger touch targets. The XP bar at the top also shows rested status.
- **Shortcuts:** tap the settings gear to open a grouped menu at the top of the
  screen: **Personaje** (bags, character, spells, talents), **Mundo** (map,
  quests, social) and **Ajustes** (menu, edit mode, AutoLoot, AutoSell,
  AutoRepair). Every button has a label, and **Talentos** opens the talent panel.
- **Automation:** toggle AutoLoot, AutoSell for grey items, and AutoRepair at
  merchants who offer repairs.

### Class controls in 0.4.1

| Class | Auxiliary controls |
| --- | --- |
| Druid | Switch forms around a central emblem showing the active form or a neutral claw. |
| Hunter or warlock | Up to ten pet actions fit evenly around the live portrait, skipping empty slots and showing autocast indicators and cooldowns. |
| Shaman | Open the grouped picker beside the compact totem wheel by tapping its emblem. Assign totems to six slots by dragging or with two taps. Each slot casts the highest rank learned. |

### Add-ons and chat

Questie-Octo comes bundled and enabled by default. Install other add-ons from
the OctoWoW catalog or a local ZIP, then update, enable, disable, or uninstall
them in the launcher. Launch preparation includes ClassicAPI and AIO compatibility
for OctoWoW add-ons.

The touch chat overlay has a channel picker and whisper autocomplete. Suggestions
come from recent whispers, your target, online friends, and nearby players.
Turn off **Chat** in Settings if you prefer the game's chat interface.

## Graphics and devices

In 0.5.0-beta.1, open **Settings → Game → Graphics → HD graphics (OctoWoW)**
for optional textures. Choose **Standard** (~10 GB) or **Ultra HD** (~11.6 GB),
then **Download** and **Apply**. The launcher checks free space, downloads from
[the official sources](https://pub-a854abaa40ad406a86b1fc6390dd259c.r2.dev/index.html)
and verifies each file. No packs ship in the APK. After cancellation or a network
failure, use **Download** again to resume.

**Check** compares the selected set with the live files in `Data` and reports
missing, damaged or extra patches. **Off** restores the original files and keeps
the downloads. **Remove** restores originals and deletes managed downloads.
Changes take effect on the next launch, independently of the GPU driver.

Choose a quality preset, fit 720p or 1080p to your display, or use a fixed
1280 × 720 resolution. Render scale ranges from 33% to 200% and affects the
size of the game UI as well as the world.

Start with **Automatic** in the GPU driver selector. You can also pick a driver
manually in Settings. These are the automatic choices, with device exceptions first:

| Device or GPU | Default driver |
| --- | --- |
| Google Pixel devices or PowerVR GPUs | System Vulkan |
| Galaxy S21 Ultra (SM-G998B) | PanVK JimVulkan 1.7.0 (r11) |
| Other Mali devices | PanVK Zenith 27.0.0 |
| Adreno 800–849 (including Snapdragon 8 Elite) | Turnip V32 |
| Other Adreno GPUs, including 710, 720, 722, 732, 740, 750, and 850–899 | System Vulkan |

Automatic follows the table. On Mali, you can also select System Vulkan, Zenith 27.0.0 or JimVulkan 1.7.0 (r11). Saved Zenith 26.3.1 and beta.17 selections now use Zenith 27.0.0. Saved JimVulkan 1.5.0 and 1.6.0 selections use 1.7.0.

Adreno users can manually select System Vulkan, Turnip · V32 RP6sched or Turnip v27.0.0 (Banners-AIO r2 for all Adreno GPUs).

To measure performance without the launcher's cap, turn off **60 FPS limit** in Vanilla Settings before starting the game.

**Mali is the primary and most-tested graphics path.** Day-to-day testing uses
a POCO X8 Pro Max (Mali) and a Pixel 10a. Users have also reported running the
game on Pixel Fold, Pixel 10 Pro, Pixel 9a (intermittently), and Galaxy S21 Ultra.
These reports don't guarantee compatibility across devices or firmware versions.

## Troubleshooting

| Symptom | What to try |
| --- | --- |
| PLAY returns to the launcher | Try another GPU driver in Settings and launch again. |
| The download was interrupted | Tap DOWNLOAD again. If the server ignores the range request, the affected file restarts. |
| The launcher can't write to the client folder | Check Android's All files access permission and available storage. |
| An expected app update isn't showing | Compare your version with the latest GitHub release and check for updates in Settings. |

Use the launcher's bug or suggestion button to open a prefilled GitHub issue.
Include your device model, selected GPU driver, and the steps that reproduce the problem.

**Diagnostics:** Builds configured with Sentry send error reports, anonymous
session data, sampled performance traces, and launch, graphics, and download
diagnostics. Reports redact credentials and private paths. They don't include
screenshots or view hierarchies.

## Build from source

The Kotlin and Jetpack Compose launcher runs the Windows client through
Wine/Proton and DXVK in a preconfigured container. `app/` contains the shared
Android sources, `realmdeck-core/` provides the Lua touch add-on, textures, and
HUD decoding, and `realmdeck-vanilla/` is the OctoWoW application module.

### Prerequisites

- JDK 17+, Android SDK platform 36, build-tools, and platform-tools. Set `ANDROID_HOME`.
- Android NDK 27.3.13750724 for the app. Install NDK 24.0.8215888 alongside it
  on Linux x86_64 to reproduce the pinned no-OpenGL control.
- Python 3.10+, `curl`, and `unzip`. Building DXVK locally also requires Meson,
  Ninja, glslang, and LLVM-MinGW 20261104 (`LLVM_MINGW_DIR`).

From the repository root, prepare the runtime and build the debug APK:

```sh
tools/fetch_mali_components.sh
./gradlew :realmdeck-vanilla:assembleModernDebug
```

The preparation script calls `tools/fetch_components.sh` for the common runtime
before staging the Mali components. To reuse local archives, pass their directory
as the first argument to `tools/fetch_mali_components.sh`.

Run the unit tests separately:

```sh
./gradlew :realmdeck-vanilla:testModernDebugUnitTest
```

Release signing uses `app/keystores/keystore.properties` and falls back to the
debug key when the file is absent. `SENTRY_AUTH_TOKEN` is optional and enables
R8 mapping uploads.

### Technical documentation

- [Vanilla feature specification](specs/012-realmdeck-vanilla/spec.md)
- [Architecture](docs/architecture/overview.md) and [domain overview](docs/domain/overview.md)
- [Development setup](docs/development/getting-started.md) and [deployment](docs/development/deployment.md)

## License and credits

RealmDeck Vanilla is licensed under [GPL-3.0](LICENSE). It builds on GameNative
(GPL-3.0), which draws on Pluvia, Winlator, and the Bionic Vulkan wrapper.
See [third-party notices](THIRD_PARTY_NOTICES) for component credits and licenses.

The runtime includes DroidDeck Proton 11 ARM64EC, upstream DXVK 3.2 for ARM64,
DXVK 2.7.1 GPLAsync x32 for the client's Direct3D 9 calls, and Mesa PanVK and
Turnip builds. Thanks to the Questie-Octo contributors for the bundled quest add-on.

World of Warcraft trademarks and artwork belong to Blizzard Entertainment.
The launcher downloads the client from files hosted by the server operator.
RealmDeck Vanilla is unofficial and is not affiliated with or endorsed by
Blizzard Entertainment or OctoWoW. Respect their terms and use your own account.
