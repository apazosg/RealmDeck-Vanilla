package app.gamenative.ui.screen.wow

internal enum class HdMode { OFF, STANDARD, ULTRA }

internal data class HdPack(val url: String, val bytes: Long, val sha: String) {
    val name = url.substringAfterLast('/')
}

// Official v1.2.7 index; byte counts from Content-Length (the table rounds sizes).
private const val REFORGED = "https://pub-0f05631d243e4046993fc02ca7be9542.r2.dev/patches/"
private const val OCTO = "https://pub-a854abaa40ad406a86b1fc6390dd259c.r2.dev/v1.2.7/"

private val standard = listOf(
    HdPack(REFORGED + "patch-A.mpq", 1748152913L, "d20a2480d322339fc8319d3a6922a895a189c7a9d6a39134d44731cc9e8927bb"),
    HdPack(REFORGED + "patch-B.mpq", 1608961816L, "82758e1b95eb8fabd5defe7de35ae9babb1102e9d4bbf740dcdcbfd9a2fe1d01"),
    HdPack(REFORGED + "patch-C.mpq", 2083036611L, "74557dfc1e82da9b66525a925ff49d36029b1a5612391e529e42c4d7ad0db48b"),
    HdPack(REFORGED + "patch-D.mpq", 1648472586L, "ab46954bf0bbf0fa83ad0b0a3ab56f4392860b2d526b3275ba584ace420e5b06"),
    HdPack(REFORGED + "patch-E.mpq", 719685533L, "7944a61ce1a3bd66a46a2eb05ab94ae99887d494092fa8ade0e5b79b66c2855d"),
    HdPack(OCTO + "Patch-F.mpq", 55948859L, "6d63eee2f45794580be33b007d598abf8ae1acca4660eef5f98984db03a67cbd"),
    HdPack(REFORGED + "patch-G.mpq", 774538222L, "6100c54ac0e8729f76d3f276881789175c6cd2899107d6fa3a6e4d0d66937df4"),
    HdPack(OCTO + "Patch-H.mpq", 30430255L, "62ea1916602d9b87c9beb3ea1a35ff027193275ebde973a8ffa09694907cb224"),
    HdPack(REFORGED + "patch-I.mpq", 162091469L, "16f7e45adbcff14dd635d30fc058ce4dca4ea832c66a41aeedc284506870bbd3"),
    HdPack(REFORGED + "patch-M.mpq", 438564005L, "088652f39568d9a891679f67c142f35186c483b3ed9984faaf78f8d59c40aabf"),
    HdPack(OCTO + "patch-O.mpq", 9315256L, "6f1f88d688247c1221af478a38651ffd6df8d66c4493ec82824e632f3ac64278"),
    HdPack(REFORGED + "patch-P.mpq", 7272085L, "7d0f4d22362bc0923f1802980f0c18e09964a2021c79ea604dbdc6d51b550399"),
    HdPack(REFORGED + "patch-S.mpq", 262721653L, "328d683683eea6d4237b6c5a86abc0a2049fbf9fe4a05ced8901b9d9e28d5bc5"),
    HdPack(REFORGED + "extras/patch-T.mpq", 541957195L, "7a0e46eb84df229bfff2b36f481a08ee62f0f30091fa07e0558ccee0b366c3f4"),
    HdPack(OCTO + "patch-Z.mpq", 287750L, "505b6fadbbdcde4df0bc04077148eee3ac240798a599095f5c584f0df379db83"),
)

private val ultra = standard.filterNot { it.name == "patch-T.mpq" } + listOf(
    HdPack(REFORGED + "patch-T.mpq", 499342621L, "f18553b0e1318b3d3e58c52c24f839bd43a39f86d2798a312256e6c066ece05d"),
    HdPack(REFORGED + "patch-U.mpq", 1662548731L, "b768b829d6042dae6928fd95c41704907fe2ce4c952b54b9e8350b37c0537215"),
    HdPack(OCTO + "Patch-V.mpq", 15515L, "7408cb6f7cbe76e755737c97cdcacc28b6be6fb153ec2ddf95f7bd4a187d061f"),
)

internal fun hdPacks(mode: HdMode): List<HdPack> = when (mode) {
    HdMode.OFF -> emptyList()
    HdMode.STANDARD -> standard
    HdMode.ULTRA -> ultra
}
