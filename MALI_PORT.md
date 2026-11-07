# RealmDeck Mali graphics port

## Scope

Port the functional RealmDeck graphics route, not its downloader, launcher UI,
server-identity/memory patching, or diagnostic activities:

- Native Windows ARM64 / Proton 11 ARM64EC / DXVK D3D11.
- Private PanVK loaded through the existing Wine Vulkan wrapper / Adrenotools
  environment. Never replace the Android system driver or use Turnip on Mali.
- AHB resources; wrapper BC emulation disabled (`software` / `none`, cache `0`).
- No-OpenGL control first on the subprocess library path and builtin
  `d3dcompiler_47=b`, as in RealmDeck's functional launcher.
- Preserve upstream Adreno profiles and use an independent Android package and
  fork-specific app update feed.

Source reference: `scripts/arm64-prototype/app/overlay/ForeverFunctionalPoc.kt`
and `ForeverRuntimeSetup.kt` in `apazosg/realmdeck-android`. Existing local
RealmDeck worktrees are reference inputs only and are not modified.

## Reproducible inputs

`tools/fetch_mali_components.sh` uses the original upstream runtime checksums
and the following controls. Runtime archives fetched from upstream were compared
against the local RealmDeck inputs and are byte-identical:

| Input | SHA-256 |
| --- | --- |
| Proton `proton-11.0-90624-arm64ec.wcp` | `137807f4145b1b440075f83b2b1b3501d19c4eb618784b1a28418652cae3db03` |
| DXVK `dxvk-2.4.1-wow-aarch64-test.wcp` | `f660b5c6422b3f93cec65664f309718942e58581b5b96fa2902d55d63ce1db8a` |
| PanVK beta17 producer ZIP | `5ade77270e5c51daa26979c98e31abcc30be9c70cdc79589576b5fcedc28d632` |
| `libvulkan_panfrost.so` (31,142,504 bytes) | `5d9fdb881a66ddcd62dc06d3f6d9fe9c89b6740aaa94e3d7181d1dabab8284f9` |
| No-OpenGL `libGL.so.1` (1,944 bytes) | `36e36a7d3f1c6fffcaebe4c8ad3602fd72c974489bee469215fb9ed88c18124b` |

PanVK producer: [zenithblue-oss/panvk-kbase-android](https://github.com/zenithblue-oss/panvk-kbase-android),
release `g615-v11-csf-v0.1.0-beta.17`, asset
`PanVK-Kbase-Android-g615-v11-csf-v0.1.0-beta.17-5a07217f.adpkg.zip`.
The producer's metadata records source commit
`5a07217f034b3e50d8c7c7794f97a2df1742613b` and `minApi=35`; packaging
preserves that declaration. RealmDeck's Android 14 result is narrower evidence,
not a promise that all Android 14 devices or older releases work.

The data-only no-OpenGL control is rebuilt from `tools/no_opengl_shim.c` with
NDK 24.0.8215888. It exports no GL/GLX functions and is only used by the Mali
Wine subprocess. Packaging rejects different library sizes or hashes before
replacing the generated archive.

## Verification

- Host: `assembleModernDebug` and the focused `testModernDebugUnitTest` checks
  passed (18 tests, zero failures/errors).
- Device smoke test (2026-11-07): installed `app.wowforever.mali`, version
  `2.3.3-mali.1` / code `233`, alongside the existing RealmDeck app on POCO xaga /
  Mali-G610 / Android 14. The launcher opens and reports **Mali / PanVK Edition**.
- Granted this app's all-files permission with explicit user approval. Readiness
  correctly reports missing game files at its default `WoW Forever` directory.
  No new game client was downloaded, no credentials were imported, and
  RealmDeck's files were not modified.
- This is only a launcher smoke test: Wine, DXVK, private PanVK loading and game
  rendering have **not** been exercised by this fork on the device.

## Acceptance still requiring an in-game Mali test

The previous RealmDeck C127 result reached login and in-game on POCO xaga /
Mali-G610, with no glitches reported in that trial. This fork retains the
upstream current client, authentication and updater behavior; that earlier
Classic Forever result cannot validate this combination.

Before claiming playable support, verify this fork's startup, actual private
PanVK mapping in the Wine game process, correct presentation, login, and in-game
entry. Then measure a sustained session, rendering correctness, FPS, audio,
controls, and clean shutdown. No device installation, login, or gameplay test
is implied by a successful host build.
