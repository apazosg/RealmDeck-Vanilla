package app.gamenative.ui.screen.wow

import android.content.Context
import java.io.File

internal const val HD_MODE_KEY = "hd_mode"
internal const val HD_HELPER_KEY = "hd_helper"

internal fun updateHdTelemetry(context: Context, gameRoot: File) {
    val store = File(File(gameRoot, "Data"), ".realmdeck-hd")
    val mode = when {
        File(store, "ULTRA").isFile -> "ultra"
        File(store, "STANDARD").isFile -> "standard"
        else -> "off"
    }
    val helper = HdToggleInstaller(gameRoot).let { installer ->
        when {
            !installer.file.exists() -> "missing"
            runCatching { installer.installed() }.getOrDefault(false) -> "ok"
            else -> "invalid"
        }
    }
    context.getSharedPreferences("vanilla", Context.MODE_PRIVATE).edit()
        .putString(HD_MODE_KEY, mode)
        .putString(HD_HELPER_KEY, helper)
        .apply()
}

internal fun readHdTelemetry(context: Context): Map<String, String> {
    val prefs = context.getSharedPreferences("vanilla", Context.MODE_PRIVATE)
    return mapOf(
        HD_MODE_KEY to (prefs.getString(HD_MODE_KEY, null) ?: "off"),
        HD_HELPER_KEY to (prefs.getString(HD_HELPER_KEY, null) ?: "missing"),
    )
}
