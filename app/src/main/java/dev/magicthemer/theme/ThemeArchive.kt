package dev.magicthemer.theme

import dev.magicthemer.Notice
import dev.magicthemer.NoticeException
import java.io.File
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Writes an experimental, icon-only HONOR theme. Device acceptance must be
 * verified in the Themes app; exporting an archive does not apply it.
 *
 * Both extensions use the HwTheme 12 description observed in a theme that
 * HONOR's Themes app accepts. The archive's `icons` entry is itself an
 * extensionless ZIP with flat package-name PNG entries, optional fallback
 * styling (`icon_mask.png`, `icon_border.png`, `icon_background_*.png`), and
 * optional live calendar assets — preferring 31 per-day sprites
 * (`dynamic_icons/com.android.calendar/calendar1.png`..`calendar31.png`), with
 * legacy `ic_calendar_background.png`/`calendar_background.png` + a minimal
 * `com.hihonor.android.launcher` color module as fallback for incomplete packs.
 *
 * New app exports use the wallpaper-free layout verified on the target phone:
 * previews and an empty unlock declaration with folder records, followed by
 * description.xml and icons, all with real timestamps.
 */
object ThemeArchive {
    const val SCHEMA_VERSION = "12.0.1"
    const val MAX_ICON_COUNT = 20_000
    const val MAX_ICON_BYTES = 256 * 1024
    const val MAX_TOTAL_ICON_BYTES = 220L * 1024 * 1024
    const val MAX_PREVIEW_BYTES = 4 * 1024 * 1024

