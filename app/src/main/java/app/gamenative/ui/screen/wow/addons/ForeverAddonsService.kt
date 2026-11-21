package app.gamenative.ui.screen.wow.addons

import app.gamenative.R
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.gamenative.ui.screen.wow.WowClientDownloader
import app.gamenative.ui.screen.wow.migrateLegacyRealmDeckAddons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    data class UpdateFailure(val addon: ForeverAddons.Addon, val reason: String)
    data class UpdateResult(val updated: Int, val failures: List<UpdateFailure>)

    private fun store(): ForeverAddons.Store {
        if (!flavorRoot.exists() && !flavorRoot.mkdirs()) throw ForeverAddons.AddonException("io")
        if (!flavorRoot.isDirectory) throw ForeverAddons.AddonException("unsafe-root")
        return ForeverAddons.Store(flavorRoot)
    }

    suspend fun inventory(): Inventory = serializedStore {
        val store = store()
        recover(store)
        migrateLegacyRealmDeckAddons(appContext, flavorRoot)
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
            val displayName = localDisplayName(uri)
            fun progress(phase: Int) {
                val text = appContext.getString(phase)
                onProgress(if (displayName == null) text else appContext.getString(R.string.addons_dependency_progress, displayName, text))
            }
            progress(R.string.addons_import_copying)
            val input = appContext.contentResolver.openInputStream(uri) ?: throw ForeverAddons.AddonException("io")
            input.use { source -> FileOutputStream(zip).use { output ->
                source.copyTo(output)
                output.fd.sync()
            } }
            val store = store(); recover(store)
            store.installLocal(zip) {
                progress(if (it == "validating") R.string.addons_validating else R.string.addons_installing)
            }
        } finally { zip.delete() }
    }

    private fun localDisplayName(uri: Uri): String? = try {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))?.takeIf { it.isNotBlank() }
            else null
        }
    } catch (failure: Exception) {
        if (failure is CancellationException || failure is InterruptedException || Thread.currentThread().isInterrupted) throw failure
        null
    }

    suspend fun search(query: String, index: Int): ForeverAddonsApi.Search = io { ForeverAddonsApi.search(query, index) }
    suspend fun searchHub(query: String): List<ForeverWowUpApi.Project> = io { ForeverWowUpApi.search(query) }

    suspend fun updateAll(onProgress: (String) -> Unit): UpdateResult = storeMutex.withLock {
        val (store, candidates) = io {
            val store = store(); recover(store)
            store to store.list().filter {
                it.manageable && it.projectId != null && it.fileId != null && it.source in setOf("curseforge", "wowup")
            }
        }
        coroutineScope {
            data class Checked(
                val curseForge: ForeverAddonsApi.Package? = null,
                val wowUpRelease: ForeverWowUpApi.Release? = null,
                val wowUpAsset: ForeverWowUpApi.Asset? = null,
                val failure: Throwable? = null,
            )
            // Leave one backend request slot for the serial download/dependency consumer.
            val checkDispatcher = Dispatchers.IO.limitedParallelism(3)
            val checks = candidates.map { addon ->
                async {
                    try {
                        runInterruptible(checkDispatcher) {
                            if (addon.source == "curseforge") {
                                Checked(curseForge = ForeverAddonsApi.file(addon.projectId!!))
                            } else {
                                val release = ForeverWowUpApi.release(addon.projectId!!)
                                val asset = if (release.id > addon.fileId!!) ForeverWowUpApi.asset(release) else null
                                Checked(wowUpRelease = release, wowUpAsset = asset)
                            }
                        }
                    } catch (failure: Exception) {
                        if (failure is CancellationException || failure is InterruptedException || Thread.currentThread().isInterrupted) throw failure
                        Checked(failure = failure)
                    }
                }
            }
            var updated = 0
            val failures = mutableListOf<UpdateFailure>()
            for ((index, deferred) in checks.withIndex()) {
                val addon = candidates[index]
                fun batchProgress(phase: String) {
                    onProgress(appContext.getString(R.string.addons_batch_progress, index + 1, candidates.size, addon.title, phase))
                }
                fun downloadProgress(received: Long, total: Long) {
                    batchProgress(appContext.getString(R.string.addons_download_progress, formatBytes(received), formatBytes(total)))
                }
                fun updateProgress(phase: String) {
                    batchProgress(appContext.getString(if (phase == "validating") R.string.addons_validating else R.string.addons_updating))
                }
                batchProgress(appContext.getString(R.string.addons_checking_updates))
                try {
                    val check = deferred.await()
                    check.failure?.let { throw it }
                    if (addon.source == "curseforge") {
                        val metadata = check.curseForge!!
                        if (metadata.fileId <= addon.fileId!!) continue
                        io {
                            batchProgress(appContext.getString(R.string.addons_resolving_dependencies))
                            installCurseForgeUpdateDependencies(store, metadata, ::batchProgress)
                            batchProgress(appContext.getString(R.string.addons_downloading))
                            val zip = ForeverAddonsApi.download(cacheDirectory(), metadata, ::downloadProgress)
                            try {
                                store.update(zip, ForeverAddons.PackageMetadata(metadata.projectId, metadata.fileId,
                                    addon.title, metadata.name, metadata.requiredDependencies.map { it.projectId }), ::updateProgress)
                            } finally { zip.delete() }
                        }
                    } else {
                        val release = check.wowUpRelease!!
                        if (release.id <= addon.fileId!!) continue
                        val asset = check.wowUpAsset!!
                        io {
                            batchProgress(appContext.getString(R.string.addons_downloading))
                            val zip = ForeverWowUpApi.download(cacheDirectory(), asset, ::downloadProgress)
                            try {
                                store.update(zip, ForeverAddons.PackageMetadata(release.project.id, release.id,
                                    addon.title, release.name, source = "wowup"), ::updateProgress)
                            } finally { zip.delete() }
                        }
                    }
                    updated++
                } catch (failure: Exception) {
                    if (failure is CancellationException || failure is InterruptedException || Thread.currentThread().isInterrupted) throw failure
                    failures += UpdateFailure(addon, message(failure))
                    io { recover(store) }
                }
            }
            UpdateResult(updated, failures)
        }
    }

    suspend fun install(project: ForeverAddonsApi.Project, onProgress: (String) -> Unit) = serializedStore {
        val store = store(); recover(store)
        val current = store.list()
        onProgress(appContext.getString(R.string.addons_dependency_progress, project.name,
            appContext.getString(R.string.addons_resolving_dependencies)))
        val root = ForeverAddonsApi.Dependency(project.id, project.name)
        val plan = planCurseForge(project.id, null, current)
        val installed = plan.installed
        val packages = plan.packages
        plan.installedDependencies.forEach { id ->
            val existing = installed.getValue(id)
            if (!existing.enabled) {
                onProgress(appContext.getString(R.string.addons_dependency_progress, existing.title,
                    appContext.getString(R.string.addons_enabling)))
                store.setEnabled(existing.id, true)
            }
        }
        plan.order.forEach { id ->
            val existing = installed[id]
            if (existing != null) {
                return@forEach
            }
            val metadata = packages.getValue(id)
            val dependencyIds = metadata.requiredDependencies.map { it.projectId }
            val displayName = if (id == root.projectId) project.name else metadata.name
            onProgress(appContext.getString(R.string.addons_dependency_progress, displayName,
                appContext.getString(R.string.addons_downloading)))
            val zip = ForeverAddonsApi.download(cacheDirectory(), metadata) { received, total ->
                onProgress(appContext.getString(R.string.addons_dependency_progress, displayName,
                    appContext.getString(R.string.addons_download_progress, formatBytes(received), formatBytes(total))))
            }
            try {
                store.install(zip, ForeverAddons.PackageMetadata(metadata.projectId, metadata.fileId,
                    displayName, metadata.name, dependencyIds)) {
                    val phase = when (it) {
                        "validating" -> appContext.getString(R.string.addons_validating)
                        else -> appContext.getString(R.string.addons_installing)
                    }
                    onProgress(appContext.getString(R.string.addons_dependency_progress, displayName, phase))
                }
            } finally { zip.delete() }
        }
    }

    suspend fun installHub(project: ForeverWowUpApi.Project, onProgress: (String) -> Unit) = serializedStore {
        val store = store(); recover(store)
        if (store.list().any { it.source == "wowup" && it.projectId == project.id })
            throw ForeverAddons.AddonException("conflict")
        onProgress(appContext.getString(R.string.addons_dependency_progress, project.name,
            appContext.getString(R.string.addons_updating)))
        val release = ForeverWowUpApi.release(project)
        onProgress(appContext.getString(R.string.addons_dependency_progress, project.name,
            appContext.getString(R.string.addons_downloading)))
        val asset = ForeverWowUpApi.asset(release)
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

    private data class CurseForgePlan(
        val installed: Map<Long, ForeverAddons.Addon>,
        val packages: Map<Long, ForeverAddonsApi.Package>,
        val order: List<Long>,
        val installedDependencies: Set<Long>,
    )

    private fun planCurseForge(
        rootId: Long,
        seededRoot: ForeverAddonsApi.Package?,
        current: List<ForeverAddons.Addon>,
    ): CurseForgePlan {
        val installed = current.filter { it.source == "curseforge" && it.projectId != null }.associateBy { it.projectId!! }
        val packages = linkedMapOf<Long, ForeverAddonsApi.Package>()
        val edges = mutableMapOf<Long, List<Long>>()
        val installedDependencies = linkedSetOf<Long>()
        val pending = ArrayDeque<Long>().apply { addLast(rootId) }
        while (pending.isNotEmpty()) {
            val id = pending.removeFirst()
            if (id in packages || id in installed && id != rootId) continue
            val pkg = if (id == rootId && seededRoot != null) seededRoot else ForeverAddonsApi.file(id)
            packages[id] = pkg
            edges[id] = pkg.requiredDependencies.mapNotNull { dep ->
                if (dep.projectId in installed && (dep.projectId != rootId || seededRoot == null)) {
                    installedDependencies += dep.projectId
                    null
                } else dep.projectId
            }
            pkg.requiredDependencies.forEach { dep ->
                if ((dep.projectId !in installed || dep.projectId == rootId) && dep.projectId !in packages)
                    pending.addLast(dep.projectId)
            }
        }
        val remaining = edges.mapValues { it.value.toMutableSet() }.toMutableMap()
        val ready = ArrayDeque<Long>().apply { edges.forEach { (id, deps) -> if (deps.isEmpty()) addLast(id) } }
        val order = mutableListOf<Long>()
        while (ready.isNotEmpty()) {
            val done = ready.removeFirst(); order += done
            remaining.forEach { (id, deps) -> if (deps.remove(done) && deps.isEmpty()) ready.addLast(id) }
        }
        if (order.size != packages.size) throw ForeverAddons.AddonException("dependency-cycle")
        if (rootId in installed && seededRoot == null) installedDependencies += rootId
        return CurseForgePlan(installed, packages, order, installedDependencies)
    }

    private fun installCurseForgeUpdateDependencies(
        store: ForeverAddons.Store,
        root: ForeverAddonsApi.Package,
        onProgress: (String) -> Unit,
    ) {
        val rootId = root.projectId
        val plan = planCurseForge(rootId, root, store.list())
        val packages = plan.packages
        val installed = plan.installed
        val dependencyIdsToEnable = buildSet {
            if (installed.getValue(rootId).enabled) addAll(plan.installedDependencies)
            plan.order.filter { it != rootId && it !in installed }.forEach { id ->
                packages.getValue(id).requiredDependencies.mapNotNullTo(this) { dep ->
                    dep.projectId.takeIf { it in installed }
                }
            }
        }
        dependencyIdsToEnable.mapNotNull { installed[it] }
            .distinctBy { it.id }.filterNot { it.enabled }.forEach { dependency ->
                onProgress(appContext.getString(R.string.addons_dependency_progress, dependency.title,
                    appContext.getString(R.string.addons_enabling)))
                store.setEnabled(dependency.id, true)
            }
        plan.order.filter { it != rootId }.forEach { id ->
            if (id in installed) return@forEach
            val pkg = packages.getValue(id)
            val name = pkg.name
            onProgress(appContext.getString(R.string.addons_dependency_progress, name, appContext.getString(R.string.addons_downloading)))
            val zip = ForeverAddonsApi.download(cacheDirectory(), pkg) { received, total ->
                onProgress(appContext.getString(R.string.addons_dependency_progress, name,
                    appContext.getString(R.string.addons_download_progress, formatBytes(received), formatBytes(total))))
            }
            try {
                store.install(zip, ForeverAddons.PackageMetadata(pkg.projectId, pkg.fileId, name, pkg.name,
                    pkg.requiredDependencies.map { it.projectId })) { phase ->
                    onProgress(appContext.getString(R.string.addons_dependency_progress, name,
                        appContext.getString(if (phase == "validating") R.string.addons_validating else R.string.addons_installing)))
                }
            } finally { zip.delete() }
        }
    }

    fun message(failure: Throwable): String {
        val key = when (failure) {
            is ForeverAddons.AddonException -> when (failure.code) {
                "dependency-missing" -> R.string.addons_error_dependency
                "dependency-cycle" -> R.string.addons_error_dependency_cycle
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
