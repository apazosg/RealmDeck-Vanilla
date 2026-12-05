# RealmDeck Mali graphics port

This is a historical port and device-trial log. Runtime versions, hashes and
pending checks below belong to their recorded revisions, not necessarily the
current release. For the selected DroidDeck Proton 11.0-14.1 / DXVK 3.2 pair, see
[current runtime documentation](docs/architecture/runtime-native.md); for the
corrected 0.0.4 APK and public website, see [deployment](docs/development/deployment.md).

## Scope

The initial port covered the functional RealmDeck graphics route, not its
downloader, launcher UI, server-identity/memory patching, or diagnostic activities:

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

## Optional Classic Forever mode

The separately requested Classic Forever integration is opt-in before Play and
disabled by default. It uses a separate WTF configuration and the private portal
`auth.gpon.com.co`, not the official region selection. Turning it off retains the
original server path. Saved login credentials belong to the selected server;
official and private-server credentials are never migrated or shared implicitly.
The existing temporary `login.txt` mechanism is not a secure credential vault;
saved passwords remain encrypted in the app's private preferences.

The memory patch recognizes RealmDeck's complete 12-entry key-store signature,
then replaces only the group-8 key in the owned game process. It does not modify
the client executable on disk, Android's driver, or system security settings.
An unrecognized store, incomplete scan, or process-identity failure is not
permission to patch.

The reference contract documents beta builds `1.60.1.69913`, `.69977`, and
`.70009`. The current full-release client `1.60.1.70862` is **not validated** for
this private server. A matching live key store would establish patch-layout
compatibility only, not authentication or server-protocol compatibility. No
client downgrade or change to the downloader's product is included.

## Reproducible inputs

`tools/fetch_mali_components.sh` uses the original upstream runtime checksums
and the following controls. Runtime archives fetched from upstream were compared
against the local RealmDeck inputs and are byte-identical:

| Input | SHA-256 |
| --- | --- |
| Proton `proton-11.0-90624-arm64ec.wcp` | `137807f4145b1b440075f83b2b1b3501d19c4eb618784b1a28418652cae3db03` |
| DXVK `dxvk-2.4.1-wow-aarch64-test.wcp` | `f660b5c6422b3f93cec65664f309718942e58581b5b96fa2902d55d63ce1db8a` |
| PanVK 26.3.1 producer ZIP | `0c61ef0cdd5c9314715c4a0cc34a5929dbd727ce7a30545b947577e83600b900` |
| `libvulkan_panfrost.so` (34,850,936 bytes) | `62c2b3f98ca987d5ab50b6f01e2d2c1c5b3ee995fe93666aa5da9415f65c3348` |
| No-OpenGL `libGL.so.1` (1,944 bytes) | `36e36a7d3f1c6fffcaebe4c8ad3602fd72c974489bee469215fb9ed88c18124b` |