    private val packagePattern = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
    private val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    /** Validates every input before writing, then closes [output] on completion. */
    fun write(
        output: OutputStream,
        title: String,
        sourceLabel: String,
        icons: List<ThemeIcon>,
        extension: String,
        preview: ByteArray? = null,
        iconsPreview: ByteArray? = null,
        tempDirectory: File? = null,
        designer: String = "Magic Themer",
        briefInfo: String? = null,
        wallpaper: ByteArray? = null,
        modifiedMillis: Long? = System.currentTimeMillis(),
        fallbackStyle: ThemeFallbackStyle? = null,
        dynamicCalendar: ThemeDynamicCalendar? = null,
        version: String = SCHEMA_VERSION,
    ) {
        require(extension == "hnt" || extension == "hwt") { "Choose the hnt or hwt theme format." }
        require(title.isNotBlank() && title.length <= 64) { "Theme title must contain 1–64 characters." }
        require(sourceLabel.isNotBlank() && sourceLabel.length <= 256) { "Icon pack label must contain 1–256 characters." }
        require(isXmlText(title) && isXmlText(sourceLabel)) { "Theme metadata contains invalid XML characters." }
        // A blank description is omitted, as in working themes, rather than written as an empty element.
        val resolvedBriefInfo = (briefInfo ?: "Icons converted locally from $sourceLabel.").takeIf { it.isNotBlank() }
        require(designer.length <= 128 && isXmlText(designer)) { "Designer must contain up to 128 valid XML characters." }
        require(resolvedBriefInfo == null || resolvedBriefInfo.length <= 4096 && isXmlText(resolvedBriefInfo)) { "Description must contain up to 4096 valid XML characters." }
        require(icons.isNotEmpty() && icons.size <= MAX_ICON_COUNT) { "Choose between 1 and $MAX_ICON_COUNT icons." }

        val seen = HashSet<String>()
        var totalBytes = 0L
        fun checkPng(bytes: ByteArray) {
            require(bytes.size in pngSignature.size..MAX_ICON_BYTES) { "Icon exceeds the supported PNG size." }
            require(pngSignature.indices.all { bytes[it] == pngSignature[it] }) { "Icon is not a PNG." }
            totalBytes += bytes.size
            require(totalBytes <= MAX_TOTAL_ICON_BYTES) { "Icon data exceeds ${MAX_TOTAL_ICON_BYTES / (1024 * 1024)} MiB." }
        }
        icons.forEach { icon ->
            require(icon.packageName.length <= 255 && packagePattern.matches(icon.packageName)) {
                "Invalid Android package name: ${icon.packageName.take(80)}"
            }
            require(seen.add(icon.packageName)) { "Duplicate icon package: ${icon.packageName}" }
            checkPng(icon.png)
        }
        val activeFallback = fallbackStyle?.takeUnless { it.isEmpty }
        val extraInnerCount = (activeFallback?.let { (if (it.maskPng != null) 1 else 0) + (if (it.borderPng != null) 1 else 0) + it.backgroundPngs.size } ?: 0) +
            (dynamicCalendar?.innerEntryCount ?: 0)
        require(icons.size + extraInnerCount <= MAX_ICON_COUNT) { "Total icon module entries exceed $MAX_ICON_COUNT." }
        activeFallback?.let { style ->
            require(style.backgroundPngs.size <= ThemeDynamicAssets.MAX_BACKGROUNDS) { "Too many fallback background icons." }
            style.maskPng?.let(::checkPng)
            style.borderPng?.let(::checkPng)
            style.backgroundPngs.forEach(::checkPng)
        }
        dynamicCalendar?.let { calendar ->
            if (calendar.usesDaySprites) {
                require(calendar.dayPngs.keys.all { it in 1..31 }) { "Calendar day sprites must be numbered 1..31." }
                calendar.dayPngs.toSortedMap().values.forEach(::checkPng)
            } else {
                val bg = requireNotNull(calendar.backgroundPng) { "Dynamic calendar requires day sprites or a background PNG." }
                val color = requireNotNull(calendar.dateColorHex) { "Dynamic calendar background requires a date color." }
                checkPng(bg)
                require(ThemeDynamicAssets.isValidHexColor(color)) { "Invalid dynamic calendar date color." }
            }
        }
        listOfNotNull(preview, iconsPreview, wallpaper).forEach {
            require(it.size in 3..MAX_PREVIEW_BYTES) { "Preview exceeds the supported JPEG size." }
            require(it[0] == 0xff.toByte() && it[1] == 0xd8.toByte() && it[2] == 0xff.toByte()) {
                "Preview is not a JPEG."
            }
        }

        val resolvedVersion = version.trim().takeIf { it.isNotEmpty() && it.length <= 32 && isXmlText(it) } ?: SCHEMA_VERSION
        val description = """<?xml version="1.0" encoding="UTF-8"?>
<HwTheme>
    <title>${xmlEscape(title)}</title>
    <title-cn>${xmlEscape(title)}</title-cn>
    <author>${xmlEscape(designer)}</author>
    <designer>${xmlEscape(designer)}</designer>
    <version>${xmlEscape(resolvedVersion)}</version>
    <font>Default</font>
    <font-cn>Default</font-cn>
${resolvedBriefInfo?.let { "    <briefInfo>${xmlEscape(it)}</briefInfo>\n" }.orEmpty()}</HwTheme>
""".toByteArray(StandardCharsets.UTF_8)

        // Keep the complete inner archive on disk instead of retaining a second
        // copy of a whole pack's rendered PNG data in memory.
        val nestedIcons = File.createTempFile("theme-export-icons-", ".zip", tempDirectory)
        val nestedLauncher = if (dynamicCalendar?.needsLauncherModule == true) File.createTempFile("theme-export-launcher-", ".zip", tempDirectory) else null
        try {
            val folder = ThemeZip.Bytes(ByteArray(0))
            val innerMembers = linkedMapOf<String, ThemeZip.Content>()
            icons.sortedBy { it.packageName }.forEach { icon ->
                innerMembers["${icon.packageName}.png"] = ThemeZip.Bytes(icon.png)
            }
            activeFallback?.let { style ->
                style.maskPng?.let { innerMembers["icon_mask.png"] = ThemeZip.Bytes(it) }
                style.borderPng?.let { innerMembers["icon_border.png"] = ThemeZip.Bytes(it) }
                style.backgroundPngs.forEachIndexed { index, png ->
                    innerMembers["icon_background_$index.png"] = ThemeZip.Bytes(png)
                }
            }
            dynamicCalendar?.let { calendar ->
                innerMembers["dynamic_icons/"] = folder
                innerMembers["dynamic_icons/com.android.calendar/"] = folder
                if (calendar.usesDaySprites) {
                    // Omitting ic_calendar_background/calendar_background lets HONOR's
                    // CalenderDynamicUpdater fall through to DynamicIconDrawer.createBitmap,
                    // which renders the pack's exact calendar<1..31>.png artwork for today.
                    calendar.dayPngs.toSortedMap().forEach { (day, png) ->
                        innerMembers["dynamic_icons/com.android.calendar/calendar$day.png"] = ThemeZip.Bytes(png)
                    }
                } else {
                    val bg = checkNotNull(calendar.backgroundPng)
                    innerMembers["dynamic_icons/com.android.calendar/ic_calendar_background.png"] = ThemeZip.Bytes(bg)
                    innerMembers["dynamic_icons/com.android.calendar/calendar_background.png"] = ThemeZip.Bytes(bg)
                }
            }
            nestedIcons.outputStream().use { stream ->
                ThemeZip.create(stream, innerMembers, tempDirectory, modifiedMillis)
            }
            nestedLauncher?.let { launcherFile ->
                val themeXml = ThemeDynamicAssets.launcherThemeXml(checkNotNull(dynamicCalendar!!.dateColorHex))
                val launcherMembers = linkedMapOf<String, ThemeZip.Content>(
                    "theme.xml" to ThemeZip.Bytes(themeXml),
                    "night/" to folder,
                    "night/theme.xml" to ThemeZip.Bytes(themeXml),
                )
                launcherFile.outputStream().use { stream ->
                    ThemeZip.create(stream, launcherMembers, tempDirectory, modifiedMillis)
                }
            }
            val unlockPreview = iconsPreview ?: preview
            val extraOuterBytes = (2L * (wallpaper?.size ?: 0)) + (nestedLauncher?.length() ?: 0L)
            validateCompletedArchive(nestedIcons.length(), totalBytes, description.size, preview?.size ?: 0,
                iconsPreview?.size ?: 0, unlockPreview?.size ?: 0, extraOuterBytes)
            val members = linkedMapOf<String, ThemeZip.Content>()
            iconsPreview?.let { members["preview/preview_icons_0.jpg"] = ThemeZip.Bytes(it) }
            unlockPreview?.let { members["preview/preview_unlock_0.jpg"] = ThemeZip.Bytes(it) }
            preview?.let { members["preview/icon_small.jpg"] = ThemeZip.Bytes(it) }
            if (members.isNotEmpty()) members["preview/"] = folder
            members["unlock/theme.xml"] = ThemeZip.Bytes("<HWTheme />".toByteArray(StandardCharsets.UTF_8))
            members["unlock/"] = folder
            wallpaper?.let {
                members["wallpaper/home_wallpaper_0.jpg"] = ThemeZip.Bytes(it)
                members["wallpaper/unlock_wallpaper_0.jpg"] = ThemeZip.Bytes(it)
                members["wallpaper/"] = folder
            }
            nestedLauncher?.let { members["com.hihonor.android.launcher"] = ThemeZip.FileContent(it) }
            members["description.xml"] = ThemeZip.Bytes(description)
            members["icons"] = ThemeZip.FileContent(nestedIcons)
            output.use { ThemeZip.create(it, members, tempDirectory, modifiedMillis) }
        } finally {
            nestedIcons.delete()
            nestedLauncher?.delete()
        }
    }

