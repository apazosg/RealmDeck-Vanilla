# Forever patcher native bridge

MIT-licensed native-only port of RealmDeck's audited `forever-patcher` core and production JNI path (reference revision `3550e371ddcccd96937518f64e7d04b59774fb1d`). JNI exports are `com.wowforever.launcher.ForeverPatchBridge.findOwnedGameProcesses(String)` and `inspectOwnedGame(int,long,String,String,boolean)`; load library `forever_patcher_jni`.

The production contract is embedded and compared byte-for-byte with the supplied contract file. The bridge only inspects launcher-owned descendants with matching UID and exact executable/PE identity, pins process start ticks and proc memory, limits scans and requires complete coverage, and writes only the 32-byte target key in validated private anonymous mappings. It revalidates before writing, reads back, and serializes applies. It has no general memory-write API, root path, or signal behavior.

Build using `tools/build_forever_patcher.sh [destination]`; Android NDK may be selected with `ANDROID_NDK_HOME` or `ANDROID_HOME` (or repository `local.properties`). The script uses Cargo.lock with `--locked` and emits 16-KiB maximum ELF load alignment.

The contract supports measured client builds through `1.60.1.70009`; the observed `1.60.1.70862` is not added. Its static binary lacking known/replacement key bytes does not establish runtime incompatibility; guarded dynamic inspection determines whether the expected store exists. Server protocol compatibility is unverified. Contract public keys are server trust keys, not user credentials.

## BL-006 — Registro de construcción JNI

Al continuar los elementos pendientes se acuerda registrar una construcción limpia local y su toolchain, sin cambiar el selector NDK, dependencias, biblioteca empaquetada ni APK. Aceptación: target inicialmente vacío, build `--locked`, identificación del compilador/linker y comprobación del ELF ARM64, alineación y exports JNI frente al bridge Kotlin; carga y flujo Android se distinguen de esa evidencia estática.

Enfoque: invocar Cargo con los parámetros de compilación de `tools/build_forever_patcher.sh` y un `CARGO_TARGET_DIR` temporal nuevo. No se ejecuta la copia final del script: su origen está fijado a `native/forever-patcher/target/` y no respeta el target temporal. No se modifica ese script. Se conserva el NDK que elegiría su selector actual y se usa la caché Cargo offline; no es un bootstrap sin cachés ni una prueba entre hosts.

### Entorno y comando verificados

- Host: Linux `7.0.0-43-generic`, x86_64; Rust host `x86_64-unknown-linux-gnu`.
- Rust `1.98.1` (`48a229cea`, LLVM `22.1.8`); Cargo `1.98.1` (`797e8a9bc`).
- SDK `/home/adrian/android-sdk`; NDK **28.2.13676358**, sin variables NDK explícitas, el mayor instalado que seleccionaría el script. No se cambia la declaración NDK de Gradle ni el NDK 24 de otros componentes.
- Linker `aarch64-linux-android24-clang`: Android clang `19.0.1`, build `13624864`, revisión `97a699bf4812a18fb657c2779f5296a4ab2694d2`.
- `RUSTFLAGS` heredado vacío; target Cargo inicialmente inexistente. Se usaron fuentes del árbol de trabajo, incluidos los cambios previos, no una copia limpia del commit HEAD.

Desde la raíz del repositorio:

```bash
export PATH="$HOME/.cargo/bin:$PATH"
RUN="$(mktemp -d /tmp/opencode/bl006.XXXXXX)"
NDK=/home/adrian/android-sdk/ndk/28.2.13676358
LLVM="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CARGO_TARGET_DIR="$RUN/target" CARGO_NET_OFFLINE=true \
CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$LLVM/aarch64-linux-android24-clang" \
RUSTFLAGS="${RUSTFLAGS:-} -C link-arg=-Wl,-z,max-page-size=16384" \
cargo build --manifest-path native/forever-patcher/Cargo.toml \
  --locked --release --target aarch64-linux-android
```

**Verificado en ejecución:** salida 0, `Finished release ... in 8.66s`; una advertencia `unused_mut` en código existente, sin corregirla fuera de alcance. Artefacto nuevo: `/tmp/opencode/bl006.mgPmfY/target/aarch64-linux-android/release/libforever_patcher_jni.so`, **827656 bytes**, SHA-256 `1d2f76e7bcc3af7a0efd562c574d5a25e84fbeca8218732e34ba53c042ab8dbf`. Logs íntegros de entorno, build y ELF y hash en `/tmp/opencode/bl006.mgPmfY/` (`environment.log`, `build.log`, `elf.log`, `artifact.sha256`).

