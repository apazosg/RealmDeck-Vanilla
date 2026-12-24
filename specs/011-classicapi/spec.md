# 011 — ClassicAPI for Vanilla

VanillaFixes 1.5.3 stopped at the Invariant TSC check on the 2602BPC18G (ADB Wi-Fi, 2026-12-24). Launch `G:\WoW.exe` directly and load ClassicAPI without the timing patch.

## Design and acceptance

- [ClassicApiInstaller.kt](../../app/src/main/java/app/gamenative/ui/screen/wow/ClassicApiInstaller.kt) verifies SHA-256 before publishing [ClassicAPI 1.26.1](https://github.com/brues-code/ClassicAPI/releases/tag/v1.26.1) as `ClassicAPI.asi` and [Ultimate ASI Loader 10.1.4](https://github.com/ThirteenAG/Ultimate-ASI-Loader/releases/tag/v10.1.4) as `winmm.dll`. Reuse verified files on subsequent launches.
- [prepareVanillaLaunch](../../app/src/main/java/app/gamenative/ui/screen/wow/WowLaunchPreparation.kt) selects native winmm and preserves DXVK on d3d9.
- **Verified in execution (2026-12-24, 2602BPC18G, ADB Wi-Fi):** the modern debug build installed, reached character selection and entered the world. `Logs/FrameXML.log` recorded `Loading add-on !!!ClassicAPI` and `Logs/classicapi_debug.log` recorded event table growth from 549 to 591. On-device SHA-256 values matched the pinned plugin and loader, and `d3d9.dll` matched the APK's DXVK 2.7.1 GPLAsync x32 asset. Individual third-party addons were not tested.
