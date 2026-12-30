package dev.magicthemer.theme

import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

/** One icon assignment in a [SavedRecipe]. */
data class SavedChoice(val packageName: String, val pack: String, val drawable: String) {
    val isCustomImage: Boolean get() = pack == CUSTOM_IMAGE_PACK

    companion object {
        const val CUSTOM_IMAGE_PACK = "@image"
        fun customImage(packageName: String, fileName: String) = SavedChoice(packageName, CUSTOM_IMAGE_PACK, fileName)
    }
}

/** The editor state that rebuilt a new theme, so it can be exported again after its pack updates. */
data class SavedRecipe(
    val designer: String,
    val briefInfo: String,
    val wholePack: Boolean,
    val styleUnmatched: Boolean,
    val liveCalendar: Boolean,
    val choices: List<SavedChoice> = emptyList(),
    val removed: Set<String> = emptySet(),
    /** A JPEG in the app's private wallpaper folder, or null for no wallpaper. */
    val wallpaperFile: String? = null,
    val wallpaperLabel: String = "",
    val iconShape: IconShapeStyle = IconShapeStyle(),
    val systemIcons: SystemIconStyle = SystemIconStyle.PACK,
)

/** A theme this app saved and verified. */
data class SavedTheme(
    val id: String,
    val savedAtMillis: Long,
    val title: String,
    val fileName: String,
    val documentUri: String,
    val bytes: Long,
    val iconCount: Int,
    val format: String,
    val packPackage: String?,
    val packLabel: String?,
    /** The pack's version code when the theme was saved, to tell when it has updated since. */
    val packVersion: Long?,
    /** Null for an edited copy of an imported theme, which is reopened from its file instead. */
    val recipe: SavedRecipe?,
    /** With [title], what HONOR Themes identifies the theme by. Empty for edited copies saved by 0.8.0. */
    val designer: String = recipe?.designer.orEmpty(),
    /** The verified file's hash, so only an unchanged file is ever replaced. Empty for themes saved by 0.8.0. */
    val sha256: String = "",
)

/**
 * The local list behind **Saved themes**: newest first, at most [maxRecords].
 * Saving to the same document again replaces its entry. A plain escaped TSV
 * keeps it readable in JVM unit tests without org.json.
 */
class SavedThemeLibrary(private val file: File, private val maxRecords: Int = 50) {
    @Synchronized
    fun all(): List<SavedTheme> {
        if (!file.isFile) return emptyList()
        val lines = runCatching { file.readLines(StandardCharsets.UTF_8) }.getOrDefault(emptyList())
        if (lines.firstOrNull() != HEADER) return emptyList()
        return lines.drop(1).mapNotNull { runCatching { parse(it) }.getOrNull() }
    }

    /**
     * Adds [theme] first and drops entries it [replaces]; returns the document URIs
     * no entry refers to any more, so their grants can be released.
     */
    @Synchronized
    fun add(theme: SavedTheme, replaces: (SavedTheme) -> Boolean = { false }): List<String> {
        val before = all()
        val after = (listOf(theme) + before.filterNot { it.id == theme.id || it.documentUri == theme.documentUri || replaces(it) }).take(maxRecords)
        write(after)
        return orphaned(before, after)
    }

    /** Removes the entry [id]; returns the document URIs no entry refers to any more. */
    @Synchronized
    fun remove(id: String): List<String> {
        val before = all()
        if (before.none { it.id == id }) return emptyList()
        val after = before.filterNot { it.id == id }
        write(after)
        return orphaned(before, after)
    }

    private fun orphaned(before: List<SavedTheme>, after: List<SavedTheme>): List<String> =
        (before.mapTo(linkedSetOf()) { it.documentUri } - after.mapTo(hashSetOf()) { it.documentUri }).filter { it.isNotEmpty() }

    /** Private wallpaper files that saved recipes still use. */
    fun referencedWallpapers(): Set<String> = all().mapNotNullTo(hashSetOf()) { it.recipe?.wallpaperFile }

    /** Private custom icon PNGs that saved recipes still use. */
    fun referencedCustomIcons(): Set<String> =
        all().flatMapTo(hashSetOf()) { it.recipe?.choices.orEmpty().filter { c -> c.isCustomImage }.map { c -> c.drawable } }

    private fun write(records: List<SavedTheme>) {
        val text = buildString {
            append(HEADER).append('\n')
            records.forEach { append(format(it)).append('\n') }
        }
        file.absoluteFile.parentFile?.mkdirs()
        val temporary = File(file.absolutePath + ".tmp")
        temporary.writeText(text, StandardCharsets.UTF_8)
        if (!temporary.renameTo(file)) {
            file.writeText(text, StandardCharsets.UTF_8)
            temporary.delete()
        }
    }