`llvm-readelf -h -l -d --dyn-syms` confirmó ELF64, tipo DYN, máquina AArch64, cuatro segmentos `LOAD` alineados a `0x4000` y dependencias `libdl.so`/`libc.so`. Ambos exports `Java_com_wowforever_launcher_ForeverPatchBridge_findOwnedGameProcesses` e `inspectOwnedGame` están definidos. **Inspección estática:** nombres y tipos de parámetros/retorno corresponden al [bridge Kotlin](../../app/src/main/java/com/wowforever/launcher/ForeverPatchBridge.kt#L3-L15) y las [funciones Rust](src/production.rs#L1133-L1159).

**Límites de la primera fase:** el registro de toolchain/construcción local no certificaba reproducción entre hosts. Todavía no se había comprobado directamente la carga JNI ni el flujo Android. No se modificaron la biblioteca empaquetada, la APK, el selector, dependencias o fuentes nativas. La identidad con la biblioteca de la APK existente y la prueba Android posterior se registran a continuación, corrigiendo la afirmación inicial de que se trataba de un binario distinto no incluido en ella.

### Verificación Android autorizada posteriormente

Tras «hazlo» se autoriza confirmar el build, el contenido JNI de la APK y la carga/flujo Classic Forever en el dispositivo conectado. Aceptación: identificar exactamente APK y biblioteca, instalar como actualización conservando datos si es necesario, y registrar los resultados nativos reales sin confundir descubrimiento con aplicación del parche ni con autenticación del servidor.

**Corrección del registro anterior:** al comparar los archivos se comprobó que tanto la biblioteca ya presente en `app/src/main/jniLibs/arm64-v8a/` como la entrada `lib/arm64-v8a/libforever_patcher_jni.so` de la APK anterior tienen los mismos **827656 bytes y SHA-256 `1d2f76e7bcc3af7a0efd562c574d5a25e84fbeca8218732e34ba53c042ab8dbf`** que la construcción aislada. Por tanto no era correcto afirmar que la APK no contenía ese JNI: el artefacto recompilado resultó idéntico. No se sustituye innecesariamente la biblioteca ni se cambian fuentes o dependencias.

**Build confirmado:** `./gradlew --offline :app:assembleModernDebug` terminó `BUILD SUCCESSFUL in 1s`, con sus 41 tareas actualizadas; no necesitó regenerar un APK diferente. Archivo: `app/build/outputs/apk/modern/debug/app-modern-debug.apk`, **245223823 bytes**, SHA-256 `cfd10a8a4995a9e6f5bd2244e168333398e104cb7b958c5989f7a586a7a0fd67`. Log: `/tmp/opencode/bl006-apk-build.log`.

**Verificado en Android (2026-11-12):** dispositivo `22041216G`/`xaga`, ARM64, Android 14/API 34, páginas de 4096 bytes. El APK instalado antes de la prueba tenía un hash distinto; `adb install -r` actualizó la app correctamente, sin desinstalar ni borrar sus datos. Se comprobó por SHA-256 que el APK instalado coincide con el local y que la biblioteca realmente cargada coincide con la construcción aislada. `/proc/13307/maps` contiene sus cuatro segmentos.

Al iniciar la aplicación se ejecutó el flujo Classic Forever configurado. Los logs del mismo proceso registraron:

- `20:23:20.791`: `phase=find status=VALIDATED`, prueba de carga y ejecución de `findOwnedGameProcesses`, no de parche aplicado.
- `20:23:20.803`: `phase=apply status=NOT_FOUND errorKind=store_not_found`, `readBytes=32911481`, `readErrors=0`, `complete=true`; confirma ejecución real de `inspectOwnedGame`.
- En los reintentos aparecieron `NOT_FOUND/store_not_found` e `INCOMPLETE/read_coverage`; no se registró `PATCHED` ni `ALREADY_PATCHED`.
- `20:23:32.393`: el worker informó que el proceso del juego se había cerrado antes de verificar el parche; después se recibió `onGuestProgramTerminated` y se volvió al launcher.

**Resultado del intento por ADB:** construcción, empaquetado existente y carga/llamadas JNI **verificados**. La comprobación funcional de ese intento **no fue satisfactoria**; no se establece aquí la causa de la salida del cliente ni una incompatibilidad del JNI o del servidor. Ese intento tampoco acredita autenticación o sesión de juego. No se cambiaron código, driver o cliente ni se actualizó el juego.

Evidencia local: `/tmp/opencode/bl006-device-install.log`, `bl006-device-launch.log`, `bl006-device-native.log`, `bl006-device-jni-maps.log`, `bl006-device-outcome.log` y `bl006-device-result.json`. La captura temporal `/sdcard/bl006-window.xml` se retiró del dispositivo al terminar. Por sí solos, estos resultados no confirmaban el parcheo satisfactorio.

### Confirmación del usuario y cierre BL-006

**Reportado posteriormente por el usuario:** ante la pregunta «Con ese APK de las 18, ¿llegaste a ver confirmado el parche de Classic Forever?», respondió **«Sí, parche confirmado»**. Se refiere a la APK existente que ya había probado; no se generó una versión funcional diferente. No indicó modelo ni detalles adicionales de esa prueba, por lo que no se le atribuyen los datos del ensayo ADB.

**BL-006 completado en su alcance:** construcción limpia/toolchain, ELF y carga/llamadas JNI verificados directamente, y confirmación funcional del parche reportada por el usuario. El intento fallido por ADB permanece registrado sin reinterpretarlo como éxito ni dar su causa por resuelta. No se certifican compatibilidad universal, todas las versiones del cliente, autenticación del servidor o sesión in-game. No es necesario modificar Android ni regenerar una APK sin cambios para cerrar este punto.
