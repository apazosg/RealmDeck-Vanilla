package com.wowforever.launcher

/** JNI interface implemented by the separately-built forever_patcher_jni library. */
object ForeverPatchBridge {
    init { System.loadLibrary("forever_patcher_jni") }

    @JvmStatic external fun findOwnedGameProcesses(executablePath: String): String

    @JvmStatic external fun inspectOwnedGame(
        pid: Int,
        startTicks: Long,
        executablePath: String,
        contractPath: String,
        apply: Boolean,
    ): String
}