    companion object {
        private const val HEADER = "magic-themer-saved-themes\t1"
        private const val FIELDS = 25
        /** Before icon shapes and system app icons. */
        private const val FIELDS_0_9 = 23
        /** 0.8.0 wrote no designer or hash for the file itself. */
        private const val FIELDS_0_8_0 = 21

        internal fun format(theme: SavedTheme): String {
            val recipe = theme.recipe
            val fields = listOf(
                theme.id, theme.savedAtMillis.toString(), theme.title, theme.fileName, theme.documentUri,
                theme.bytes.toString(), theme.iconCount.toString(), theme.format, theme.packPackage.orEmpty(),
                theme.packLabel.orEmpty(), theme.packVersion?.toString().orEmpty(),
                if (recipe == null) "0" else "1",
                recipe?.designer.orEmpty(), recipe?.briefInfo.orEmpty(),
                flag(recipe?.wholePack), flag(recipe?.styleUnmatched), flag(recipe?.liveCalendar),
                recipe?.choices.orEmpty().joinToString(",") { "${escape(it.packageName)}=${escape(it.pack)};${escape(it.drawable)}" },
                recipe?.removed.orEmpty().sorted().joinToString(",") { escape(it) },
                recipe?.wallpaperFile.orEmpty(), recipe?.wallpaperLabel.orEmpty(),
                theme.designer, theme.sha256,
                recipe?.iconShape?.serialize().orEmpty(), recipe?.systemIcons?.name.orEmpty(),
            )
            check(fields.size == FIELDS)
            return fields.mapIndexed { index, value -> if (index == 17 || index == 18) value else escape(value) }.joinToString("\t")
        }

        internal fun parse(line: String): SavedTheme? {
            val parts = line.split('\t')
            if (parts.size != FIELDS && parts.size != FIELDS_0_9 && parts.size != FIELDS_0_8_0) return null
            fun text(index: Int) = unescape(parts[index])
            val id = text(0).takeIf { it.isNotBlank() } ?: return null
            val recipe = if (parts[11] != "1") null else SavedRecipe(
                designer = text(12), briefInfo = text(13),
                wholePack = parts[14] == "1", styleUnmatched = parts[15] == "1", liveCalendar = parts[16] == "1",
                choices = parts[17].split(',').filter { it.isNotEmpty() }.mapNotNull { item ->
                    val packageName = item.substringBefore('=', "")
                    val target = item.substringAfter('=', "")
                    val pack = target.substringBefore(';', "")
                    val drawable = target.substringAfter(';', "")
                    if (packageName.isEmpty() || pack.isEmpty() || drawable.isEmpty()) null
                    else SavedChoice(unescape(packageName), unescape(pack), unescape(drawable))
                },
                removed = parts[18].split(',').filter { it.isNotEmpty() }.mapTo(linkedSetOf(), ::unescape),
                wallpaperFile = text(19).takeIf { it.isNotBlank() },
                wallpaperLabel = text(20),
                iconShape = IconShapeStyle.parse(if (parts.size > 23) text(23) else null),
                systemIcons = SystemIconStyle.parse(if (parts.size > 24) text(24) else null),
            )
            return SavedTheme(
                id, parts[1].toLongOrNull() ?: 0L, text(2), text(3), text(4), parts[5].toLongOrNull() ?: 0L,
                parts[6].toIntOrNull() ?: 0, text(7), text(8).takeIf { it.isNotBlank() }, text(9).takeIf { it.isNotBlank() },
                parts[10].toLongOrNull(), recipe,
                designer = if (parts.size > 21) text(21) else recipe?.designer.orEmpty(),
                sha256 = if (parts.size > 22) text(22) else "",
            )
        }

        private fun flag(value: Boolean?) = if (value == true) "1" else "0"

        internal fun escape(value: String): String = buildString {
            value.forEach { char ->
                when (char) {
                    '%', '\t', '\n', '\r', ',', '=', ';' -> append('%').append(String.format(Locale.ROOT, "%02X", char.code))
                    else -> append(char)
                }
            }
        }

        internal fun unescape(value: String): String {
            if ('%' !in value) return value
            val out = StringBuilder()
            var index = 0
            while (index < value.length) {
                val char = value[index]
                val code = if (char == '%' && index + 2 < value.length) value.substring(index + 1, index + 3).toIntOrNull(16) else null
                if (code != null) { out.append(code.toChar()); index += 3 } else { out.append(char); index++ }
            }
            return out.toString()
        }
    }
}
