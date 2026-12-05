package app.gamenative.ui.screen.wow

import app.gamenative.utils.Net
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Inflater
import timber.log.Timber
import app.gamenative.utils.LocaleHelper
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn

internal fun classicForeverDowngradeTarget(
    localBuild: String?,
    snapshot: ClassicForeverStatusSnapshot?,
    now: Long = System.currentTimeMillis(),
): String? {
    val local = localBuild?.let(::normalizeClassicBuild) ?: return null
    if (snapshot?.isCurrent(now) != true || snapshot.feed.buildAdmission(local) != BuildAdmission.NOT_ANNOUNCED) return null
    return snapshot.feed.clientBuilds.orEmpty()
        .mapNotNull { raw -> raw.let(::normalizeClassicBuild) }
        .distinct()
        .filter { compareClassicBuilds(it, local) < 0 }
        .maxWithOrNull(Comparator(::compareClassicBuilds))
}

private fun compareClassicBuilds(left: String, right: String): Int {
    val a = normalizeClassicBuild(left)!!.split('.')
    val b = normalizeClassicBuild(right)!!.split('.')
    for (i in 0..3) {
        val aa = a[i]
        val bb = b[i]
        val comparison = when {
            aa.length != bb.length -> aa.length.compareTo(bb.length)
            else -> aa.compareTo(bb)
        }
        if (comparison != 0) return comparison
    }
    return 0
}

object WowClientDownloader {
    const val FLAVOR_DIR = "_forever_"
    const val EXE_NAME = "Wow-ARM64.exe"
    const val TARGET_PRODUCT = "wowf"
    const val BUILD_INFO = ".build.info"

    // The pre-release beta. Its Data/ archives are shared with the full release, so beta installs upgrade in place.
    const val LEGACY_FLAVOR_DIR = "_classic_beta_"
    const val LEGACY_PRODUCT = "wow_classic_beta"
    private const val PLATFORM_ARCH = "arm64"
    private const val EXCLUDED_ARCH = "x86_64"
    private const val PATCH_URL = "http://us.patch.battle.net:1119/$TARGET_PRODUCT"
    private const val DEFAULT_CDN_PATH = "tpr/wow"
    private val DEFAULT_CDN_HOSTS = listOf("level3.blizzard.com", "us.cdn.blizzard.com")
    private val SECURE_CDN_HOSTS = listOf("level3.ssl.blizzard.com", "us.cdn.blizzard.com")
    private const val HISTORY_URL = "https://blizztrack.com/api/manifest/wowf"
    private const val INDEX_DOWNLOAD_THREADS = 8
    private val BUILD_INFO_HEADER = listOf(
        "Branch!STRING:0", "Active!DEC:1", "Build Key!HEX:16", "CDN Key!HEX:16", "Install Key!HEX:16", "IM Size!DEC:4",
        "CDN Path!STRING:0", "CDN Hosts!STRING:0", "CDN Servers!STRING:0", "Tags!STRING:0", "Armadillo!STRING:0",
        "Last Activated!STRING:0", "Version!STRING:0", "KeyRing!HEX:16", "Product!STRING:0",
    ).joinToString("|")
    private val EU_COUNTRIES = setOf(
        "AT", "BE", "BG", "CH", "CY", "CZ", "DE", "DK", "EE", "ES", "FI", "FR", "GB", "GR", "HR", "HU", "IE", "IS", "IT",
        "LT", "LU", "LV", "MT", "NL", "NO", "PL", "PT", "RO", "RU", "SE", "SI", "SK", "UA", "TR",
    )

