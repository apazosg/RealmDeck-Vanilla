# 011 — ClassicAPI for Vanilla

VanillaFixes 1.5.3 stopped at the Invariant TSC check on the 2602BPC18G (ADB Wi-Fi, 2026-12-24). Launch `G:\WoW.exe` directly and load ClassicAPI without the timing patch.

## Design and acceptance

- [ClassicApiInstaller.kt](../../app/src/main/java/app/gamenative/ui/screen/wow/ClassicApiInstaller.kt) verifies SHA-256 before publishing [ClassicAPI 1.26.1](https://github.com/brues-code/ClassicAPI/releases/tag/v1.26.1) as `ClassicAPI.asi` and [Ultimate ASI Loader 10.1.4](https://github.com/ThirteenAG/Ultimate-ASI-Loader/releases/tag/v10.1.4) as `winmm.dll`. Reuse verified files on subsequent launches.
- [prepareVanillaLaunch](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt) selects native winmm and preserves DXVK on d3d9.
- **Verified in execution (2026-12-24, 2602BPC18G, ADB Wi-Fi):** the modern debug build installed, reached character selection and entered the world. `Logs/FrameXML.log` recorded `Loading add-on !!!ClassicAPI` and `Logs/classicapi_debug.log` recorded event table growth from 549 to 591. On-device SHA-256 values matched the pinned plugin and loader, and `d3d9.dll` matched the APK's DXVK 2.7.1 GPLAsync x32 asset. Individual third-party addons were not tested.

## Intermittent startup hang: diagnosis (2026-12-25)

Some launches hung during ClassicAPI initialization. Wine thread traces (`WINEDEBUG=thread`) and `/proc` stack dumps on the 2602BPC18G showed the emulated WoW main thread suspended inside Wine's suspend handler while holding wowbox64's dynarec critical section (`0x7AE811E8`, `wowbox64.dll` context + `0x190`) during JIT block management (`native_pass2` / `DBSwapInvalid`). ClassicAPI's `InitWorker` thread had already returned from `SuspendThread` in MinHook `Freeze` (ClassicAPI RVA `0x177fad`) and was blocked in `RtlEnterCriticalSection` on the same lock, so it could never reach `Unfreeze` / `ResumeThread`. The hang depended on whether the main thread held the dynarec lock when `Freeze` suspended it, which made it intermittent.

`ClassicApiInstaller.kt` now verifies upstream ClassicAPI 1.26.1, patches `DllMain` at file offset `0xd5ae` to jump to a trampoline at file offset `0x1d01b1` that calls `EnsureInitialized()` synchronously on the main thread instead of spawning the worker thread, and verifies the patched SHA-256 (`9760d5b49a9309e0e315c6aa2aaf8de512b06ebafb9e2bdb109b9ad5a480765c`). Calling `EnsureInitialized()` inline at the patch site reproducibly crashed under wowbox64; the trampoline avoids that crash.

**Verified in execution (2026-12-25, 2602BPC18G, ADB Wi-Fi):** five consecutive launches with the patched binary reached the login screen with 53 threads; ClassicAPI initialization returned success (`g_initResult=0`, FLS index 3). World entry and addon event logs were not retested with this build.
