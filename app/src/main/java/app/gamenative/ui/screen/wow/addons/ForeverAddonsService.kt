package app.gamenative.ui.screen.wow.addons

import app.gamenative.R
import android.content.Context
import android.net.Uri
import app.gamenative.ui.screen.wow.WowClientDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

internal class ForeverAddonsService(context: Context, gamePath: String) {
    private val appContext = context.applicationContext
    private val flavorRoot = File(gamePath, WowClientDownloader.FLAVOR_DIR)
    private val cache = File(appContext.cacheDir, "forever-addons")
    private val storeMutex = storeMutexes.computeIfAbsent(flavorRoot.canonicalPath) { Mutex() }

    data class Inventory(val addons: List<ForeverAddons.Addon>, val destination: String)

    private fun store(): ForeverAddons.Store {
        if (!flavorRoot.exists() && !flavorRoot.mkdirs()) throw ForeverAddons.AddonException("io")
        if (!flavorRoot.isDirectory) throw ForeverAddons.AddonException("unsafe-root")
        return ForeverAddons.Store(flavorRoot)
    }

    suspend fun inventory(): Inventory = serializedStore {
        val store = store()
        if (store.hasPendingTransaction()) store.recover()
        Inventory(store.list(), File(flavorRoot, "Interface/AddOns").absolutePath)
    }

    suspend fun setEnabled(addon: ForeverAddons.Addon, enabled: Boolean) = serializedStore {
        val store = store(); recover(store); store.setEnabled(addon.id, enabled)
    }

    suspend fun uninstall(addon: ForeverAddons.Addon) = serializedStore {
        val store = store(); recover(store); store.uninstall(addon.id)
    }

    suspend fun installLocal(uri: Uri, onProgress: (String) -> Unit) = serializedStore {
        val directory = cacheDirectory()
        val zip = File.createTempFile("local-addon-", ".zip", directory)
        try {
            val input = appContext.contentResolver.openInputStream(uri) ?: throw ForeverAddons.AddonException("io")
            input.use { source -> FileOutputStream(zip).use { output ->
                onProgress(appContext.getString(R.string.addons_import_copying))
                source.copyTo(output)
                output.fd.sync()
            } }
            val store = store(); recover(store)
            store.installLocal(zip) {
                onProgress(when (it) {
                    "validating" -> appContext.getString(R.string.addons_validating)
                    else -> appContext.getString(R.string.addons_installing)
                })
            }
        } finally { zip.delete() }
    }

    suspend fun search(query: String, index: Int): ForeverAddonsApi.Search = io { ForeverAddonsApi.search(query, index) }
    suspend fun searchHub(query: String): List<ForeverWowUpApi.Project> = io { ForeverWowUpApi.search(query) }

    suspend fun install(project: ForeverAddonsApi.Project, onProgress: (String) -> Unit) = serializedStore {
        val store = store(); recover(store)
        val metadata = ForeverAddonsApi.file(project.id)
        val current = store.list()
        if (current.any { it.source == "curseforge" && it.projectId == project.id })
            throw ForeverAddons.AddonException("conflict")
        val missing = metadata.requiredDependencies.filter { dep -> current.none {
            it.source == "curseforge" && it.projectId == dep.projectId && it.enabled
        } }
        if (missing.isNotEmpty()) throw ForeverAddons.AddonException("dependency-missing")
        val zip = ForeverAddonsApi.download(cacheDirectory(), metadata) { received, total ->
            onProgress(appContext.getString(R.string.addons_download_progress, formatBytes(received), formatBytes(total)))
        }
        try {
            store.install(zip, ForeverAddons.PackageMetadata(metadata.projectId, metadata.fileId,
                project.name, metadata.name, metadata.requiredDependencies.map { it.projectId })) {
                onProgress(when (it) {
                    "validating" -> appContext.getString(R.string.addons_validating)
                    else -> appContext.getString(R.string.addons_installing)
                })
            }
        } finally { zip.delete() }
    }

    suspend fun installHub(project: ForeverWowUpApi.Project, onProgress: (String) -> Unit) = serializedStore {
        val store = store(); recover(store)
        if (store.list().any { it.source == "wowup" && it.projectId == project.id })
            throw ForeverAddons.AddonException("conflict")
        val asset = ForeverWowUpApi.asset(ForeverWowUpApi.release(project))
        val zip = ForeverWowUpApi.download(cacheDirectory(), asset) { received, total ->
            onProgress(appContext.getString(R.string.addons_download_progress, formatBytes(received), formatBytes(total)))
        }
        try {
            store.install(zip, ForeverAddons.PackageMetadata(project.id, asset.release.id,
                project.name, asset.release.name, source = "wowup")) {
                onProgress(when (it) {
                    "validating" -> appContext.getString(R.string.addons_validating)
                    else -> appContext.getString(R.string.addons_installing)
                })
            }
        } finally { zip.delete() }
    }

    fun message(failure: Throwable): String {
        val key = when (failure) {
            is ForeverAddons.AddonException -> when (failure.code) {
                "dependency-missing" -> R.string.addons_error_dependency
                "compatibility-unverified" -> R.string.addons_error_compatibility
                "conflict" -> R.string.addons_error_conflict
                "archive" -> R.string.addons_error_archive
                "unknown-folder" -> R.string.addons_error_unknown_folder
                "unsafe-root", "unsafe-path", "unsafe-folder", "unsafe-state" -> R.string.addons_error_storage
                else -> R.string.addons_error_generic
            }
            is ForeverAddonsApi.ApiException -> when (failure.code) {
                "service-not-configured" -> R.string.addons_error_cf_unconfigured
                "access-unavailable" -> R.string.addons_error_cf_access
                "rate-limited" -> R.string.addons_error_cf_rate
                "no-compatible-file", "compatibility-unverified" -> R.string.addons_error_compatibility
                "distribution-disabled" -> R.string.addons_error_cf_distribution
                "download-invalid", "invalid-response" -> R.string.addons_error_download_invalid
                "upstream-timeout" -> R.string.addons_error_timeout
                else -> R.string.addons_error_generic
            }
            is ForeverWowUpApi.HubException -> when (failure.code) {
                "archive-too-large" -> R.string.addons_error_hub_size
                "integrity-unavailable" -> R.string.addons_error_hub_integrity
                "compatibility-unverified", "no-compatible-file" -> R.string.addons_error_compatibility
                "unsupported-source" -> R.string.addons_error_hub_source
                "download-invalid" -> R.string.addons_error_download_invalid
                else -> R.string.addons_error_generic
            }
            else -> R.string.addons_error_generic
        }
        return appContext.getString(key)
    }

    private fun recover(store: ForeverAddons.Store) { if (store.hasPendingTransaction()) store.recover() }
    private fun cacheDirectory(): File = cache.apply {
        if (!exists() && !mkdirs()) throw ForeverAddons.AddonException("io")
        if (!isDirectory) throw ForeverAddons.AddonException("io")
    }
    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { runInterruptible { block() } }
    private suspend fun <T> serializedStore(block: () -> T): T = storeMutex.withLock { io(block) }
    private fun formatBytes(value: Long): String = if (value < 1024) "$value B" else
        "%.1f MiB".format(java.util.Locale.ROOT, value / 1024.0 / 1024.0)

    private companion object {
        val storeMutexes = ConcurrentHashMap<String, Mutex>()
    }
}