    private val patchHttp by lazy {
        Net.http.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    data class VersionCheckResult(
        val localVersion: String,
        val remoteVersion: String,
        val isOutdated: Boolean,
        val remoteBuildConfig: String = "",
        val remoteCdnConfig: String = "",
        val remoteCdnHosts: List<String> = emptyList(),
        val remoteCdnPath: String = DEFAULT_CDN_PATH,
        val remoteCdnServers: List<String> = emptyList(),
        val remoteInstallKey: String = "",
        val remoteInstallSize: String = "",
    )

    fun readBuildInfo(buildInfo: File): Map<String, String>? =
        runCatching { activeBuild(buildInfo) }.getOrNull()

    /** Reads only an unambiguous local wowf version; unlike [checkVersion], this never contacts Blizzard. */
    fun readClassicForeverBuild(buildInfo: File): String? = runCatching {
        val rows = parsePsv(buildInfo.readText())
        classicForeverBuildRow(rows)?.let { rows[it]["Version"]?.let(::normalizeClassicBuild) }
    }.getOrNull()

    private fun classicForeverBuildRow(rows: List<Map<String, String>>): Int? {
        val wowf = rows.indices.filter { rows[it]["Product"] == TARGET_PRODUCT }
        val active = wowf.filter { rows[it]["Active"] == "1" }
        return when {
            active.size == 1 -> active.single()
            wowf.size == 1 && rows.size == 1 && rows.single()["Active"] != "0" -> wowf.single()
            else -> null
        }
    }

    fun installedProducts(buildInfo: File): Set<String> =
        runCatching { parsePsv(buildInfo.readText()).mapNotNull { it["Product"] }.toSet() }.getOrDefault(emptySet())

    fun olderClientVersions(installedVersion: String): Flow<List<String>> = channelFlow {
        val installed = normalizeClassicBuild(installedVersion) ?: return@channelFlow
        val context = currentCoroutineContext()
        val versions = mutableSetOf<String>()
        walkHistory(checkActive = { context.ensureActive() }) { entries ->
            entries.map { it.version }
                .filter { compareClassicBuilds(it, installed) < 0 }
                .forEach(versions::add)
            trySend(versions.sortedWith(Comparator(::compareClassicBuilds).reversed()))
            false
        }
    }.flowOn(Dispatchers.IO).buffer(Channel.CONFLATED)

    fun checkVersion(gameRoot: File): VersionCheckResult? {
        val row = runCatching { activeBuild(File(gameRoot, BUILD_INFO)) }.getOrElse {
            Timber.w(it, "checkVersion: no readable $BUILD_INFO in $gameRoot")
            return null
        }
        val product = row["Product"]?.takeIf { it.isNotBlank() } ?: TARGET_PRODUCT
        if (product != TARGET_PRODUCT) {
            Timber.w("checkVersion: wrong product '$product', expected '$TARGET_PRODUCT'")
            return null
        }
        val localVersion = row["Version"] ?: run {
            Timber.w("checkVersion: row has no Version")
            return null
        }
        val localBuildKey = row["Build Key"] ?: run {
            Timber.w("checkVersion: row has no Build Key")
            return null
        }

        val remote = fetchRemote(row) ?: return null
        val remoteVersionComparison = runCatching { compareClassicBuilds(remote.remoteVersion, localVersion) }.getOrNull()
        val isOutdated = (remoteVersionComparison == null || remoteVersionComparison >= 0) &&
            (localVersion != remote.remoteVersion ||
                (remote.remoteBuildConfig.isNotBlank() && localBuildKey != remote.remoteBuildConfig))
        Timber.i("checkVersion: localVersion=$localVersion, remoteVersion=${remote.remoteVersion}, isOutdated=$isOutdated")
        return remote.copy(localVersion = localVersion, isOutdated = isOutdated)
    }

    private fun fetchRemote(localRow: Map<String, String>? = null): VersionCheckResult? {
        val versions = runCatching { fetchText("$PATCH_URL/versions") }.getOrElse {
            Timber.w(it, "fetchRemote: http call failed")
            return null
        } ?: run {
            Timber.w("fetchRemote: response body is null or unsuccessful")
            return null
        }
        val remoteRow = parsePsv(versions).firstOrNull()
            ?: run {
                Timber.w("fetchRemote: no remote row in $versions")
                return null
            }
        val remoteVersion = remoteRow["VersionsName"] ?: remoteRow["VersionName"] ?: remoteRow["Version"]
            ?: run {
                Timber.w("fetchRemote: no remoteVersion in $remoteRow")
                return null
            }

        val cdns = runCatching { fetchText("$PATCH_URL/cdns") }.getOrNull()?.let(::parsePsv).orEmpty()
        val cdnsRow = cdns.firstOrNull { it["Name"] == "us" } ?: cdns.firstOrNull()

        return VersionCheckResult(
            localVersion = "",
            remoteVersion = remoteVersion,
            isOutdated = true,
            remoteBuildConfig = remoteRow["BuildConfig"].orEmpty(),
            remoteCdnConfig = remoteRow["CDNConfig"].orEmpty(),
            remoteCdnHosts = (cdnsRow?.get("Hosts") ?: localRow?.get("CDN Hosts"))?.let(::splitHosts) ?: DEFAULT_CDN_HOSTS,
            remoteCdnPath = cdnsRow?.get("Path") ?: localRow?.get("CDN Path") ?: DEFAULT_CDN_PATH,
            remoteCdnServers = (cdnsRow?.get("Servers") ?: localRow?.get("CDN Servers"))?.let(::splitHosts).orEmpty(),
        )
    }

    /**
     * Sets up the full-release client in [gameRoot]: an empty folder for a new install, or a beta install that is upgraded
     * in place. Downloads the build configs, archive indexes and ARM64 client, then adds the [TARGET_PRODUCT] row to
     * [BUILD_INFO] last, so an interrupted install is simply resumed the next time. Game assets that aren't on disk yet
     * are streamed from the CDN by the game client while playing.
     */
    fun install(gameRoot: File, onStatus: (String) -> Unit) {
        onStatus(localize("Checking the latest World of Warcraft build...", "Comprobando la última versión de World of Warcraft..."))
        val target = fetchRemote() ?: throw IOException(localize("Couldn't reach Blizzard's patch server. Check your connection.", "No se pudo conectar con el servidor de parches de Blizzard. Comprueba tu conexión."))
        check(target.remoteBuildConfig.isNotBlank()) { localize("Blizzard's patch server returned no build", "El servidor de parches de Blizzard no devolvió ninguna build") }
        listOf("Data/data", "Data/indices", "Data/config").forEach { File(gameRoot, it).mkdirs() }
        seedResidency(gameRoot)
        updateGame(gameRoot, target, onStatus)
    }

    /** Restores an exact historical wowf build while leaving game data and unrelated files untouched. */
    fun downgradeClassicForever(gameRoot: File, targetVersion: String, onStatus: (String) -> Unit) {
        val buildInfo = File(gameRoot, BUILD_INFO)
        val originalBuildInfo = buildInfo.readText()
        val lines = originalBuildInfo.lines().toMutableList()
        val records = lines.indices.filter { lines[it].isNotBlank() && !lines[it].startsWith("#") }
        val unreadable = localize("The installed build is ambiguous or unreadable", "La build instalada es ambigua o no se puede leer")
        val headerIndex = records.firstOrNull() ?: throw IOException(unreadable)
        val header = psvHeader(lines[headerIndex])
        val rows = records.drop(1).map { index -> header.zip(lines[index].split("|")).toMap() }
        val selectedIndex = classicForeverBuildRow(rows) ?: throw IOException(unreadable)
        val originalRow = rows[selectedIndex]
        val localVersion = originalRow["Version"]?.let(::normalizeClassicBuild) ?: throw IOException(unreadable)
        val version = requireNotNull(normalizeClassicBuild(targetVersion))
        check(compareClassicBuilds(version, localVersion) < 0) {
            localize("The downgrade target must be older than the installed build", "La versión de destino debe ser anterior a la build instalada")
        }
        val requiredColumns = setOf("Product", "Active", "Version", "Build Key", "CDN Key", "Install Key", "IM Size", "CDN Path", "CDN Hosts", "CDN Servers")
        check(requiredColumns.all { it in header } && header.size == header.distinct().size &&
            lines[records[selectedIndex + 1]].split("|").size == header.size) { "Invalid columns in $BUILD_INFO" }
        onStatus(localize("Fetching build $targetVersion manifest...", "Obteniendo el manifiesto de la build $targetVersion..."))
        val row = historyBuild(version, originalRow["Branch"].orEmpty())
        val cdn = Cdn(SECURE_CDN_HOSTS, DEFAULT_CDN_PATH, httpsOnly = true)
        val buildRaw = cdn.require("config", row.buildConfig)
        val cdnRaw = cdn.require("config", row.cdnConfig)
        check(md5Hex(buildRaw) == row.buildConfig && md5Hex(cdnRaw) == row.cdnConfig) {
            localize("Historical build configuration checksum mismatch", "La suma de comprobación de la configuración histórica no coincide")
        }
        val buildConfig = parseConfig(String(buildRaw))
        val cdnConfig = parseConfig(String(cdnRaw))
        val versionParts = version.split('.')
        val expectedBuildName = "WOW-${versionParts[3]}patch${versionParts.take(3).joinToString(".")}_Retail"
        check(buildConfig["build-uid"]?.singleOrNull() == TARGET_PRODUCT &&
            buildConfig["build-name"]?.singleOrNull() == expectedBuildName) {
            localize("Historical build manifest does not match $targetVersion", "El manifiesto histórico no corresponde a $targetVersion")
        }
        val install = buildConfig["install"] ?: throw IOException("Historical build has no install manifest")
        check(install.size == 2 && install.all { it.matches(Regex("[0-9a-fA-F]{32}")) }) {
            "Historical install manifest metadata is invalid"
        }
        val installSize = buildConfig["install-size"]?.firstOrNull()?.takeIf { it.toLongOrNull() != null }
            ?: throw IOException("Historical install size is invalid")
        val encodingKey = buildConfig["encoding"]?.getOrNull(1)
        check(encodingKey?.matches(Regex("[0-9a-fA-F]{32}")) == true) { "Historical encoding key is invalid" }
        val archiveKeys = cdnConfig["archives"].orEmpty()
        check(archiveKeys.isNotEmpty() && (archiveKeys + cdnConfig["file-index"].orEmpty()).all { it.matches(Regex("[0-9a-fA-F]{32}")) }) {
            "Historical archive keys are invalid"
        }
        val targetRow = originalRow + mapOf(
            "Active" to "1", "Version" to version, "Build Key" to row.buildConfig, "CDN Key" to row.cdnConfig,
            "Install Key" to install[0], "IM Size" to installSize,
            "CDN Path" to DEFAULT_CDN_PATH,
            "CDN Hosts" to SECURE_CDN_HOSTS.joinToString(" "),
            "CDN Servers" to (originalRow["CDN Servers"]?.takeIf { it.isNotBlank() }
                ?: SECURE_CDN_HOSTS.joinToString(" ") { "https://$it" }),
        )
        lines[records[selectedIndex + 1]] = header.joinToString("|") { targetRow[it].orEmpty() }
        val rootPath = gameRoot.toPath().toRealPath()
        val stagePath = Files.createTempDirectory(rootPath, ".classic-forever-downgrade-")
        val stage = stagePath.toFile()
        val liveClient = rootPath.resolve(FLAVOR_DIR)
        val stageClient = stagePath.resolve(FLAVOR_DIR)
        val published = mutableListOf<Pair<Path, Path?>>()
        try {
            val installManifest = blteDecode(cdn.require("data", install[1]))
            check(md5Hex(installManifest) == install[0].lowercase(Locale.ROOT)) {
                localize("Historical install manifest checksum mismatch", "La suma de comprobación del manifiesto histórico no coincide")
            }
            val manifestEntries = parseInstall(installManifest).filter { it.isClientBinary() }
            validateClientEntries(liveClient, manifestEntries)
            check(manifestEntries.any { it.name == EXE_NAME }) {
                localize("Historical manifest does not contain $EXE_NAME", "El manifiesto histórico no contiene $EXE_NAME")
            }
            val stagedBuildInfo = stagePath.resolve(BUILD_INFO)
            Files.write(stagedBuildInfo, lines.joinToString("\n").toByteArray())
            syncClient(gameRoot, cdn, buildConfig, lazy { ArchiveLocator(cdn, gameRoot, archiveKeys) }, onStatus,
                destinationDir = stageClient.toFile(), compareDir = liveClient.toFile(), parsedEntries = manifestEntries)
            saveConfig(gameRoot, row.buildConfig, buildRaw)
            saveConfig(gameRoot, row.cdnConfig, cdnRaw)
            syncIndices(gameRoot, cdn, cdnConfig, onStatus)
            onStatus(localize("Applying downgrade...", "Aplicando el downgrade..."))
            check(buildInfo.readText() == originalBuildInfo) {
                localize("The installed build changed during the download", "La build instalada cambió durante la descarga")
            }
            val changed = manifestEntries.filter { Files.isRegularFile(stageClient.resolve(it.relativePath)) }
                .sortedBy { it.name == EXE_NAME }
            changed.forEach { entry ->
                val relative = Paths.get(entry.relativePath)
                val source = stageClient.resolve(relative)
                val dest = liveClient.resolve(relative)
                val backup = if (Files.exists(dest)) stagePath.resolve("backup").resolve(relative).also { backupPath ->
                    Files.createDirectories(backupPath.parent)
                    Files.copy(dest, backupPath, REPLACE_EXISTING)
                } else null
                Files.createDirectories(dest.parent)
                Files.move(source, dest, ATOMIC_MOVE, REPLACE_EXISTING)
                published += dest to backup
            }
            check(Files.isRegularFile(liveClient.resolve(EXE_NAME))) { "Historical downgrade did not publish $EXE_NAME" }
            Files.move(stagedBuildInfo, rootPath.resolve(BUILD_INFO), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (e: Exception) {
            val rollbackFailures = mutableListOf<Exception>()
            published.asReversed().forEach { (dest, backup) ->
                try {
                    if (backup != null) Files.move(backup, dest, ATOMIC_MOVE, REPLACE_EXISTING) else Files.deleteIfExists(dest)
                } catch (rollback: Exception) {
                    rollbackFailures += rollback
                }
            }
            if (rollbackFailures.isNotEmpty()) {
                rollbackFailures.forEach(e::addSuppressed)
                throw IOException("Downgrade failed; rollback was incomplete. Recovery files remain at ${stagePath.toAbsolutePath()}", e)
            }
            stage.deleteRecursively()
            throw e
        }
        stage.deleteRecursively()
    }

    private data class HistoryBuild(val buildConfig: String, val cdnConfig: String, val region: String)

    private data class HistoryVersion(val version: String, val buildConfig: String, val cdnConfig: String, val region: String)

    private fun historyBuild(version: String, branch: String): HistoryBuild {
        var found: HistoryBuild? = null
        walkHistory { entries ->
            val candidates = entries.filter { it.version == version }
            if (candidates.isEmpty()) false else {
                val selected = candidates.firstOrNull { it.region.equals(branch, true) } ?: candidates.first()
                found = HistoryBuild(selected.buildConfig, selected.cdnConfig, selected.region)
                true
            }
        }
        return found ?: throw IOException("Exact historical build $version was not found")
    }

    private fun walkHistory(checkActive: () -> Unit = {}, onEntries: (List<HistoryVersion>) -> Boolean) {
        val client = patchHttp.newBuilder().followRedirects(false).followSslRedirects(false).build()
        fun request(url: String) = client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
            checkActive()
            if (!response.isSuccessful || response.request.url.scheme != "https") throw IOException("Historical manifest HTTP ${response.code}")
            JSONObject(response.body?.string() ?: throw IOException("Empty historical manifest")).also {
                check(it.optBoolean("success")) { "Historical manifest request was unsuccessful" }
            }
        }
        var page = 1
        var pages: Int? = null
        while (pages == null || page <= pages) {
            checkActive()
            val result = request("$HISTORY_URL/seqn?file=versions&page=$page").getJSONObject("result")
            check(result.optInt("page") == page) { "Historical manifest returned the wrong page" }
            val pageCount = result.optInt("total_pages")
            check(pageCount in 1..10000 && (pages == null || pageCount == pages)) { "Historical manifest pagination is invalid" }
            pages = pageCount
            val list = result.getJSONArray("results")
            val seqns = mutableListOf<Int>()
            for (i in 0 until list.length()) {
                val item = list.getJSONObject(i)
                if (item.optString("tact") == TARGET_PRODUCT && item.optString("type") == "versions") {
                    val seqn = item.optInt("seqn")
                    check(seqn > 0) { "Historical manifest contains an invalid seqn" }
                    seqns += seqn
                }
            }
            for (seqn in seqns.distinct().sortedDescending()) {
                checkActive()
                val response = request("$HISTORY_URL/versions?seqn=$seqn")
                val record = response.getJSONObject("result")
                check(record.optString("tact") == TARGET_PRODUCT && record.optString("type") == "versions" && record.optInt("seqn") == seqn) {
                    "Historical manifest response identity mismatch"
                }
                val data = record.getJSONArray("data")
                val entries = (0 until data.length()).mapNotNull { index ->
                    val item = data.getJSONObject(index)
                    val v = item.optString("version_name")
                    val build = item.optString("build_config")
                    val cdn = item.optString("cdn_config")
                    val normalized = normalizeClassicBuild(v)
                    if (normalized != null && build.matches(Regex("[0-9a-fA-F]{32}")) && cdn.matches(Regex("[0-9a-fA-F]{32}")))
                        HistoryVersion(normalized, build.lowercase(Locale.ROOT), cdn.lowercase(Locale.ROOT), item.optString("region")) else null
                }
                if (onEntries(entries)) return
            }
            page++
        }
    }

    // The Battle.net app tracks which shared archives each product uses in Data/<product>/. A beta install has the same
    // archives as the full release, so its record is a better starting point than none.
    private fun seedResidency(gameRoot: File) {
        val residency = File(gameRoot, "Data/$TARGET_PRODUCT")
        val legacy = File(gameRoot, "Data/$LEGACY_PRODUCT")
        if (residency.exists() || !legacy.isDirectory) return
        runCatching { legacy.copyRecursively(residency) }.onFailure { Timber.w(it, "Couldn't copy the beta residency data") }
    }

    fun updateGame(gameRoot: File, target: VersionCheckResult, onStatus: (String) -> Unit) {
        val cdn = Cdn(
            hosts = target.remoteCdnHosts.ifEmpty { DEFAULT_CDN_HOSTS },
            path = target.remoteCdnPath.ifEmpty { DEFAULT_CDN_PATH },
        )
        onStatus(localize("Fetching build ${target.remoteVersion} manifest...", "Obteniendo el manifiesto de la build ${target.remoteVersion}..."))
        val buildConfigRaw = cdn.require("config", target.remoteBuildConfig)
        val cdnConfigRaw = target.remoteCdnConfig.takeIf { it.isNotBlank() }?.let { cdn.require("config", it) }

        saveConfig(gameRoot, target.remoteBuildConfig, buildConfigRaw)
        cdnConfigRaw?.let { saveConfig(gameRoot, target.remoteCdnConfig, it) }

        val cdnConfig = cdnConfigRaw?.let { parseConfig(String(it)) }
        cdnConfig?.let { syncIndices(gameRoot, cdn, it, onStatus) }
        syncClient(
            gameRoot = gameRoot,
            cdn = cdn,
            buildConfig = parseConfig(String(buildConfigRaw)),
            archives = lazy { cdnConfig?.let { ArchiveLocator(cdn, gameRoot, it.getValue("archives")) } },
            onStatus = onStatus,
        )

        onStatus(localize("Updating build information...", "Actualizando la información de la build..."))
        upsertBuildInfo(File(gameRoot, BUILD_INFO), target)
    }

    fun download(gameRoot: File, onStatus: (String) -> Unit, useLatest: Boolean = true) {
        val row = activeBuild(File(gameRoot, BUILD_INFO))
        check(row["Product"] == TARGET_PRODUCT) { localize("Incompatible game product: ${row["Product"]}. Expected $TARGET_PRODUCT.", "Producto de juego incompatible: ${row["Product"]}. Se esperaba $TARGET_PRODUCT.") }
        val latest = if (useLatest) checkVersion(gameRoot) else null
        if (latest != null && latest.remoteBuildConfig.isNotBlank()) return updateGame(gameRoot, latest, onStatus)

        val cdn = if (useLatest) Cdn(hosts = splitHosts(row.getValue("CDN Hosts")), path = row.getValue("CDN Path"))
            else Cdn(hosts = SECURE_CDN_HOSTS, path = DEFAULT_CDN_PATH, httpsOnly = true)
        onStatus(localize("Reading build ${row["Version"].orEmpty()} manifest...", "Leyendo el manifiesto de la build ${row["Version"].orEmpty()}..."))
        syncClient(
            gameRoot = gameRoot,
            cdn = cdn,
            buildConfig = parseConfig(String(cdn.require("config", row.getValue("Build Key")))),
            archives = lazy {
                ArchiveLocator(cdn, gameRoot, parseConfig(String(cdn.require("config", row.getValue("CDN Key")))).getValue("archives"))
            },
            onStatus = onStatus,
        )
    }

    private fun syncClient(
        gameRoot: File,
        cdn: Cdn,
        buildConfig: Map<String, List<String>>,
        archives: Lazy<ArchiveLocator?>,
        onStatus: (String) -> Unit,
        destinationDir: File = File(gameRoot, FLAVOR_DIR),
        compareDir: File = destinationDir,
        parsedEntries: List<InstallEntry>? = null,
    ) {
        val files = parsedEntries ?: parseInstall(blteDecode(cdn.require("data", buildConfig.getValue("install")[1])))
            .filter { it.isClientBinary() }
        check(files.isNotEmpty()) { localize("No Windows ARM64 client files in this build", "Esta build no contiene archivos de cliente Windows ARM64") }

        val clientDir = destinationDir
        val pending = files.filter { md5Hex(File(compareDir, it.relativePath)) != it.ckey }
        if (pending.isEmpty()) return

        onStatus(localize("Looking up client files...", "Buscando archivos del cliente..."))
        val ekeys = EncodingLookup(cdn, buildConfig.getValue("encoding")[1]).find(pending.map { it.ckey }.toSet())
        pending.forEachIndexed { index, entry ->
            onStatus(localize("Downloading ${entry.name} (${index + 1}/${pending.size})...", "Descargando ${entry.name} (${index + 1}/${pending.size})..."))
            val ekey = ekeys[entry.ckey] ?: throw IOException(localize("${entry.name} is missing from the encoding table", "Falta ${entry.name} en la tabla de codificación"))
            val encoded = cdn.fetch("data", ekey) ?: archives.value?.read(ekey) ?: throw IOException(localize("${entry.name} not found on the CDN", "No se encontró ${entry.name} en la CDN"))
            writeVerified(File(clientDir, entry.relativePath), entry, encoded)
        }
    }

    private fun writeVerified(dest: File, entry: InstallEntry, encoded: ByteArray) {
        dest.parentFile?.mkdirs()
        val temp = File(dest.parentFile, "${dest.name}.download")
        val digest = MessageDigest.getInstance("MD5")
        DigestOutputStream(temp.outputStream().buffered(), digest).use { blteDecode(encoded, it) }
        if (hex(digest.digest(), 0, 16) != entry.ckey) {
            temp.delete()
            throw IOException(localize("Checksum mismatch for ${entry.name}", "Error de suma de comprobación para ${entry.name}"))
        }
        dest.delete()
        check(temp.renameTo(dest)) { localize("Could not write ${dest.path}", "No se pudo escribir ${dest.path}") }
    }

    private fun saveConfig(gameRoot: File, key: String, bytes: ByteArray) =
        writeAtomically(File(gameRoot, "Data/config/${key.substring(0, 2)}/${key.substring(2, 4)}/$key"), bytes)

    // Patch archives and archive groups aren't needed to play: the former live under patch/, and the client builds the latter.
    private fun syncIndices(gameRoot: File, cdn: Cdn, cdnConfig: Map<String, List<String>>, onStatus: (String) -> Unit) {
        val required = cdnConfig["archives"].orEmpty() + cdnConfig["file-index"].orEmpty()
        val missing = required.distinct().filter { !File(gameRoot, "Data/indices/$it.index").isFile }
        if (missing.isEmpty()) return
        val done = AtomicInteger()
        val pool = Executors.newFixedThreadPool(INDEX_DOWNLOAD_THREADS)
        try {
            missing.map { hash ->
                pool.submit {
                    cdn.fetch("data", "$hash.index")?.let { writeAtomically(File(gameRoot, "Data/indices/$hash.index"), it) }
                    val completed = done.incrementAndGet()
                    onStatus(localize("Syncing archive indexes ($completed/${missing.size})...", "Sincronizando índices de archivos ($completed/${missing.size})..."))
                }
            }.forEach { it.get() }
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } finally {
            pool.shutdownNow()
        }
    }

    private fun writeAtomically(dest: File, bytes: ByteArray) {
        dest.parentFile?.mkdirs()
        val temp = File(dest.parentFile, "${dest.name}.download")
        temp.writeBytes(bytes)
        dest.delete()
        check(temp.renameTo(dest)) { localize("Could not write ${dest.path}", "No se pudo escribir ${dest.path}") }
    }

    private fun validateClientEntries(liveClient: Path, entries: List<InstallEntry>) {
        check(!Files.isSymbolicLink(liveClient)) { "Client root must not be a symbolic link" }
        val names = HashSet<String>()
        entries.forEach { entry ->
            val relative = entry.relativePath
            check(relative.split('/').none { it.isEmpty() || it == "." || it == ".." } && ':' !in relative) {
                "Unsafe install path in historical manifest"
            }
            check(names.add(relative.lowercase(Locale.ROOT))) { "Case-insensitive path collision in historical manifest: $relative" }
            var current = liveClient
            for (part in Paths.get(relative)) {
                current = current.resolve(part)
                check(!Files.isSymbolicLink(current)) { "Symbolic link in client path: $current" }
            }
        }
    }

    /**
     * Points the [TARGET_PRODUCT] row of [buildInfo] at [target], adding the row (and the file) when it's missing.
     * A new row copies the region of an existing beta row so an upgraded install keeps its region. The game streams
     * missing assets from the "CDN Servers" URLs and crashes on startup when there are none.
     */
    internal fun upsertBuildInfo(buildInfo: File, target: VersionCheckResult) {
        val lines = buildInfo.takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() }?.ifEmpty { null } ?: listOf(BUILD_INFO_HEADER)
        val header = psvHeader(lines.first())
        val updates = mapOf(
            "Active" to "1",
            "Version" to target.remoteVersion,
            "Build Key" to target.remoteBuildConfig,
            "CDN Key" to target.remoteCdnConfig,
            "CDN Hosts" to target.remoteCdnHosts.joinToString(" "),
            "CDN Path" to target.remoteCdnPath,
            "CDN Servers" to target.remoteCdnServers.joinToString(" "),
            "Install Key" to target.remoteInstallKey,
            "IM Size" to target.remoteInstallSize,
            "Product" to TARGET_PRODUCT,
        ).filterValues { it.isNotBlank() }

        val rows = lines.drop(1).map { line -> header.zip(line.split("|")).toMap() }
        val existing = rows.indexOfFirst { it["Product"] == TARGET_PRODUCT }
        val updated = if (existing >= 0) {
            rows.mapIndexed { idx, row -> if (idx == existing) row + updates else row }
        } else {
            val branch = rows.firstOrNull { it["Product"] == LEGACY_PRODUCT }?.get("Branch")?.takeIf { it.isNotBlank() } ?: defaultBranch()
            val region = branch.uppercase(Locale.ROOT)
            val tags = listOf("speech", "text").joinToString(":") { "Windows $PLATFORM_ARCH $region? enUS $it?" }
            rows + (mapOf("Branch" to branch, "Tags" to tags) + updates)
        }
        val text = (listOf(lines.first()) + updated.map { row -> header.joinToString("|") { row[it].orEmpty() } }).joinToString("\n") + "\n"
        writeAtomically(buildInfo, text.toByteArray())
    }

    // Best guess at the region the Battle.net app would record, for installs that have no beta row to copy it from.
    private fun defaultBranch() = when (Locale.getDefault().country.uppercase(Locale.ROOT)) {
        "KR" -> "kr"
        "TW", "HK" -> "tw"
        in EU_COUNTRIES -> "eu"
        else -> "us"
    }

    private data class InstallEntry(val name: String, val ckey: String, val tags: Set<String>) {
        val relativePath get() = name.replace('\\', '/')

        fun isClientBinary(): Boolean {
            if ("Windows" !in tags || PLATFORM_ARCH !in tags || EXCLUDED_ARCH in tags) return false
            val lower = name.lowercase()
            return !lower.startsWith("utils\\") || "exceptionhandler" in lower
        }
    }

    private class Cdn(val hosts: List<String>, val path: String, private val httpsOnly: Boolean = false) {
        private val http = if (httpsOnly) Net.http.newBuilder().followRedirects(false).followSslRedirects(false).build() else Net.http

        fun require(kind: String, key: String) = fetch(kind, key) ?: throw IOException(localize("CDN is missing $kind/$key", "Falta $kind/$key en la CDN"))

        fun fetch(kind: String, key: String, range: LongRange? = null): ByteArray? {
            var failure: IOException? = null
            var missing = false
            for (host in hosts) {
                val request = Request.Builder()
                    .url("${if (httpsOnly) "https" else "http"}://$host/$path/$kind/${key.substring(0, 2)}/${key.substring(2, 4)}/$key")
                    .apply { if (range != null) header("Range", "bytes=${range.first}-${range.last}") }
                    .build()
                try {
                    http.newCall(request).execute().use { response ->
                        when {
                            response.isSuccessful -> return response.body!!.bytes()
                            response.code == 403 || response.code == 404 -> missing = true
                            else -> failure = IOException(localize("HTTP ${response.code} from $host", "HTTP ${response.code} desde $host"))
                        }
                    }
                } catch (e: IOException) {
                    failure = e
                }
            }
            if (missing) return null
            throw failure ?: IOException(localize("No CDN hosts in $BUILD_INFO", "No hay servidores CDN en $BUILD_INFO"))
        }
    }

    private class EncodingLookup(private val cdn: Cdn, private val ekey: String) {
        private data class Chunk(val encodedOffset: Long, val encodedSize: Int, val decodedOffset: Long, val decodedSize: Int)

        private val chunks: List<Chunk> = parseChunkTable(ByteBuffer.wrap(fetchEncoded(0, 8)).getInt(4))

        private fun parseChunkTable(headerSize: Int): List<Chunk> {
            val header = ByteBuffer.wrap(fetchEncoded(0, headerSize))
            val count = header.getInt(8) and 0xFFFFFF
            var encoded = headerSize.toLong()
            var decoded = 0L
            return (0 until count).map { i ->
                val compressedSize = header.getInt(12 + i * 24)
                val decompressedSize = header.getInt(16 + i * 24)
                Chunk(encoded, compressedSize, decoded, decompressedSize).also {
                    encoded += compressedSize
                    decoded += decompressedSize
                }
            }
        }

        private var cachedChunk: Chunk? = null
        private var cachedData: ByteArray = ByteArray(0)

        private fun read(start: Long, length: Int): ByteArray {
            val out = ByteArray(length)
            var written = 0
            for (chunk in chunks) {
                val chunkEnd = chunk.decodedOffset + chunk.decodedSize
                if (chunkEnd <= start || chunk.decodedOffset >= start + length) continue
                val from = maxOf(start, chunk.decodedOffset) - chunk.decodedOffset
                val count = (minOf(start + length, chunkEnd) - chunk.decodedOffset - from).toInt()
                val mode = fetchEncoded(chunk.encodedOffset, 1)[0].toInt().toChar()
                val bytes = if (mode == 'N') {
                    fetchEncoded(chunk.encodedOffset + 1 + from, count)
                } else {
                    decodedChunk(chunk).copyOfRange(from.toInt(), from.toInt() + count)
                }
                bytes.copyInto(out, written)
                written += count
            }
            return out
        }

        private fun decodedChunk(chunk: Chunk): ByteArray {
            if (cachedChunk != chunk) {
                cachedData = decodeChunk(fetchEncoded(chunk.encodedOffset, chunk.encodedSize))
                cachedChunk = chunk
            }
            return cachedData
        }

        private fun fetchEncoded(offset: Long, size: Int) =
            cdn.fetch("data", ekey, offset until offset + size) ?: throw IOException(localize("Encoding file missing", "Falta el archivo de codificación"))

        fun find(wanted: Set<String>): Map<String, String> {
            val header = ByteBuffer.wrap(read(0, 22))
            val ckeySize = header.get(3).toInt()
            val ekeySize = header.get(4).toInt()
            val pageSize = (header.getShort(5).toInt() and 0xFFFF) * 1024
            val pageCount = header.getInt(9)
            val especSize = header.getInt(18)
            val indexStart = 22L + especSize
            val indexEntrySize = ckeySize + 16
            val index = read(indexStart, pageCount * indexEntrySize)
            val firstKeys = (0 until pageCount).map { hex(index, it * indexEntrySize, ckeySize) }
            val pagesStart = indexStart + pageCount.toLong() * indexEntrySize

            val found = mutableMapOf<String, String>()
            wanted.groupBy { ckey -> firstKeys.binarySearch(ckey).let { if (it >= 0) it else -it - 2 } }
                .filterKeys { it >= 0 }
                .forEach { (page, ckeys) ->
                    val data = read(pagesStart + page.toLong() * pageSize, pageSize)
                    var pos = 0
                    while (pos + 6 + ckeySize <= data.size && data[pos].toInt() != 0) {
                        val keyCount = data[pos].toInt() and 0xFF
                        val ckey = hex(data, pos + 6, ckeySize)
                        if (ckey in ckeys) found[ckey] = hex(data, pos + 6 + ckeySize, ekeySize)
                        pos += 6 + ckeySize + keyCount * ekeySize
                    }
                }
            return found
        }
    }

    private class ArchiveLocator(private val cdn: Cdn, private val gameRoot: File, private val archives: List<String>) {
        fun read(ekey: String): ByteArray? {
            for (archive in archives) {
                val local = File(gameRoot, "Data/indices/$archive.index")
                val index = if (local.isFile) {
                    local.readBytes()
                } else {
                    cdn.fetch("data", "$archive.index")?.also { writeAtomically(local, it) } ?: continue
                }
                val buffer = ByteBuffer.wrap(index)
                for (block in 0 until index.size / 4096 * 4096 step 4096) {
                    var pos = block
                    while (pos <= block + 4096 - 24) {
                        if (hex(index, pos, 16) == ekey) {
                            val size = buffer.getInt(pos + 16).toLong() and 0xFFFFFFFFL
                            val offset = buffer.getInt(pos + 20).toLong() and 0xFFFFFFFFL
                            return cdn.fetch("data", archive, offset until offset + size)
                        }
                        pos += 24
                    }
                }
            }
            return null
        }
    }

    private fun fetchText(url: String): String? =
        patchHttp.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }

    private fun activeBuild(buildInfo: File): Map<String, String> {
        check(buildInfo.isFile) { localize("Missing $BUILD_INFO in ${buildInfo.parent}", "Falta $BUILD_INFO en ${buildInfo.parent}") }
        val rows = parsePsv(buildInfo.readText())
        return rows.firstOrNull { it["Product"] == TARGET_PRODUCT && it["Active"] == "1" }
            ?: rows.firstOrNull { it["Product"] == TARGET_PRODUCT }
            ?: rows.firstOrNull { it["Active"] == "1" }
            ?: rows.firstOrNull()
            ?: throw IllegalStateException(localize("No build in $BUILD_INFO", "No hay ninguna build en $BUILD_INFO"))
    }

    private fun parsePsv(text: String): List<Map<String, String>> {
        val lines = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }
        val header = psvHeader(lines.firstOrNull() ?: return emptyList())
        return lines.drop(1).map { header.zip(it.split("|")).toMap() }
    }

    private fun psvHeader(line: String) = line.split("|").map { it.substringBefore("!") }

    private fun splitHosts(hosts: String) = hosts.split(" ").filter { it.isNotBlank() }

    private fun parseConfig(text: String): Map<String, List<String>> =
        text.lines().filter { "=" in it && !it.startsWith("#") }.associate { line ->
            line.substringBefore("=").trim() to line.substringAfter("=").trim().split(" ").filter { it.isNotEmpty() }
        }

    private fun parseInstall(data: ByteArray): List<InstallEntry> {
        check(data[0] == 'I'.code.toByte() && data[1] == 'N'.code.toByte()) { localize("Bad install manifest", "Manifiesto de instalación no válido") }
        val buffer = ByteBuffer.wrap(data)
        val hashSize = data[3].toInt()
        val tagCount = buffer.getShort(4).toInt() and 0xFFFF
        val entryCount = buffer.getInt(6)
        val maskSize = (entryCount + 7) / 8
        var pos = 10

        fun readString(): String {
            val end = (pos until data.size).first { data[it].toInt() == 0 }
            return String(data, pos, end - pos).also { pos = end + 1 }
        }

        val tags = (0 until tagCount).map {
            val name = readString()
            pos += 2
            (name to data.copyOfRange(pos, pos + maskSize)).also { pos += maskSize }
        }
        return (0 until entryCount).map { i ->
            val name = readString()
            val ckey = hex(data, pos, hashSize)
            pos += hashSize + 4
            val entryTags = tags.filter { (_, mask) -> mask[i / 8].toInt() and (0x80 ushr (i % 8)) != 0 }.map { it.first }.toSet()
            InstallEntry(name, ckey, entryTags)
        }
    }

    private fun blteDecode(data: ByteArray) = ByteArrayOutputStream(data.size).also { blteDecode(data, it) }.toByteArray()

    private fun blteDecode(data: ByteArray, out: OutputStream) {
        check(String(data, 0, 4) == "BLTE") { localize("Not BLTE data", "Los datos no son BLTE") }
        val buffer = ByteBuffer.wrap(data)
        val headerSize = buffer.getInt(4)
        if (headerSize == 0) {
            out.write(decodeChunk(data.copyOfRange(8, data.size)))
            return
        }
        val count = buffer.getInt(8) and 0xFFFFFF
        var offset = headerSize
        for (i in 0 until count) {
            val compressedSize = buffer.getInt(12 + i * 24)
            out.write(decodeChunk(data.copyOfRange(offset, offset + compressedSize)))
            offset += compressedSize
        }
    }

    private fun decodeChunk(chunk: ByteArray): ByteArray {
        val body = chunk.copyOfRange(1, chunk.size)
        return when (chunk[0].toInt().toChar()) {
            'N' -> body
            'Z' -> inflate(body)
            'F' -> blteDecode(body)
            else -> throw IOException(localize("Unsupported BLTE chunk mode ${chunk[0].toInt().toChar()}", "Modo de fragmento BLTE no admitido: ${chunk[0].toInt().toChar()}"))
        }
    }

    private fun inflate(body: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(body)
        val out = ByteArrayOutputStream(body.size * 2)
        val buffer = ByteArray(64 * 1024)
        try {
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw IOException(localize("Truncated zlib chunk", "Fragmento zlib truncado"))
                out.write(buffer, 0, n)
            }
        } finally {
            inflater.end()
        }
        return out.toByteArray()
    }

    private fun md5Hex(file: File): String? {
        if (!file.isFile) return null
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return hex(digest.digest(), 0, 16)
    }

    private fun md5Hex(bytes: ByteArray): String = hex(MessageDigest.getInstance("MD5").digest(bytes), 0, 16)

    private fun hex(data: ByteArray, offset: Int, size: Int): String {
        val chars = CharArray(size * 2)
        for (i in 0 until size) {
            val v = data[offset + i].toInt() and 0xFF
            chars[i * 2] = HEX[v ushr 4]
            chars[i * 2 + 1] = HEX[v and 0xF]
        }
        return String(chars)
    }

    private val HEX = "0123456789abcdef".toCharArray()
}

private fun localize(english: String, spanish: String): String = LocaleHelper.localize(english, spanish)