    /**
     * Streams icons one by one into the nested `icons` ZIP on disk so large
     * whole-pack exports (8,000+ icons) never keep all rendered PNGs in RAM.
     */
    class StreamingIcons(
        private val tempDirectory: File?,
        private val modifiedMillis: Long? = System.currentTimeMillis(),
    ) : AutoCloseable {
        internal val file: File = File.createTempFile("theme-export-icons-", ".zip", tempDirectory)
        private val output = file.outputStream()
        private val zip = ThemeZip.Writer(output, tempDirectory, modifiedMillis)
        private val seen = HashSet<String>()
        var count: Int = 0
            private set
        var totalBytes: Long = 0L
            private set
        private var finished = false
        private var closed = false

        /**
         * True when another icon of [pngBytes] fits within HONOR's 20,000-entry and size budget,
         * reserving worst-case headroom for fallback assets (16 backgrounds + mask + border)
         * and dynamic calendar assets (31 day sprites + 2 directories).
         */
        fun canAccept(
            pngBytes: Int,
            reserveCount: Int = ThemeDynamicAssets.MAX_BACKGROUNDS + 35,
            reserveBytes: Long = (ThemeDynamicAssets.MAX_BACKGROUNDS + 33).toLong() * MAX_ICON_BYTES,
        ): Boolean =
            !finished && !closed &&
                count + 1 + reserveCount <= MAX_ICON_COUNT &&
                totalBytes + pngBytes + reserveBytes <= MAX_TOTAL_ICON_BYTES

        fun addIcon(packageName: String, png: ByteArray) {
            require(!finished && !closed) { "Icon stream is already closed." }
            require(count < MAX_ICON_COUNT) { "Choose between 1 and $MAX_ICON_COUNT icons." }
            require(packageName.length <= 255 && packagePattern.matches(packageName)) {
                "Invalid Android package name: ${packageName.take(80)}"
            }
            require(seen.add(packageName)) { "Duplicate icon package: $packageName" }
            checkPng(png)
            zip.put("$packageName.png", ThemeZip.Bytes(png))
            count++
        }

        internal fun finishWithExtras(fallbackStyle: ThemeFallbackStyle?, dynamicCalendar: ThemeDynamicCalendar?) {
            if (finished) return
            require(count in 1..MAX_ICON_COUNT) { "Choose between 1 and $MAX_ICON_COUNT icons." }
            val activeFallback = fallbackStyle?.takeUnless { it.isEmpty }
            val extraInnerCount = (activeFallback?.let { (if (it.maskPng != null) 1 else 0) + (if (it.borderPng != null) 1 else 0) + it.backgroundPngs.size } ?: 0) +
                (dynamicCalendar?.innerEntryCount ?: 0)
            require(count + extraInnerCount <= MAX_ICON_COUNT) { "Total icon module entries exceed $MAX_ICON_COUNT." }
            val folder = ThemeZip.Bytes(ByteArray(0))
            activeFallback?.let { style ->
                require(style.backgroundPngs.size <= ThemeDynamicAssets.MAX_BACKGROUNDS) { "Too many fallback background icons." }
                style.maskPng?.let { checkPng(it); zip.put("icon_mask.png", ThemeZip.Bytes(it)) }
                style.borderPng?.let { checkPng(it); zip.put("icon_border.png", ThemeZip.Bytes(it)) }
                style.backgroundPngs.forEachIndexed { index, png ->
                    checkPng(png)
                    zip.put("icon_background_$index.png", ThemeZip.Bytes(png))
                }
            }
            dynamicCalendar?.let { calendar ->
                if (calendar.usesDaySprites) {
                    require(calendar.dayPngs.keys.all { it in 1..31 }) { "Calendar day sprites must be numbered 1..31." }
                    zip.put("dynamic_icons/", folder)
                    zip.put("dynamic_icons/com.android.calendar/", folder)
                    calendar.dayPngs.toSortedMap().forEach { (day, png) ->
                        checkPng(png)
                        zip.put("dynamic_icons/com.android.calendar/calendar$day.png", ThemeZip.Bytes(png))
                    }
                } else {
                    val bg = requireNotNull(calendar.backgroundPng) { "Dynamic calendar requires day sprites or a background PNG." }
                    val color = requireNotNull(calendar.dateColorHex) { "Dynamic calendar background requires a date color." }
                    checkPng(bg)
                    require(ThemeDynamicAssets.isValidHexColor(color)) { "Invalid dynamic calendar date color." }
                    zip.put("dynamic_icons/", folder)
                    zip.put("dynamic_icons/com.android.calendar/", folder)
                    zip.put("dynamic_icons/com.android.calendar/ic_calendar_background.png", ThemeZip.Bytes(bg))
                    zip.put("dynamic_icons/com.android.calendar/calendar_background.png", ThemeZip.Bytes(bg))
                }
            }
            finished = true
            zip.close()
            output.close()
        }

        private fun checkPng(bytes: ByteArray) {
            require(bytes.size in pngSignature.size..MAX_ICON_BYTES) { "Icon exceeds the supported PNG size." }
            require(pngSignature.indices.all { bytes[it] == pngSignature[it] }) { "Icon is not a PNG." }
            totalBytes += bytes.size
            if (totalBytes > MAX_TOTAL_ICON_BYTES) throw NoticeException(Notice(Notice.Kind.THEME_ICONS_TOO_LARGE))
        }

        override fun close() {
            if (closed) return
            closed = true
            runCatching { if (!finished) zip.close() }
            runCatching { output.close() }
            file.delete()
        }
    }