PanVK producer: [zenithblue-oss/panvk-kbase-android](https://github.com/zenithblue-oss/panvk-kbase-android),
release `panvk-kbase-v26.3.1`, asset
`Mesa-PanVK-Android-v26.3.1-795ca7ff.adpkg.zip`.
The producer's metadata records source commit
`795ca7ff3e8` and `minApi=35`; packaging
preserves that declaration. RealmDeck's Android 14 result is narrower evidence,
not a promise that all Android 14 devices or older releases work.

The data-only no-OpenGL control is rebuilt from `tools/no_opengl_shim.c` with
NDK 24.0.8215888. It exports no GL/GLX functions and is only used by the Mali
Wine subprocess. Packaging rejects different library sizes or hashes before
replacing the generated archive.

To reproduce the bundled asset, run `tools/fetch_mali_components.sh`; it fetches
the pinned producer archive, builds the no-OpenGL control, validates both
payloads, and stages the ignored `app/src/main/assets/bundled_components/panvk-mali.zip`.
The lower-level staging command is
`python3 tools/stage_mali_components.py /path/to/libvulkan_panfrost.so /path/to/libGL.so.1`.

## User-reported device result (2026-11-08)

The user reports that PanVK 26.3.1 works perfectly on a POCO X8 Pro Max after a
validation error was corrected. This is the user's report, not an independently
reproduced device test; no measurements or additional device verification are
claimed here.

## Verification

- Host: `assembleModernDebug` and the focused `testModernDebugUnitTest` checks
  passed (18 tests, zero failures/errors).
- Device smoke test (2026-11-07): installed `app.wowforever.mali`, version
  `2.3.3-mali.1` / code `233`, alongside the existing RealmDeck app on POCO xaga /
  Mali-G610 / Android 14. The launcher opens and reports **Mali / PanVK Edition**.
- Granted this app's all-files permission with explicit user approval. Its
  original downloader then installed current Forever build `1.60.1.70862`
  into the default `WoW Forever` directory (227 MiB initial client/indexes).
  No credentials were imported and RealmDeck's files were not modified.
- First Play installed the bundled Proton/runtime and started native Wine.
  The installed private PanVK and no-OpenGL files match the pinned SHA-256
  values above. The native `Wow-ARM64.exe -d3d11` Wine process (PID 31445)
  mapped executable pages from the private
  `contents/adrenotools/PanVK-Mali-26.3.1/libvulkan_panfrost.so`; Explorer also
  mapped PanVK and the no-OpenGL control. The game's `Logs/gx.log` reports
  `Dx11 Device Create Successful`. The missing FEXCore extraction warning did
  not prevent this native ARM64 launch; no FEX version change was made.
- Presentation reached a mostly black loading screen with a loading bar, not
  a verified login screen. Correct rendering and login remain unverified.
  Stopped only this app after the streaming client grew to about 1.2 GiB with
  about 2 GiB free on the device; confirmed its processes exited. Do not resume
  unattended streaming on this low-storage test phone.
- Subsequent user-authorized cleanup removed Warcraft Rumble, Pokémon GO,
  Insta360 and Udemy with their app data, reclaiming 12.64 GiB. Free space is
  now 14.73 GiB; WoW Forever Mali and the reference app were preserved. This
  cleanup does not expand the smoke test into a full-game download or gameplay.
- With separate explicit user authorization, then uninstalled the RealmDeck
  reference app (`com.pelele.wowforever`) and its app data, reclaiming another
  7.24 GiB in that step. Device free space is now 24.10 GiB; WoW Forever Mali
  and its shared-storage client remain installed. Host reference worktrees
  were not changed.
- Login-only retest (2026-11-07), after cleanup: the same current client played
  the introductory cinematic, then reached the visible email/password login
  screen with its rendered 3D background after one Escape to skip the intro.
  Reconfirmed private PanVK mapping in the actual game process. No credentials
  were entered and no authentication or gameplay was attempted. Stopped the
  app after capturing evidence to prevent unattended streaming; client size
  was about 1.90 GiB and free device space about 23.30 GiB. Host evidence is in
  `/tmp/opencode/wow-forever-mali/login-afterintro.png`,
  `login-private-driver-mapping.txt` and `login-game-gx.log`.
- This POCO is a startup/login/driver test device only, not the intended gaming
  device. Do not download the full game or use a gameplay session to complete
  this device's limited smoke test.

## Acceptance still requiring an in-game Mali test

The previous RealmDeck C127 result reached login and in-game on POCO xaga /
Mali-G610, with no glitches reported in that trial. This fork retains the
upstream current client, authentication and updater behavior; that earlier
Classic Forever result cannot validate this combination.

Startup, private PanVK mapping in the Wine game process, D3D11 device creation,
intro playback and login-screen presentation are confirmed above. Before
claiming playable support, still verify authentication and in-game entry.
Then measure a sustained
session, rendering correctness, FPS, audio,
controls, and clean shutdown. No device installation, login, or gameplay test
is implied by a successful host build.

## Optional private-mode verification (2026-11-07)

- The user subsequently reported successful world entry on the existing path;
  that does not establish private-server compatibility.
- The optional bridge passed 6 production-guard tests and 15 core scan/patch
  tests. Nine focused JVM tests passed for config isolation, symlink refusal,
  credential-vault routing, strict stale-login cleanup and apply gating.
  `assembleModernDebug` and the independent trust-boundary review passed.
- The APK contains the byte-identical canonical contract and ARM64 JNI library
  SHA-256 `7e05488ad2fa057b60ff69430ff0fd6b710cd76524f6b61100b34afe5ad333a3`
  with 16-KiB ELF LOAD alignment. The native contract parser uses captured JSON
  bytes directly, without Android system-temp access or a second path read.
- Updated the installed debug APK on the POCO without clearing data. Launcher
  UI inspection confirmed the new checkbox is initially unchecked and the
  current client is `1.60.1.70862`. Automated tapping was denied by Android's
  `INJECT_EVENTS` permission; no security setting was changed to bypass it.
  No private-mode game launch, memory mutation, login or world entry was tested.
- A host TCP-connect-only probe reached `auth.gpon.com.co:1119`. This is not a
  server-protocol, credential, current-client, or gameplay compatibility test.

### Subsequent authorized private-login attempt

- Used the existing pinned scrcpy UHID transport, without changing Android
  security settings, to save the user-supplied test account through the private
  credential dialog. Verified encrypted password persistence and no official
  credential file. Account details are not recorded here.
- Fixed the launcher link row to wrap: the longer private-login button had been
  clipped off-screen. The updated APK built and installed successfully.
- First private launch exposed a language picker and a JNI status mismatch:
  discovery returns `NOT_FOUND` while waiting and `VALIDATED` for candidates,
  not `OK`. Corrected the dispatch and retained safe `enUS` locale defaults in
  the separate private config. Focused config tests and the APK build passed.
- The second launch passed the locale picker and rendered the introductory
  cinematic, but discovery timed out without selecting a game process. The
  actual Wine game process had the app UID but PPID 1; the native guard requires
  a verifiable descendant of the launcher and rejects that orphaned process.
  No patch was applied. Those identity guards were not relaxed for this test.
- Private authentication and world entry remain **unverified**. Stopped only
  this app and cleared its transient plaintext login file after the attempt;
  the encrypted private account remains saved. Final observed client size was
  about 2.12 GiB, with about 22.78 GiB device free space. Screenshots are in
  `/tmp/opencode/wow-forever-mali/login-privateattempt.png` and
   `login-privatesecond.png` (no password images were captured).

### Login-trigger correction

- The key store only becomes relevant when Login is submitted. Removed the
  unconditional patch-worker start from game launch; no memory discovery or
  patch scan now runs during startup or the cinematic. A verified login-attempt
  detector is still missing, so automatic patching is disabled, not completed.
  Neither process creation nor Hotfix-log growth is accepted as a substitute.
- The reference arms from WoW startup, not an observed Login action. Device
  `Connection.log`, `WowConnection.log`, `Aurora.log`, and `Client.log` were empty
  after these attempts; no supported login-event pattern was established.
- Separately corrected native ownership for Wine's PPID-1 processes: all prior
  executable, UID, PID/start-time, and write guards remain; orphan acceptance
  additionally requires the exact app-UID/app-PID-scoped unified cgroup on both
  launcher and target. Eight native tests and the security review passed.
  Native SHA-256 is
  `3c25a990fcc488b522c5f3ca2482cb69a5aca964c7674ca33a9fc2bf5eddd14c`,
  with 16-KiB ELF LOAD alignment. Live identity acceptance remains unverified.
- Built and installed the corrected debug APK without launching the game or
  clearing saved credentials. `git diff --check` passed. Authentication, key-store
  compatibility, and world entry remain unverified; the app is stopped and its
   transient plaintext login file is absent.

### Subsequent login-event evidence

- Advanced past the introductory screens using the existing scrcpy UHID
  transport. Once an actual private login was attempted, `Connection.log`
  emitted `Glue login started` with the private portal, followed by the private
  host/port logon request. Empty logs during the cinematic were not evidence
  that this signal was unavailable.
- The observed attempt completed authentication with `ERROR_OK`, then failed
  while obtaining realm information with fatal result 309. This is not a
  successful realm selection or world-entry test. No account, password, token,
  or unredacted connection log is included here.
- Wine maps the external-storage executable through a deleted `tmpmap` image;
  `/proc/<pid>/exe` names the Android linker, not the Windows executable. This
  explains the remaining exact-file-mapping rejection. A pathname-only or
  command-line-only match is not an acceptable replacement for image identity.
- Client streaming expanded the existing installation to about 11.05 GiB;
  device free space was about 14.12 GiB after stopping the app. Subsequent
  device tests must have an automatic time/storage stop. Downloaded client data
  has not been deleted. The app is stopped and its transient login file absent.

### Implemented login gate and copied-image validation

- Re-enabled automatic patching only behind the newly observed private Glue
  login event. The bounded log reader starts at the existing log's end,
  recognizes replacement/truncation, and accepts only a complete new line with
  the exact private portal. Startup/cinematic polling reads logs, not game
  memory. Cancellation also applies during this wait; the 90-second process
  discovery/inspection window starts after the event, not at game startup.
- The copied-image fallback requires the existing process ownership guards,
  the exact PE-derived Wine mapping, the command-line executable resolved
  through that prefix's actual `dosdevices` link, and byte-identical executable
  sections. Comparison uses bounded 64-KiB chunks. The live `g:` symlink points
  to the expected existing installation, not a guessed basename match.
- Read limits are now 4 GiB, 32,768 operations and 60 seconds per native call;
  incomplete coverage still prevents writes. The old 128-MiB limit could not
  cover even two identity passes over the measured 60.04-MiB executable section
  (disk plus memory), much less the measured 1.82-GiB candidate memory scan.
- Eleven native tests and ten focused Kotlin tests passed. The final debug APK
  built after staging the final JNI library. All ELF LOAD segments retain
  16-KiB alignment. Packaged native SHA-256:
  `3a28954d64226a96da4511ebf7f7e38e3ed64e0fcd91072755384feda8c238d9`.
- Installed without clearing app data; the installed APK hash matches the final
  build: `3f2bbed72498ab2cc4abb3a4193d9372329dd95f5aeef612fa1dac091c0b5131`.
  Live acceptance of the new image guard and key-store layout is still pending.

### Review follow-up and additional device evidence

- Review required tightening three cases before the next intentional test:
  a partial original-file mapping must not bypass complete Wine-image proof;
  executable virtual zero tails must also be verified; replacement logs must
  not replay a private login predating the watcher. These repairs do not relax
  ownership, complete-scan, supported-layout, or write guards.
- A health check found another active fork guest while review was pending. It
  was immediately stopped, and its transient plaintext login file was removed.
  The downloaded installation is preserved: approximately 12.61 GiB, with
  12.35 GiB free after stopping. No fork processes remained afterward.
- Allowlisted evidence from that installed pre-repair version shows a private
  Glue attempt at 15:21:12, authentication `ERROR_OK` at 15:21:17, and fatal 309
  at 15:21:18. The worker detected login at 15:21:18, but process discovery
  returned `NOT_FOUND` and timed out after 90 seconds. This verifies neither
  copied-image acceptance nor a successful patch or realm/world connection.
- Offline comparison exposed a concrete image-identity rejection: the PE image
  spans `0x140000000–0x146edd000`, but Wine splits that same backing file into
  `r-xp`, `rw-s`, and `r--p` mappings, with boundaries at `0x1443e0000` and
  `0x146c80000`. The earlier single-executable-mapping requirement cannot match
  it. Correct validation must prove contiguous whole-image coverage with the
  same backing identity and corresponding file offsets, plus executable
  coverage and byte checks for all executable sections. Non-executable data
  protections must not be mistaken for a missing image.

### Final installed revision and RealmDeck reference check

- The subsequent revision passed 13 native tests and 15 focused Kotlin tests
  (8 login-signal, 7 configuration). The assembled and installed APK SHA-256 is
  `ea889d1a19164fb2befa12cbf40e204d71cc94669bb9e703ec36613fb51e6de3`;
  its packaged JNI SHA-256 is
  `4c7a939b77c66abb73974a75761b1a6f9861947b1b9b9551c2c295d57842066c`.
  These supersede the earlier artifact hashes above.
- Bounded device trials at 15:57 and 16:01 reached only “waiting for login
  attempt”: no fresh private login event and no native discovery/inspection
  were observed. Launcher-navigation helpers timed out; the cause was not
  established. Both trials stopped the fork and removed transient `login.txt`,
  preserving downloaded files and saved encrypted credentials. No successful
  patch, realm connection, or world entry is demonstrated by these trials.
- Following the user's direction, the existing RealmDeck implementation was
  inspected instead of introducing OCR. In `realmdeck-performance`,
  `scripts/diagnostics/android-process/functional_login.py:285` implements
  `frame_matches`: fixed login-label color masks, stable artwork/borders, and
  optionally the input caret. The actual PoC runner calls it to confirm the
  visible form before submitting login. A separate `frame_matches_70450`
  profile exists at line 417. This is form readiness, unlike this fork's
  `Glue login started` signal, which represents a submitted attempt. Reference
  inspection alone does not mean that visual detection has been ported here.

### Host visual probe and fresh private login attempt

- Host-only diagnostics reused RealmDeck's pixel-check functions without OCR.
  Both old profiles rejected the documented empty login capture of client
  70862, so a current-reference profile was made in `/tmp` and passed three
  focused tests. Its actual label crops were also checked. This is not an
  Android detector integration and did not change the installed APK/JNI.
- In the 16:49–16:50 bounded trial, one existing-UHID Escape skipped the intro.
  The app's existing auto-login then submitted to `auth.gpon.com.co:1119`:
  Glue started at 16:50:26.915, authentication returned result `0` at
  16:50:29.414, and fatal login error `309` arrived at 16:50:30.289.
- The app detected that attempt at 16:50:30.403; native discovery returned
  `phase=find status=NOT_FOUND errorKind=none` at 16:50:30.431. No memory
  inspection or patch is demonstrated. The coarse final scene contains the
  login/error overlay, so a failed form match does not establish that the
  corrected template is wrong or that the form was never reached.
- The trial stopped the fork and removed only transient `login.txt`, preserving
  downloads and saved encrypted credentials. Last measured client size was
  13.21 GiB, with 12.90 GiB free. Neither realm connection nor world entry was
  established. Following the user's reminder that RealmDeck login worked,
  further phone trials are paused while comparing the complete working flow,
  especially patch timing and process discovery—not only visual detection.
- That comparison confirmed a real private-server success, not just an
  official-login test: RealmDeck C127 on ARM64 client `1.60.1.70450`, documented
  in `realmdeck-performance/docs/arm64-forever-connection-progress.md:15–62`.
  The first Login returned to the form; the patcher later reported APPLIED
  (32 bytes), and the user's subsequent manual Login succeeded, followed by
  confirmation of in-game entry. C128's earlier writer start was built but
  explicitly not installed/physically validated in that record.
- Its native `functional_session.rs:1363–1448` selected a newly launched,
  same-UID descendant by client comm, executable command-line token, and lease
  nonce. It did not require this fork's added Wine tmpmap/full-code-image
  comparison. That is a material discovery difference. The 70450 success does
  not prove 70862 compatibility; neither the current discovery rejection nor
  current-client patch compatibility has yet been resolved.
- A subsequent read-only startup capture located the real WoW process: client
  comm matched, argv1 resolved to the expected executable, all four UIDs matched,
  and the PID1-reparented process retained the exact launcher PID cgroup. Its
  complete deleted Wine tmpmap image was contiguous at preferred base
  `0x140000000`, with matching backing device/inode. No own-UID process metadata
  reads failed. Launcher/explorer processes also mentioning the executable did
  not have the client comm; they were not mistaken for the game.
- This exposed a definite earlier rejection in the port's `PeIdentity::read`:
  current 70862 `SizeOfImage` is **116248576 bytes (~111 MiB)**, above the added
  `MAX_WINE_IMAGE_BYTES = 96 MiB` limit. Thus it is rejected before the Wine
  mapping/code comparison can run. The scoped fix under development raises
  that existing limit to 128 MiB, with one regression test for the measured
  image size; it does not remove process, path, byte-comparison or write/readback
  validation. This identifies a blocker, not yet a successful patch or login.
- An earlier held-login diagnostic did not produce process facts because its
  helper tried to read the public EXE header through `run-as`, which lacks the
  app process's external-storage access. A direct shell header read isolated
  that diagnostic permission issue, and the repaired read-only capture above
  succeeded. Both trials force-stopped the fork and removed transient login
  data; saved credentials were unchanged. Last observed client ~13.37 GiB,
  free space ~12.74 GiB. No new login was submitted in the startup capture.

### Measured PE-size rejection fix

- Raised only the existing native image-size cap from 96 to 128 MiB and added
  `accepts_measured_full_release_image_size` for 116248576 bytes. The test first
  reproduced `invalid image dimensions` against the old cap; afterward native
  tests passed **14/14**. Unchanged Kotlin tests were not rerun.
- Verified that removing this one new test and restoring the old constant
  reconstructs the exact prior source SHA-256
  `fac24e3b4463f6e11e83fe3f14b66e4cbf71759820c810f864eba56a59351960`.
  No other native source changes were introduced. Independent read-only review
  passed, including PE overflow/bounds checks and the existing operation-budget
  test at the larger cap.
- `tools/build_forever_patcher.sh` and `assembleModernDebug --no-daemon` passed.
  Source SHA-256: `65cef68d20f87c6cdd284cc19cc968271803892242f64c0123343a15e6b5d238`;
  ARM64 JNI (including APK entry):
  `67e65a38e0ca12085453b98e5951bdd7e496881dc2c96d7500956d295d24b4a3`;
  APK: `89e830fb46b9b0cc55d7ceffc5022a2aaf0ec4a20a27ed427157b92397c9052f`.
- Verified the built manifest package is `app.wowforever.mali`; non-destructive
  replacement installation succeeded. Physical discovery, patching and login
  remain pending the bounded test; build/review success alone does not prove
  any of those outcomes.
- Physical retest of the 128 MiB build still returned `find/NOT_FOUND` at
  17:25:46.183, after private auth result 0 and fatal 309. No inspect/apply was
  reached. The cap rejection was real, but fixing it was not sufficient for
  discovery. A read-only comparison of only the mapped executable section
  against the public EXE is the next diagnostic; no further validation has
  been relaxed. Last observed client ~13.48 GiB, free space ~12.40 GiB; fork
  stopped and transient login removed.
- The next read-only capture confirmed a second incompatible requirement:
  the real client's entire 62953472-byte executable `.text` section was readable,
  but differed from the public EXE (first mismatch RVA 11176). No code bytes were
  saved or printed, and no non-executable/account memory was captured. The
  modifier has not been identified; this observation alone is not evidence of
  corruption. The port's byte-for-byte runtime-code requirement is demonstrably
  false for this running client, and was absent from successful RealmDeck C127.
- The next scoped change reuses RealmDeck's client comm selector and removes
  that immutable-code assumption, while retaining PID/starttime, UID, ancestry
  or exact launcher PID cgroup, complete Wine image mapping/backing/coverage,
  expected AA64 PE bounds, exact resolved executable argv1, and all key-store
  validation/write/readback. This is metadata/launch-bound process identification,
  not a claim of cryptographic equivalence between mutable code and disk bytes.
  Independent review and another physical test are required before success.
  Last observed client ~13.62 GiB, free space ~12.26 GiB; cleanup completed.
- The runtime-compatible identity change is now built and independently reviewed
  (no blocking findings): native 14/14 tests, JNI build and debug APK assembly
  passed. Client comm is taken from the existing `/proc/<pid>/stat` read; the
  adjusted Wine fixture directly exercises the selector. The requested separate
  pre-fix failing unit assertion was not run; the physical code comparison above
  is the reproduction evidence. Store validation and writes are unchanged.
  APK `66ab7cfac4b642fa2cdeab29661bc5e4f6ba45f39c14000b375d429a8dbb3ca1`
  contains matching JNI
  `3cb2289b03afab232b84ad4a6ae5018700f60feadf5fd811080583b65ecc1961`.
  Parent verified package `app.wowforever.mali`, source/artifact hashes and
  installed with data-preserving `adb install -r --no-incremental`. The next
  bounded physical trial completed: discovery is now `VALIDATED`. Inspection
  reported `NOT_FOUND / store_not_found`, 1806173174 bytes, 7342 operations,
  zero read errors and `complete=true` for the eligible-region scan. No apply
  occurred. Private authentication returned 0, then fatal 309 as before.
- Parent compared the reused core with RealmDeck: `patch.rs` and `memory.rs`
  are byte-identical, the reference contract JSON is byte-identical, and the
  only contract parser change extracts the existing parser into `parse_contract`.
  Eligible-region selection matches the original anonymous private `rw-p`
  scan. The Kotlin worker retries `NOT_FOUND`; it does not stop at the first
  unsuccessful inspection. Do not force an unknown key-store layout or infer
  that the store is absent from all memory. The supported reference builds and
  proven RealmDeck login were older beta clients, not 70862. Changing client
  version is outside the currently authorized scope.
- Latest cleanup completed: fork stopped, transient login removed, encrypted
  saved credentials and downloaded data preserved; client ~13.80 GiB, free
  ~11.87 GiB. Recognition is fixed, but private login is **not fixed**.

### Latest-version policy and read-only store investigation

- The user clarified that the application updates to the latest client; it
  does not select a particular build. Preserve that behavior. `70862` identifies
  the current observation, not a version to pin, and no downgrade is authorized.
- Static analysis of the current public EXE (80315600 bytes, SHA-256
  `3ab0b1e1d77096e2160bb3fe3113915d338ea8ff90fc8b83fa8611a18ed8a752`)
  found zero full reference public keys or replacement keys, raw or ASCII hex.
  Two ordered 12-by-40 structures occur at `.rdata` RVAs `0x4003cd8` and
  `0x405da68`, but these contain image pointers, not demonstrated raw key stores:
  fields +8/+16 or +8/+24 point into `.rdata` with DIR64 relocations, and +32
  also points into `.rdata`. The apparent flag at +36 is part of that pointer.
  Do not adapt the contract to these structures.
- Only two reference 16-byte halves appear in `.rdata`/`.data`: group 9's first
  half at RVA `0x3e7ebb0` and group 10's second half at `0x3e7ebc0`. The same
  partial pattern was documented for the old client; it does not establish a
  changed runtime key store or a complete group key.
- Next diagnostic reuses RealmDeck's read-only per-group public-key counts and
  structural candidate classification on the same eligible regions. No contract
  or write-rule change is justified by the static evidence. Diagnostic code is
  temporary tooling outside the app; the installed APK is unchanged.
- The temporary tool was reviewed and its maps reader corrected to enforce a
  1-MiB bound. Three host tests and the Android build passed. The device-local
  executable runs without security-setting changes and opens target memory
  read-only; it emits aggregate counts, not raw memory, keys, or addresses.
- A new actual private attempt at 18:21:06 triggered the app gate at 18:21:09.
  Discovery was `VALIDATED`; production inspection reported `store_not_found`
  with complete eligible-region coverage and zero read errors. The separate
  read-only diagnostic then read 1,652,222,211 bytes before its 30-second limit,
  from an initial selected total of 1,771,143,168 bytes. It found no full
  reference keys in that scanned portion and one ordered-ID candidate with
  zero matching keys and mismatched metadata. Its scan was **incomplete** and
  before/after maps differed; this does not prove keys absent from all memory
  or establish a replacement layout. No apply occurred. Authentication again
  returned 0 followed by fatal 309; private login remains unresolved.
- The bounded test stopped the fork and removed only transient `login.txt`;
  saved data and downloaded files were preserved. Last observed free storage
  was approximately 11.71 GiB, client size 13.94 GiB.
- On the user's request to continue on the original device, the next trial
  covered the existing worker's whole 90-second post-attempt window. Fresh
  Glue was at 18:29:24; discovery again validated, inspection reported complete
  eligible-region coverage with zero read errors and `store_not_found`, and
  the worker timed out at 18:31:00. There was no apply; auth 0/fatal 309 remain.
- A separate read-only check of non-executable mappings inside the PE image
  read the initial two regions (45,076,480 bytes, plus chunk overlap) in 843 ms
  without read errors, finding no known keys or ordered store candidates.
  Global maps changed during that check, so it does not establish a stable,
  complete-memory absence claim. Production write rules remain unchanged.
- RealmDeck C127's dated evidence gives 73.705 seconds from its first recorded
  scan to APPLIED, not from Login to APPLIED. Current RealmDeck source contains
  both `rw-p`-only and `rw-p`/`rwxp` scan routes; the dated success record does
  not identify which route its binary used. Do not infer that provenance from
  the current source alone.
- This trial stopped only the original-device fork and cleared transient
  `login.txt`, preserving saved data. Last observed client size was 14.36 GiB
  with 11.29 GiB free. The installed APK is unchanged. The second Poco received
  the same APK separately and was not launched for these tests.
- A late read-only anonymous-writable survey, including `rwxp`, then read all
  initially selected 748 regions (1,801,052,160 bytes, plus overlap) in 4.784 s
  with zero read errors. All twelve known-key counts were zero. One ordered-ID
  candidate matched no keys and had incompatible metadata. Global maps changed,
  so this is selected-snapshot coverage, not a stable all-memory absence proof.
  The production worker again timed out without applying; login still failed.
- The PE-data check also had a concrete coverage gap: Wine maps most of PE
  `.rdata` inside an `r-xp` image VMA. Filtering by non-executable Linux mapping
  permissions skipped those constants. The temporary PE diagnostic was corrected
  to scan all readable intersections of the bounded, validated image range.
  It remains read-only; five host tests and the Android build passed.
- The user then requested earlier scanning. This matters because the last
  observed app gate (18:37:27.430) was after fatal 309 (18:37:27.312), although
  Glue started at 18:37:24.031. The next diagnostic therefore samples from the
  owned game's startup through the actual attempt, alternating anonymous-writable
  memory and the readable PE image. This changes diagnostic timing only, not
  the production write gate, validation rules, or installed APK.
- The early test completed 25 read-only samples from 9.840 to 75.138 seconds
  after launch, starting approximately 49 seconds before Glue login. All known
  key and replacement-key counts were zero. Twelve PE-image samples read their
  entire initial 116,248,576-byte range without errors, including the previously
  omitted RX-mapped `.rdata`; eight also had unchanged global maps. Thirteen
  anonymous-writable samples included four complete/stable scans, but six reads
  failed across the changing regions and only seven initial snapshots were fully
  read. These are repeated samples, not a continuous or exhaustive absence proof.
  Two PE-image ordered-ID sequences matched zero known keys; neither authorizes
  adapting the contract or writing a patch.
- This attempt's Glue began at 18:42:32.905, auth returned 0 at 18:42:35.469,
  and fatal 309 arrived at 18:42:36.418. The existing app gate followed at
  18:42:36.488, find validated, and inspect again returned `store_not_found`
  with complete eligible-region coverage and zero errors. Nothing was applied.
  The bounded test stopped the fork and removed its transient login file,
  preserving saved data. Earlier scanning alone has not resolved the login;
  the installed APK remains unchanged and the Poco was not involved.

### Overlay patch diagnostics (2.3.3-mali.2)

- The overlay's Tools/task-manager tab now shows a bounded Classic Forever
  event list: waiting for a fresh private Glue event, discovery/inspection start,
  native status and coverage, compatible-store validation, apply start, and
  verified patch or terminal failure. Finding the game process is explicitly
  distinguished from finding a compatible store in memory.
- Entries use elapsed session time; the latest fresh numeric login error stays
  visible even after older events leave the list. Only fixed diagnostic fields
  are displayed, not raw log records, native messages, credentials or keys.
  The observed fatal-login format includes `result=" (309)"`.
- The production login gate, scan deadlines, memory eligibility and native
  patch contract are unchanged. Error 309 alone does not establish server/client
  incompatibility, and the previous physical test did not apply a patch.
- Saved-login retry remains pending: the user confirmed both login fields are
  empty after the error. An Enter-only button would not retry saved credentials;
  restarting would discard any in-memory patch. No unverified retry is exposed.
- Eighteen focused JVM tests and `assembleModernDebug` passed. This is a new
  versionCode 234 build; the bundled JNI hash remains unchanged. Live overlay
  behavior and a successful patched login have not yet been verified on-device.

### Persistent patch state and guided retry (2.3.3-mali.3)

- Development screenshot preference: the user explicitly allows unpixelated
  screenshots during development. Use full-resolution images for UI debugging;
  do not unnecessarily downsample them. Avoid capturing credentials, or redact
  only sensitive fields when needed.

- Tools/task-manager now keeps the current patch phase separately from the
  bounded event history: not patched, waiting for login, searching, validated
  store, applying, verified patched, error, or ended. A stale session cannot
  change the current phase. Only a native verified result enables retry.
- `Reintentar login guardado` is above the history and remains visible while
  disabled. After patch verification it offers explicit, user-guided account,
  password and single-submit actions. The user selects each empty guest field;
  the app does not claim to detect guest fields or modal dialogs. It uses only
  the saved Classic Forever account, never the official account, and does not
  restart WoW or discard its in-memory patch. Partial input failure requires
  an explicit reset; session/window changes invalidate the sequence.
- Twenty-one focused JVM tests and `assembleModernDebug` passed, followed by
  independent review. VersionCode 235 was installed over USB on
  `Z58HPVKFKRX87PZT`, retaining app data. APK SHA-256:
  `be44d5badaa929dbe7408396ed240387153a3a1a09f0bbe0b0c144818a7c46f7`.
  JNI remains unchanged:
  `3cb2289b03afab232b84ad4a6ae5018700f60feadf5fd811080583b65ecc1961`.
- Physical USB navigation confirmed the diagnostic panel, waiting/not-patched
  state and visible retry button. This is UI verification, not evidence that
  the patch was applied. A preceding read-only RWX survey had no fresh login
  event and therefore cannot establish post-login store absence.
- Post-login patch/readback validation is still pending. The production native
  login gate, 90-second scan window, eligibility, contract and write guards are
  unchanged; neither error 309 nor an unvalidated store authorizes a write.

### Diagnosis-plan baseline (2026-11-07)

- Continuation starts from `51c6909` plus the existing uncommitted integration,
  not from a clean checkout. The tracked diff and existing untracked sources
  were archived outside the repository before edits; no prior work was staged
  or committed as part of this continuation.
- On `original-usb` (22041216G, Android 14/API 34), installed and local APKs both
  match the `2.3.3-mali.3`/235 hash documented above. The JNI and contract are
  unchanged; contract SHA-256 is
  `212cda7a7972ed93541a75728b78018c3627667391ecbe28426e8695ef846469`.
- The current installation has one active `wowf` row, build `1.60.1.70862`,
  branch `eu`. Its EXE hash is still
  `3ab0b1e1d77096e2160bb3fe3113915d338ea8ff90fc8b83fa8611a18ed8a752`,
  with a verified ARM64 PE header. Effective container configuration selects
  `G:\\_forever_\\Wow-ARM64.exe`, `-d3d11 -config ClassicForever.wtf`,
  Proton `proton-11.0-90624-arm64ec-1` and DXVK
  `dxvk-2.4.1-wow-aarch64-test-1`. These observations do not establish the cause
  of 309 or justify changing product, region, architecture or patch keys.
- The existing saved-login launch always stages autologin credentials. It does
  not provide a controlled first manual Login while retaining those credentials.
  Until such a control is available, an autologin launch cannot establish a
  pre-first-login baseline or latency from an actual button press. Glue event
  time and log-read time must not be labelled T0.

### Status feed and attempt timeline (2026-11-07)

- Classic Forever now has an informational status card using the fixed HTTPS
  feed, schema 1, a 64-KiB response limit and a six-second call timeout. It keeps
  the last validated private cache on failure. Publication and query times must
  both be within 15 minutes; expiry removes the current label without starting
  continuous polling. Entry/resume and manual refresh use the single-flight path.
  The local `wowf` build is read without Blizzard access and compared as a full
  normalized version. The latest-client updater remains reachable; neither feed
  data nor failure blocks Play or selects downloads.
- Structured diagnostics report private Glue, numeric authentication results,
  evidenced identity rejection and fatal errors, with separate event/read clocks
  and native operation durations. Last milestone/error survive history eviction.
  Another portal or a log-file boundary disarms attempt attribution until a new
  private Glue. Realm-list/connection remain `NO_OBSERVABLE`; missing log formats
  are not evidence of a failed realm phase. Apply duration includes native
  readback; no separate post-verification latency is claimed.
- The initial 55-test WoW invocation passed 54 tests and exposed one fixture
  sentinel colliding with the `PRIVATE_GLUE` enum name. The corrected case passed.
  Following independent review, all 18 changed signal/debug tests passed
  (13 signal, five debug), including file-boundary attribution and auth-code
  summaries. `assembleModernDebug` and `git diff --check` passed. Transport/cache
  fault injection and every F2/F5 lifecycle permutation remain unverified; the
  native tests/build were not repeated because this workstream changed no native
  code, JNI or contract.
- Final APK remains `2.3.3-mali.3`/235, now SHA-256
  `b44967fe54a084551d7767bf130c10b6c9dee585baa9afe5d8d03fb9a02ad3c9`.
  Its packaged JNI and contract match the baseline hashes above. It was installed
  over USB without clearing app data, and the installed hash was verified. The
  final package was **not launched**. Build provenance and the final focused XML
  reports are retained in ignored `build/classic-forever-diagnosis-20261107/`.
- A preceding bounded autologin diagnostic was started with an earlier APK
  (`a1d8f144f223ed5a0045380614080b96e0a8d5a0526d81254af5edd93ff65742`).
  An environment restart removed its temporary capture and the initial external
  worktree backup. No qualifying structured events were recoverable from device
  logcat. This is **no usable physical result**, not proof of no store, no write,
  a new 309, or successful login. No original diff was reconstructed or committed
  by conflating previous work with these changes.
- The fork was explicitly stopped and only transient `login.txt` removed; saved
  credentials and downloaded data were retained. Free space was 8.35 GiB, below
  the nine-GiB trial floor, so no further game launch was attempted. A controlled
  first Login/T0 and sufficient storage are still needed for E1. Without those
  measurements or additional realm visibility/control evidence, the hypothesis
  stays inconclusive and P3/E2/E3 remain pending. The memory-patching/login issue
  is **not resolved** by these preparatory changes.

### Approved device cleanup (2026-11-07)

- Storage was subsequently recovered without uninstalling applications. After
  explicit selection, the two active logcat captures writing temporary logs were
  stopped and those logs plus four temporary APK installers were removed from
  `/data/local/tmp`. No log content was read or retained for this cleanup.
- Free space rose from 8.13 to 14.04 GiB, reclaiming 5.91 GiB. WoW downloads and
  saved credentials were not touched. The storage blocker is cleared; the
  controlled first Login/T0 requirement and inconclusive diagnosis remain.
- With subsequent explicit authorization, two third-party media applications
  were uninstalled for the current Android user, reclaiming another 3.15 GiB.
  Free space reached 17.19 GiB; the WoW package, game files and credentials remain
  intact. No system applications were removed.
- A further explicitly authorized cleanup reclaimed another 10.28 GiB by removing
  an unrelated download folder, 27 old installers and one third-party application
  binary using `uninstall -k` to retain its local data. Free space is now
  27.48 GiB. WoW, credentials and personal documents were not touched.

### Visual-state verification and screenshot policy (2026-11-07)

- The user explicitly authorizes complete, non-anonymized local development
  screenshots. Do not mosaic the diagnostic game screen. Captures remain outside
  version control with restrictive local permissions; credentials are not logged.
- Full screenshots in ignored
  `build/classic-forever-diagnosis-20261107/trial20261107T213401Z-d672ed1a/`
  show the cinematic (`state-03.png`), then a transient `Connecting` overlay
  (`state-04-after-escape.png`), then the empty login form (`state-05.png`). One
  Escape was sent only after verifying the cinematic, own foreground and guest
  UID. No manual Login or credentials were submitted. Neither character selection
  nor world entry was observed; `Connecting` alone does not prove authentication.
- No qualifying structured login/patch events were recovered. This is not evidence
  that no native operation ran, nor a new error-code diagnosis. Actual Login T0
  remains unavailable and this visual review does not satisfy P2/E1.
- A subsequent check found `Logs/Connection.log` empty (zero bytes), last modified
  at 22:34:08 device time. The live collector ended around 57 seconds, before the
  reviewed Escape/`Connecting` sequence; later logcat recovery contained no app
  lines for the attempt window. The in-memory patch panel was not captured before
  shutdown. Searching, store discovery, application and verification are therefore
  **unverified**, not negative results. Future visual review must retain the live
  collector and capture the patch panel alongside the login state.
- The independent 190-second watchdog closed by timeout. The app was explicitly
  stopped, zero own WoW guests were verified, and only transient `login.txt` was
  cleared; saved credentials and downloaded data were preserved.

### Patch-phase capture with a continuous collector (2026-11-07)

- Follow-up attempts used the same installed APK. The local, ignored diagnostic
  collector now matches the actual `ClassicForever` lifecycle log prefix and
  remains alive until the bounded attempt is finalized; no production code or
  native behavior was changed for this observation.
- In `build/classic-forever-diagnosis-20261107/trial20261107T221133Z-72408951/`,
  `held-escape-observation.png` shows `Connecting` behind the quick menu at
  23:14:13 device time. The continuous collector received 1,516 lines and retained
  only `waiting-for-login`, with no fresh private Glue or native-operation event.
  The patch tab itself was not visible in that frame.
- In `trial20261107T221646Z-ae369e70/` under the same ignored directory,
  `interaction-221759-patch-panel.png` and `interaction-221941-observe.png` show
  **ESPERANDO LOGIN — SIN PARCHEAR** at 23:17:59 and 23:19:41. The only milestone
  is `Waiting for a fresh private Glue login signal`; saved-login retry is
  disabled. The collector received 2,355 lines without an unexpected exit and
  retained only `waiting-for-login`. No SEARCHING, validated store, apply or
  verification result was observed.
- These panel frames show the empty login form, not `Connecting`. Opening the
  menu required a held Escape, whose initial key also reaches the guest and may
  cancel a connection. Do not conflate the separate attempts or claim a
  simultaneous panel/`Connecting` capture. External inputs are recorded in the
  observation sidecars, not the runner's default `escapeSent` field.
- The worker's gate in those attempts returned to polling before FIND whenever no fresh
  private Glue signal is detected. This localizes the observed wait, but does
  not prove why the signal was missing or justify removing the gate/changing
  scanner timing. Manual Login T0 and realm evidence remain unavailable; P2/E1
  and end-to-end patch/login success remain incomplete.
- Both guards ended at their 190-second timeout. Final cleanup was independently
  checked: zero own-UID processes and no transient `login.txt`. No saved account
  or WoW downloads were deleted; the last guard reported 23.85 GiB free.

### User-authorized startup scanning (2026-11-07)

- The user subsequently requested removing the scheduling dependency on login.
  Classic Forever now starts FIND at game launch and initializes the panel as
  SEARCHING. Glue is still polled for diagnostic events, but an absent/empty log
  or missing private signal no longer holds up discovery or resets its budget.
- Unpatched search has one ten-minute monotonic budget from worker startup,
  **not actual Login T0**, with the existing 500 ms pause between attempts.
  Expiry is checked between operations and immediately before first APPLY,
  including when INSPECT crosses the cutoff. In-flight JNI is not interrupted.
  Verified maintenance retains its existing five-second interval without the
  startup deadline. This is a bounded startup policy, not a measured optimal cadence.
- Process ownership, executable/PID/start-time identity, store validation and
  apply verification are unchanged. The packaged JNI and contract hashes match
  the previous artifact. Apply still requires a validated store, active session
  and live target; startup scanning does not authorize blind writes.
- Focused unit tests passed: 5 debug, 8 config/apply/budget and 13 login-parser
  tests, **26 total, zero failures/errors**; `:app:assembleModernDebug` succeeded.
  Independent review identified the inspection-crossing-deadline case; the final
  artifact includes its pre-apply check and a before/at/after-cutoff regression.
- The final APK was installed with `adb install --no-incremental -r`, preserving
  app data. Its installed SHA-256 matches the built artifact:
  `775629aff80c01de454841f1000738a541be6be5ef0d9463e1d0482b7f1a4c02`.
- User reminder (2026-11-08): in our prior tests, the key appeared only just
  after attempting a login. Starting the scanner early must keep it ready for
  that post-attempt window; it does not imply the key should exist during the
  cinematic. The startup-only trial below verifies scheduling, not that window.
  Follow-up verification needs an actual login attempt with scanning already
  active before, during and immediately afterward, without restoring a Glue gate.
- Real bounded trial
  `build/classic-forever-diagnosis-20261107/trial20261107T223838Z-a534b486/`
  captured startup followed by **9 FIND and 42 INSPECT starts**, with no private
  Glue signal. Normal initial process NOT_FOUND was retried until discovery
  VALIDATED the process identity; this is not store validation. There were 41
  completed inspections before shutdown, returning NOT_FOUND/store_not_found
  with complete coverage or INCOMPLETE/read_coverage. No store was validated,
  no APPLY began and no patch verification was reported.
- The continuous UID collector received 1,531 lines, retained 117 sanitized
  events without truncation, and had no unexpected exit. Screenshots at roughly
  16/56/106/156 seconds show the cinematic, not an authenticated login. The
  patch-panel probe failed; no successful panel capture is claimed. No manual
  Login T0, realms, character selection or world entry was verified. The full
  ten-minute cutoff was unit-tested, not allowed to elapse in this device trial.
- The independent guard stopped the trial at its 190-second timeout, reporting
  23.26 GiB free. Cleanup was independently verified: zero own-UID processes and
  no transient `login.txt`; saved credentials and WoW downloads were preserved.
  Artifact, test and device evidence is recorded locally in
  `build/classic-forever-diagnosis-20261107/startup-scan-apk-provenance.json`.

### Post-attempt store validation (2026-11-08)

- Follow-up trial
  `build/classic-forever-diagnosis-20261107/trial20261108T081445Z-acb51576/`
  used the same installed startup-scan APK, without further application/native
  changes. Scanning remained active before, during and after leaving the cinematic.
- After confirming the cinematic visually, a short UHID Escape tap dismissed it.
  `interaction-081647-escape.png` shows the actual Classic Forever login screen
  displaying **Connecting**. No credentials were read or typed by the control
  helper, and no manual Login click/Enter was sent; this remains an autologin
  observation, not a controlled first-login T0.
- The native result then changed from missing/incomplete store coverage to
  **INSPECT VALIDATED**, with complete coverage and zero read errors. APPLY
  returned **PATCHED** and Kotlin reported **patch-verified**. Four subsequent
  INSPECT/APPLY maintenance pairs returned **ALREADY_PATCHED**, again with
  complete coverage and zero read errors. This verifies a real patch and its
  maintenance in that live session, not merely process discovery or scan startup.
- The continuous collector received 1,419 lines and retained 117 sanitized events
  without truncation or unexpected exit: 10 FIND, 32 INSPECT and 5 APPLY calls
  each had a captured begin/end. No new private Glue/authentication/fatal marker
  was captured, so event or click-derived login latency is unavailable. Receipt
  timestamps bound observation, not the exact creation time of the store.
- `post-verified-patch.png` shows the empty login form, not realms, a character
  list or world entry. No same-process credential retry was performed before the
  guard ended; P4/E2 and end-to-end login remain pending. The later interactive
  UI dump failed with `ValueError: subsection not found`; a separately
  foreground-checked screenshot supplied that final visual observation.
- The independent 190-second guard stopped the app with more than 23 GiB free.
  Cleanup was independently verified: zero own-UID processes and no transient
  `login.txt`; saved credentials and WoW downloads were preserved. Local evidence
  is summarized in that trial's `verified-result-summary.json`. This run validates
  the post-attempt patch path, but does not complete the controlled P2/E1 test or
  establish successful authentication or disappearance of error 309.

### Extended maintenance and retry-panel observation (2026-11-08)

- Trial `build/classic-forever-diagnosis-20261107/trial20261108T084210Z-a3ad882c/`
  used the same startup-scan APK, without application or native changes. A short
  UHID Escape tap was followed by a screenshot showing **Connecting**; subsequent
  screenshots show the empty login form. The interaction artifact records that
  Escape even though the capture runner's own `escapeSent` flag remains false.
- INSPECT validated the store at approximately worker +109.1 seconds; APPLY
  returned **PATCHED** and patch verification at +113.7 seconds. The first APPLY
  took 4.621 seconds. These are worker-relative timings, **not Login latency**:
  the first attempt remained autologin and no manual Login T0 was captured.
- Thirteen complete maintenance INSPECT/APPLY pairs returned **ALREADY_PATCHED**,
  with complete coverage and zero read errors. The independently captured patch
  panel displayed **PARCHEADO Y VERIFICADO** and the saved-login retry button.
  No credential-fill or retry-submit action was performed; this verifies the
  panel presentation, not the safety or success of a physical retry.
- At approximately worker +322.6 seconds, another INSPECT returned
  ALREADY_PATCHED with complete coverage, but its subsequent APPLY returned
  **INCOMPLETE / read_coverage**, `complete=false`, with two read errors. The
  existing Kotlin failure path stopped the worker and removed verified/retry
  authorization. Incomplete coverage does **not** prove the key reverted or the
  store vanished, and is not a reason to bypass the native write guards.
- The collector received 3,312 lines and retained 229 sanitized events without
  truncation or unexpected exit, including 9 FIND, 38 INSPECT and 15 APPLY starts.
  No new private Glue/auth/fatal signal was captured; realms remain
  `NO_OBSERVABLE`. One automatic visual probe failed with `ValueError`; separate
  foreground-checked form and patch-panel captures succeeded.
- The independent guard ended the trial at 480 seconds. A subsequent read-only
  check confirmed zero own-UID processes, no transient `login.txt`, and 22.12 GiB
  free; saved credentials and downloads were preserved. The local
  `verified-result-summary.json` distinguishes the successful patch from the
  later loss of verification. P2/E1, a same-process saved-login retry, realms and
  world entry remain unverified; the next discriminating login test must perform
  that explicit retry while patch verification is still valid, rather than
  merely extending passive maintenance again.

### Historical controlled saved-login validation protocol

This was the protocol before the later restoration. The successful X4 session
below used restored startup scanning and autologin, followed by an explicit
same-process credential resend. This historical procedure does not describe
that APK's launch behavior.

The next physical trial should use the explicit saved-login action rather than
the client's `login.txt` autologin. This is an acceptance procedure, **not** a
record of a completed device trial:

- Launch Classic Forever. The **Login CF** access is in the QuickMenu header on
  every tab, independently of discovery readiness. No INSPECT/APPLY starts before
  the explicit login action. Check only the
  absence of the transient login file; never read or capture its contents.
- The action has no confirmation checkbox or readiness-based UI disablement.
  It sends to the game's focused field; field/dialog recognition is not provided.
- Invoke **Enviar login y escanear** once. Its intended order is account, Tab,
  password, Enter, then the patch request. Discovery may still be pending when
  that request is latched. Collect only allowlisted control/native events;
  do not record screenshots or video while credentials might be visible.
- Distinguish the scan request, the first actual INSPECT, Enter dispatch and
  acceptance by the input API, store validation, and native patch verification.
  None alone proves client processing, server acceptance or realm/world entry.
- Input/Enter failure does not request the patch; patch-request failure after
  Enter reports that login was sent. A later explicit click does not require a
  checkbox or sequence reset. An initial authentication failure may precede
  patch verification. Use the
  existing guided retry only while the same process remains PATCHED; do not
  interpret incomplete native coverage as proof that the patch reverted.
- End the trial within its bounded collection window and verify guest shutdown
  and absence of transient credentials, preserving saved vaults and game data.
  Native memory policy remains unchanged. The original local implementation
  checkpoint below preceded installation; later UI-only device trials are
  recorded separately and do not complete this authentication procedure.

Original local implementation verification (before device deployment):

```sh
./gradlew :app:testDebugUnitTest \
  --tests 'app.gamenative.ui.screen.wow.ClassicForever*' \
  --tests 'app.gamenative.ui.screen.wow.BattleNetSignInTest' \
  --tests 'app.gamenative.ui.screen.wow.GameConfigTest' \
  :app:assembleDebug
```

- BUILD SUCCESSFUL; focused XML reports 43 tests, zero failures/errors/skips.
- Review fixes cover attempt ownership, guarded DOWN/UP with key release,
  durable timing marks, and publishing the scan request only after its phase
  is initialized. The latched wake bypasses the normal pre-inspection sleep.
- APK: `app/build/outputs/apk/modern/debug/app-modern-debug.apk`.
  SHA-256: `b3157de32747cf21aeca673b385b83a97955db5a6efc7cd0f1fc49919eb17386`.
- This validates the local flow/build, not real XServer focus, credential entry,
  patch timing after a login, or client/server authentication.

### USB/WiFi deployment and UI-only checkpoint

- At the user's request, data-preserving `adb install -r --no-incremental`
  succeeded on USB POCO X4 GT (`22041216G`, Android SDK 34) and WiFi POCO X8 Pro
  Max (`2602BPC18G`, SDK 36). The WiFi mDNS aliases refer to one physical device,
  not two installation targets.
- The user's missing-button report was reproduced on USB: the initial action
  was below the visible Tools viewport. Controls were moved above verbose
  diagnostics, kept visible while unavailable, and the warning placed after
  the action. Startup FIND logs now say **Process discovery**, not **Scan**.
- That UI build's APK SHA-256, verified against the installed APK on both
  devices, was
  `471c8b08710497bb8b3a02bd38d508e23da6c498be6e2bb2ff70409ad232d323`.
  `:app:assembleModernDebug` succeeded; this is a deployment checkpoint, not a
  claim that this hash remains the newest artifact after subsequent UI work.
- USB trials `trial20261108T102156Z-c4fce4e7` and
  `trial20261108T103057Z-39af1130`, under
  `build/classic-forever-diagnosis-20261107/`, each recorded nine FIND starts and
  **zero INSPECT/APPLY**. The second trial showed **ESPERANDO LOGIN — SIN
  PARCHEAR**, an unchecked available confirmation, and the action visible
  without scrolling but disabled before confirmation. Neither trial sent
  credentials or invoked the login action. No screenshots or raw UI dumps
  were saved.
- Both bounded USB trials ended under the independent 240-second guard. The
  second recorded 21,836,208 KiB free at timeout; an independent follow-up
  confirmed the app process and transient `login.txt` were absent. Saved
  credentials and game data were preserved.
- The later X8 touchscreen report remains distinct from this USB evidence.
  Interrupted WiFi ADB prevented a live control-state inspection; it does not
  establish which readiness prerequisite failed on that device. Real
  credential entry, patch timing, server authentication and realm entry remain
  unverified.

### Floating login overlay deployment and stalled USB trial (2026-11-08)

- Added the Spanish consolidated record [PRUEBAS_Y_PROBLEMAS.md](PRUEBAS_Y_PROBLEMAS.md),
  separating historical patch-positive evidence, current UI checks and unresolved
  authentication/touchscreen issues.
- At the user's request, the floating **Login CF** APK was installed on the WiFi
  POCO X8 Pro Max (`2602BPC18G`, SDK 36) with `-r --no-incremental`, preserving
  app data. Local and installed APK SHA-256 both equal
  `89895ca7f500fe8cb8d1f41b97b922eeb8984433bb37f83c0d7e014b91c355f8`.
  Package/version remain `app.wowforever.mali`, `2.3.3-mali.3` / 235. JNI and
  contract hashes remain unchanged from the runtime-compatible native revision.
- The installation did not launch the X8 app or send input. It does not resolve
  or verify the reported X8 touchscreen problem. Receipt:
  `build/classic-forever-diagnosis-20261107/poco-x8-pro-max-overlay-install-20261108.json`.
- USB trial `trial20261108T113314Z-8a1180dc` verified opening and closing the
  floating panel using UHID touchscreen events. The expanded lower toggle was
  partially clipped; the upper **Cerrar** remained usable. These are X4 GT
  observations, not evidence from the X8.
- The cinematic showed no visible progress after Esc and a game-area tap, while
  Wine processes remained active. Root cause is undetermined; no claim of a
  scanner fault or full Android deadlock is supported. The login action was not
  invoked. Final capture: nine FIND starts, zero INSPECT/APPLY, no measured T0
  or observable realms. Navigation events are recorded separately in `touch-*`.
- The independent guard was explicitly stopped (`host-stop`), the collector
  finalized, and absence of app/guest processes and transient `login.txt` was
  independently checked. Saved credentials and game data were preserved.

### Successful X4 login after restoration (2026-11-08)

The user confirmed successful login and identified **Choose Your Experience
Preset** as a post-login screen. The full Spanish analysis, artifact hashes,
timeline and evidence paths are in [PRUEBAS_Y_PROBLEMAS.md](PRUEBAS_Y_PROBLEMAS.md#login-conseguido-en-el-x4-análisis-y-versión-de-referencia).

- Restored the pre-optimization native resolver/scanner, rebuilt JNI, and
  restored Classic Forever saved-credential `login.txt` autologin plus automatic
  startup memory inspection in `WoWForeverScreen.kt`. Glue is diagnostic, not a
  scan prerequisite. The contract was unchanged. Multiple changes were restored
  together; this was not an isolated A/B test of an individual optimization.
- Positive APK SHA-256:
  `9665138c6b878d049c77e180c56f1aba8a07338f7704722f25bbb3ea4ba762a4`.
  An installed copy is preserved under
  `build/classic-forever-diagnosis-20261107/trial20261108T152313Z-restored-preopt/`.
- On the USB POCO X4 GT, the first attempt was followed by `INSPECT VALIDATED`
  and `APPLY PATCHED` at startup-scan +127,038 ms, then three complete
  `ALREADY_PATCHED` maintenance applies. That interval includes the cinematic;
  the final INSPECT and APPLY took 4,643 ms and 4,651 ms respectively. It is not
  a Login T0 measurement.
- A later `INCOMPLETE/read_coverage` stopped the worker. It did not undo the
  existing patch: an explicit saved-login resend on the same running game
  subsequently succeeded. The visible button sent Enter before its scan request
  was rejected by the already-finished worker; the overlay's scan error did not
  mean authentication failed.
- The verified UHID button touch was at 17:40:05 local time (UTC+01:00).
  Immediate evidence shows Connecting; the final preserved screenshot is
  `trial20261108T-current-login/post-login-experience-preset.png`. No exact client
  Login T0 or post-login transition timestamp was captured. First-attempt success
  from a fresh launch, world entry and the X8 result remain unverified.
- Optimization is paused at the user's request to analyze and record this
  working baseline. This checkpoint changed documentation and preserved existing
  evidence only; it did not change code or initiate another login.

### Automatic login and optimized startup patching (2026-11-09)

- Runtime commit `709a446` restores Classic Forever saved-credential `login.txt`
  autologin and activates scanning before launching the client. Glue remains
  diagnostic; neither its log nor a manual button is required to start patching.
  The manual in-game login/scan overlay has been removed.
- The initial `APPLY` combines inspection and patching. Native scanning uses
  overlapping 1 MiB chunks and `memchr` anchor search; maintenance validates cached
  complete stores for the same process identity instead of rescanning all memory.
- The user confirmed automatic login on the X8 with APK `2297f602…`; device logcat
  separately records `PATCHED complete=true` and `ALREADY_PATCHED`. Its captured
  `Connection.log` was empty, so it is not authentication or Login T0 evidence.
  The later no-button APK `4c38eda1…` builds and has a hash-verified HTTP download;
  installation/visual verification on the X8 is still pending after ADB disconnected.
- The current flow, retry/maintenance timing, cancellation and evidence limits are
  documented in [Funcionamiento actual del parcheo](PRUEBAS_Y_PROBLEMAS.md#funcionamiento-actual-del-parcheo).
  Earlier entries above describe historical revisions, not additional startup gates.
