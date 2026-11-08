# Forever patcher native bridge

MIT-licensed native-only port of RealmDeck's audited `forever-patcher` core and production JNI path (reference revision `3550e371ddcccd96937518f64e7d04b59774fb1d`). JNI exports are `com.wowforever.launcher.ForeverPatchBridge.findOwnedGameProcesses(String)` and `inspectOwnedGame(int,long,String,String,boolean)`; load library `forever_patcher_jni`.

The production contract is embedded and compared byte-for-byte with the supplied contract file. The bridge only inspects launcher-owned descendants with matching UID and exact executable/PE identity, pins process start ticks and proc memory, limits scans and requires complete coverage, and writes only the 32-byte target key in validated private anonymous mappings. It revalidates before writing, reads back, and serializes applies. It has no general memory-write API, root path, or signal behavior.

Build using `tools/build_forever_patcher.sh [destination]`; Android NDK may be selected with `ANDROID_NDK_HOME` or `ANDROID_HOME` (or repository `local.properties`). The script uses Cargo.lock with `--locked` and emits 16-KiB maximum ELF load alignment.

The contract supports measured client builds through `1.60.1.70009`; the observed `1.60.1.70862` is not added. Its static binary lacking known/replacement key bytes does not establish runtime incompatibility; guarded dynamic inspection determines whether the expected store exists. Server protocol compatibility is unverified. Contract public keys are server trust keys, not user credentials.