    /** Finalizes a streamed icon archive into the outer theme ZIP and closes [output]. */
    fun writeStreamed(
        output: OutputStream,
        title: String,
        sourceLabel: String,
        streamedIcons: StreamingIcons,
        extension: String,
        preview: ByteArray? = null,
        iconsPreview: ByteArray? = null,
        tempDirectory: File? = null,
        designer: String = "Magic Themer",
        briefInfo: String? = null,
        wallpaper: ByteArray? = null,
        modifiedMillis: Long? = System.currentTimeMillis(),
        fallbackStyle: ThemeFallbackStyle? = null,
        dynamicCalendar: ThemeDynamicCalendar? = null,
        version: String = SCHEMA_VERSION,
    ) {
        require(extension == "hnt" || extension == "hwt") { "Choose the hnt or hwt theme format." }
        require(title.isNotBlank() && title.length <= 64) { "Theme title must contain 1–64 characters." }
        require(sourceLabel.isNotBlank() && sourceLabel.length <= 256) { "Icon pack label must contain 1–256 characters." }
        require(isXmlText(title) && isXmlText(sourceLabel)) { "Theme metadata contains invalid XML characters." }
        val resolvedBriefInfo = (briefInfo ?: "Icons converted locally from $sourceLabel.").takeIf { it.isNotBlank() }
        require(designer.length <= 128 && isXmlText(designer)) { "Designer must contain up to 128 valid XML characters." }
        require(resolvedBriefInfo == null || resolvedBriefInfo.length <= 4096 && isXmlText(resolvedBriefInfo)) { "Description must contain up to 4096 valid XML characters." }
        listOfNotNull(preview, iconsPreview, wallpaper).forEach {
            require(it.size in 3..MAX_PREVIEW_BYTES) { "Preview exceeds the supported JPEG size." }
            require(it[0] == 0xff.toByte() && it[1] == 0xd8.toByte() && it[2] == 0xff.toByte()) { "Preview is not a JPEG." }
        }

        val resolvedVersion = version.trim().takeIf { it.isNotEmpty() && it.length <= 32 && isXmlText(it) } ?: SCHEMA_VERSION
        val description = """<?xml version="1.0" encoding="UTF-8"?>
<HwTheme>
    <title>${xmlEscape(title)}</title>
    <title-cn>${xmlEscape(title)}</title-cn>
    <author>${xmlEscape(designer)}</author>
    <designer>${xmlEscape(designer)}</designer>
    <version>${xmlEscape(resolvedVersion)}</version>
    <font>Default</font>
    <font-cn>Default</font-cn>
${resolvedBriefInfo?.let { "    <briefInfo>${xmlEscape(it)}</briefInfo>\n" }.orEmpty()}</HwTheme>
""".toByteArray(StandardCharsets.UTF_8)

        streamedIcons.finishWithExtras(fallbackStyle, dynamicCalendar)
        val nestedLauncher = if (dynamicCalendar?.needsLauncherModule == true) File.createTempFile("theme-export-launcher-", ".zip", tempDirectory) else null
        try {
            val folder = ThemeZip.Bytes(ByteArray(0))
            nestedLauncher?.let { launcherFile ->
                val themeXml = ThemeDynamicAssets.launcherThemeXml(checkNotNull(dynamicCalendar!!.dateColorHex))
                launcherFile.outputStream().use { stream ->
                    ThemeZip.create(stream, linkedMapOf(
                        "theme.xml" to ThemeZip.Bytes(themeXml),
                        "night/" to folder,
                        "night/theme.xml" to ThemeZip.Bytes(themeXml),
                    ), tempDirectory, modifiedMillis)
                }
            }
            val unlockPreview = iconsPreview ?: preview
            val extraOuterBytes = (2L * (wallpaper?.size ?: 0)) + (nestedLauncher?.length() ?: 0L)
            validateCompletedArchive(streamedIcons.file.length(), streamedIcons.totalBytes, description.size, preview?.size ?: 0,
                iconsPreview?.size ?: 0, unlockPreview?.size ?: 0, extraOuterBytes)
            val members = linkedMapOf<String, ThemeZip.Content>()
            iconsPreview?.let { members["preview/preview_icons_0.jpg"] = ThemeZip.Bytes(it) }
            unlockPreview?.let { members["preview/preview_unlock_0.jpg"] = ThemeZip.Bytes(it) }
            preview?.let { members["preview/icon_small.jpg"] = ThemeZip.Bytes(it) }
            if (members.isNotEmpty()) members["preview/"] = folder
            members["unlock/theme.xml"] = ThemeZip.Bytes("<HWTheme />".toByteArray(StandardCharsets.UTF_8))
            members["unlock/"] = folder
            wallpaper?.let {
                members["wallpaper/home_wallpaper_0.jpg"] = ThemeZip.Bytes(it)
                members["wallpaper/unlock_wallpaper_0.jpg"] = ThemeZip.Bytes(it)
                members["wallpaper/"] = folder
            }
            nestedLauncher?.let { members["com.hihonor.android.launcher"] = ThemeZip.FileContent(it) }
            members["description.xml"] = ThemeZip.Bytes(description)
            members["icons"] = ThemeZip.FileContent(streamedIcons.file)
            output.use { ThemeZip.create(it, members, tempDirectory, modifiedMillis) }
        } finally {
            nestedLauncher?.delete()
        }
    }

