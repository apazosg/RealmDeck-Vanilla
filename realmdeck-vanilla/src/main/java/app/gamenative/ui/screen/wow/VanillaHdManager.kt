package app.gamenative.ui.screen.wow

import java.io.File

internal class HdManager(
    private val data: File,
    private val hdToggle: HdToggleInstaller = HdToggleInstaller(requireNotNull(data.parentFile) { "Missing game root for HD data" }),
    private val retiredPacks: List<RetiredHdPack> = RETIRED_HD_PACKS,
    private val packs: (HdMode) -> List<HdPack> = ::hdPacks,
) {
    private val store = File(data, ".realmdeck-hd")
    private val backup = File(store, "backup")
    private fun staged(pack: HdPack) = File(store, "${pack.sha}.disabled")
    private fun live(pack: HdPack) = File(data, pack.name)
    private fun marker(mode: HdMode) = File(store, mode.name)
    fun active() = when {
        marker(HdMode.ULTRA).isFile -> HdMode.ULTRA
        marker(HdMode.STANDARD).isFile -> HdMode.STANDARD
        else -> HdMode.OFF
    }

    private fun source(pack: HdPack, current: List<HdPack>) =
        if (pack in current && !staged(pack).exists()) live(pack) else staged(pack)

    fun percent(mode: HdMode): Int {
        val current = packs(active())
        val selected = packs(if (mode == HdMode.OFF) HdMode.STANDARD else mode)
        val bytes = selected.sumOf {
            val file = source(it, current)
            if (file.length() == it.bytes) it.bytes else staged(it).partial().length().coerceAtMost(it.bytes)
        }
        return (100 * bytes / selected.sumOf { it.bytes }).toInt()
    }

    fun download(mode: HdMode, progress: (Int) -> Unit) {
        val selected = packs(mode)
        val total = selected.sumOf { it.bytes }
        val current = packs(active())
        val downloaded = percent(mode)
        val needed = selected.filterNot { pack -> source(pack, current).matchesPack(pack) { progress(downloaded) } }
        val ready = total - needed.sumOf { it.bytes }
        check(store.isDirectory || store.mkdir()) { "Cannot create HD storage in Data" }
        downloadHd(needed.associateWith(::staged), data.usableSpace) { progress(((ready + it) * 100 / total).toInt()) }
    }

    fun checkSet(mode: HdMode, tick: () -> Unit = {}): String {
        retireHdPacks(data, retiredPacks)
        val expected = packs(mode).associateBy { it.name }
        val names = checkNotNull(data.listFiles()) { "Cannot read Data" }.filter { it.isFile }.map { it.name }
        val issues = mutableListOf<String>()
        for ((name, pack) in expected) {
            if (name !in names) issues.add("Missing: $name")
            else if (!live(pack).matchesPack(pack, tick)) issues.add("Size or SHA-256 mismatch: $name")
        }
        val patch = Regex("patch-(?![0-9]+\\.)[^/]+\\.mpq", RegexOption.IGNORE_CASE)
        names.filter { patch.matches(it) && it !in expected }.forEach { issues.add("Extra: $it") }
        if (mode != HdMode.OFF) {
            if (!hdToggle.file.isFile) issues.add("Missing: $HD_TOGGLE_FILE")
            else if (!hdToggle.installed()) issues.add("Size or SHA-256 mismatch: $HD_TOGGLE_FILE")
        }
        return if (issues.isEmpty()) "Exact set verified" else issues.joinToString("\n")
    }

    suspend fun apply(mode: HdMode, tick: () -> Unit = {}, onStatus: (String) -> Unit = {}) {
        retireHdPacks(data, retiredPacks)
        val old = active()
        val current = packs(old)
        val next = packs(mode)
        if (old == HdMode.OFF && mode == old) {
            hdToggle.remove()
            return
        }
        for (pack in next) {
            check(source(pack, current).matchesPack(pack, tick)) { "Download required: ${pack.name}" }
        }
        val helperWasInstalled = if (mode != HdMode.OFF) {
            val installed = hdToggle.installed()
            if (!installed) hdToggle.ensure(tick, onStatus)
            installed
        } else true
        check(backup.isDirectory || backup.mkdirs()) { "Cannot create HD backup" }
        val undo = mutableListOf<Pair<File, File>>()
        fun move(from: File, to: File) {
            check(from.isFile && !to.exists() && from.renameTo(to)) { "Cannot move ${from.name} to ${to.name}" }
            undo.add(to to from)
        }
        // No cancellation points inside the rename transaction.
        val replaced = mutableListOf<File>()
        try {
            for (pack in current) {
                if (live(pack).exists()) {
                    val destination = if (staged(pack).exists()) {
                        File(store, "${pack.sha}.old").also { replaced.add(it) }
                    } else staged(pack)
                    move(live(pack), destination)
                }
            }
            for (original in checkNotNull(backup.listFiles())) {
                if (current.any { it.name.equals(original.name, ignoreCase = true) }) {
                    move(original, File(data, original.name))
                }
            }
            val originals = checkNotNull(data.listFiles())
            for (pack in next) {
                originals.filter { it.name.equals(pack.name, ignoreCase = true) }.forEach {
                    move(it, File(backup, it.name))
                }
                move(staged(pack), live(pack))
            }
            when {
                old == mode -> Unit
                old == HdMode.OFF -> check(marker(mode).createNewFile())
                mode == HdMode.OFF -> check(marker(old).delete())
                else -> move(marker(old), marker(mode))
            }
        } catch (failure: Exception) {
            for ((from, to) in undo.asReversed()) {
                if (!from.renameTo(to)) failure.addSuppressed(IllegalStateException("Cannot restore $to"))
            }
            if (mode != HdMode.OFF && !helperWasInstalled) {
                runCatching { hdToggle.remove() }.onFailure { failure.addSuppressed(it) }
            }
            throw failure
        }
        replaced.forEach { it.delete() }
        if (mode == HdMode.OFF) hdToggle.remove()
    }

    suspend fun remove() {
        apply(HdMode.OFF)
        for (pack in packs(HdMode.STANDARD) + packs(HdMode.ULTRA)) {
            for (file in listOf(staged(pack), staged(pack).partial())) {
                check(!file.exists() || file.delete()) { "Cannot remove ${pack.name}" }
            }
        }
        backup.delete()
        store.delete()
    }
}