    /** Include the completed ZIP's headers/compression overhead and every outer member. */
    internal fun validateCompletedArchive(
        innerBytes: Long,
        rawIconBytes: Long,
        descriptionBytes: Int,
        previewBytes: Int,
        iconsPreviewBytes: Int,
        unlockPreviewBytes: Int = 0,
        extraOuterBytes: Long = 0,
    ) {
        if (innerBytes !in 0..ThemeEditor.MAX_MEMBER_BYTES) throw NoticeException(Notice(Notice.Kind.THEME_EXPORT_TOO_LARGE))
        require(rawIconBytes in 0..MAX_TOTAL_ICON_BYTES && descriptionBytes >= 0 && previewBytes >= 0 && iconsPreviewBytes >= 0 && unlockPreviewBytes >= 0 && extraOuterBytes >= 0) { "Invalid packed theme size." }
        val outerMemberBytes = descriptionBytes.toLong() + previewBytes + iconsPreviewBytes + unlockPreviewBytes + extraOuterBytes + 11
        if (rawIconBytes + outerMemberBytes > ThemeEditor.MAX_EXPANDED_BYTES - innerBytes) throw NoticeException(Notice(Notice.Kind.THEME_EXPORT_TOO_LARGE))
    }

    private fun xmlEscape(value: String): String = buildString {
        value.forEach { character ->
            append(when (character) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> "&quot;"
                '\'' -> "&apos;"
                else -> character.toString()
            })
        }
    }

    private fun isXmlText(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val codePoint = Character.codePointAt(value, index)
            if (codePoint != 0x09 && codePoint != 0x0a && codePoint != 0x0d &&
                codePoint !in 0x20..0xd7ff && codePoint !in 0xe000..0xfffd &&
                codePoint !in 0x10000..0x10ffff
            ) return false
            index += Character.charCount(codePoint)
        }
        return true
    }
}
