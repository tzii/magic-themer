package dev.magicthemer.theme

import dev.magicthemer.Notice
import dev.magicthemer.NoticeException
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.SAXParserFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.SAXException
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/** Edits ordinary local ZIP themes without extracting any archive paths. */
object ThemeEditor {
    const val MAX_OUTER_ENTRIES = 3_000
    const val MAX_ENTRIES = 20_000
    const val MAX_ARCHIVE_BYTES = 280L * 1024 * 1024
    const val MAX_EXPANDED_BYTES = 512L * 1024 * 1024
    const val MAX_MEMBER_BYTES = 240L * 1024 * 1024
    // HONOR's check is strict: a description of exactly 1 MiB is already too large.
    const val MAX_METADATA_BYTES = 1024 * 1024 - 1
    const val MAX_ICON_BYTES = 512 * 1024
    const val MAX_PREVIEW_BYTES = 4 * 1024 * 1024
    private const val ICONS_PREVIEW = "preview/preview_icons_0.jpg"
    private const val UNLOCK_PREVIEW = "preview/preview_unlock_0.jpg"
    const val HOME_WALLPAPER = "wallpaper/home_wallpaper_0.jpg"
    const val UNLOCK_WALLPAPER = "wallpaper/unlock_wallpaper_0.jpg"

    private val activityPattern = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+")
    private val launcherAliasPattern = Regex(":[A-Z_]+\\.png")
    private val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    /** A cache from an earlier release may predate the current outer ZIP and metadata limits. */
    internal fun checkExportLimits(file: File) {
        if (file.length() !in 1..MAX_ARCHIVE_BYTES) throw NoticeException(Notice(Notice.Kind.THEME_FILE_TOO_LARGE))
        ZipFile(file, StandardCharsets.UTF_8).use { zip ->
            val entries = checkedEntries(zip, MAX_OUTER_ENTRIES)
            val description = entries.firstOrNull { it.name == "description.xml" }
                ?: throw NoticeException(Notice(Notice.Kind.THEME_NOT_A_THEME))
            require(description.size in 1..MAX_METADATA_BYTES.toLong()) { "Theme metadata must be smaller than 1 MiB." }
            val xml = ByteArrayOutputStream()
            readEntry(zip, description, Budget(), xml, MAX_METADATA_BYTES.toLong())
            parseMetadata(xml.toByteArray())
            if (entries.none { it.name == "icons" }) throw NoticeException(Notice(Notice.Kind.THEME_NO_ICONS_MODULE))
        }
    }

    /** Activity icons take precedence over package icons. Only remove known launcher activities
     * that don't double as another installed app's icon or a shared entry point. */
    internal fun removalTargets(packages: Set<String>, launchers: Map<String, List<String>>): Set<String> {
        val result = packages.toMutableSet()
        val otherActivities = launchers.filterKeys { it !in packages }.values.flatten().toHashSet()
        packages.forEach { pkg ->
            launchers[pkg].orEmpty().filterTo(result) { name ->
                name !in launchers && name !in otherActivities && name.length <= 255 && activityPattern.matches(name)
            }
        }
        return result
    }

    /** [file] must be the app's private working copy; its contents are never changed. */
    fun open(file: File): ThemeDocument {
        if (!file.isFile || file.length() !in 1..MAX_ARCHIVE_BYTES) throw NoticeException(Notice(Notice.Kind.THEME_FILE_TOO_LARGE))
        val cache = File.createTempFile("theme-icons-", ".zip", file.absoluteFile.parentFile)
        try {
            val budget = Budget()
            val scratch = ByteArray(32 * 1024)
            val crc = CRC32()
            val prefixBuf = ByteArray(pngSignature.size)
            var description: ByteArray? = null
            var foundIcons = false
            var iconsDigestBytes: ByteArray? = null
            var outerNames: Set<String> = emptySet()
            var iconsPreview: ByteArray? = null
            ZipFile(file, StandardCharsets.UTF_8).use { zip ->
                val entries = checkedEntries(zip, MAX_OUTER_ENTRIES)
                outerNames = entries.map { it.name }.toSet()
                if (entries.none { it.name == "description.xml" && !it.isDirectory }) throw NoticeException(Notice(Notice.Kind.THEME_NOT_A_THEME))
                if (entries.none { it.name == "icons" && !it.isDirectory }) throw NoticeException(Notice(Notice.Kind.THEME_NO_ICONS_MODULE))
                entries.forEach { entry ->
                    when (entry.name) {
                        "description.xml" -> {
                            require(entry.size <= MAX_METADATA_BYTES) { "Theme metadata must be smaller than 1 MiB." }
                            val buffer = ByteArrayOutputStream(entry.size.toInt().coerceAtLeast(256))
                            readEntry(zip, entry, budget, buffer, MAX_METADATA_BYTES.toLong(), scratch, crc, prefixBuf)
                            description = buffer.toByteArray()
                        }
                        "icons" -> {
                            val iconsHash = MessageDigest.getInstance("SHA-256")
                            BufferedOutputStream(cache.outputStream(), 64 * 1024).use { sink ->
                                readEntry(zip, entry, budget, sink, MAX_MEMBER_BYTES, scratch, crc, prefixBuf, iconsHash)
                                foundIcons = true
                            }
                            iconsDigestBytes = iconsHash.digest()
                        }
                        ICONS_PREVIEW -> if (!entry.isDirectory && entry.size in 3..MAX_PREVIEW_BYTES.toLong()) {
                            val buffer = ByteArrayOutputStream(entry.size.toInt())
                            readEntry(zip, entry, budget, buffer, MAX_PREVIEW_BYTES.toLong(), scratch, crc, prefixBuf)
                            iconsPreview = buffer.toByteArray()
                        } else readEntry(zip, entry, budget, scratch = scratch, crc = crc, prefixBuf = prefixBuf)
                        else -> readEntry(zip, entry, budget, scratch = scratch, crc = crc, prefixBuf = prefixBuf)
                    }
                }
            }
            require(foundIcons) { "Theme icons module could not be read." }
            val xml = parseMetadata(requireNotNull(description))
            val paths = linkedMapOf<String, MutableList<String>>()
            var onlyFlatPackageIcons = true
            var innerEntryCount = 0
            var hasLevelMasks = false
            ZipFile(cache, StandardCharsets.UTF_8).use { zip ->
                val innerEntries = checkedEntries(zip, MAX_ENTRIES)
                innerEntryCount = innerEntries.size
                hasLevelMasks = innerEntries.any { it.name.startsWith(ThemeFallbackStyle.LEVEL_FOLDER) }
                innerEntries.forEach { entry ->
                    val packageName = iconPackage(entry.name)
                    if (packageName != null && !entry.isDirectory) {
                        require(entry.size <= MAX_ICON_BYTES) { "Icon $packageName exceeds 512 KiB." }
                        val prefixLen = readEntry(zip, entry, budget, limit = MAX_ICON_BYTES.toLong(), scratch = scratch, crc = crc, prefixBuf = prefixBuf)
                        require(prefixLen == pngSignature.size && prefixBuf.contentEquals(pngSignature)) { "Icon $packageName is not a PNG." }
                        paths.getOrPut(packageName) { mutableListOf() }.add(entry.name)
                        if (entry.name != "$packageName.png") onlyFlatPackageIcons = false
                    } else {
                        onlyFlatPackageIcons = false
                        readEntry(zip, entry, budget, scratch = scratch, crc = crc, prefixBuf = prefixBuf)
                    }
                }
            }
            val mappedPaths = paths.mapValues { (_, entries) -> entries.sortedWith(compareBy({ it.count { c -> c == '/' } }, { it })) }
            val repairable = onlyFlatPackageIcons && isMinimalOldExport(xml, outerNames)
            val warnings = buildList {
                if (mappedPaths.isEmpty()) add(Notice(Notice.Kind.THEME_NO_STATIC_ICONS))
                if (mappedPaths.values.any { it.size > 1 }) add(Notice(Notice.Kind.THEME_SEVERAL_ICON_PATHS))
                if (repairable) add(Notice(Notice.Kind.THEME_REPAIRABLE))
            }
            return ThemeDocument(
                file.absoluteFile, metadataText(xml, "title"), metadataText(xml, "designer"),
                metadataText(xml, "briefInfo", "briefinfo"), mappedPaths.mapValues { it.value.first() },
                warnings, repairable, "com.hihonor.android.launcher" in outerNames, iconsPreview, HOME_WALLPAPER in outerNames, innerEntryCount, hasLevelMasks, cache, mappedPaths, digest(file), requireNotNull(iconsDigestBytes),
            )
        } catch (failure: Error) {
            cache.delete(); throw failure
        } catch (failure: Exception) {
            cache.delete()
            if (failure is NoticeException) throw failure
            throw NoticeException(Notice(Notice.Kind.THEME_CANNOT_OPEN, listOf(failure.message ?: "invalid archive")), failure)
        }
    }

    fun readIcon(document: ThemeDocument, packageName: String): ByteArray? {
        val name = document.iconEntries[packageName] ?: return null
        return synchronized(document.zipLock) {
            if (document.closed || !document.iconsFile.isFile) return@synchronized null
            val zip = document.iconsZip()
            val entry = zip.getEntry(name) ?: return@synchronized null
            val expected = entry.size.toInt().coerceIn(0, MAX_ICON_BYTES)
            val buffer = ByteArrayOutputStream(expected.coerceAtLeast(64))
            val scratch = ByteArray(expected.coerceIn(1024, 16 * 1024))
            readEntry(zip, entry, Budget(), buffer, MAX_ICON_BYTES.toLong(), scratch)
            buffer.toByteArray()
        }
    }

    /** Reads a single named entry inside the inner `icons` ZIP (e.g., `icon_mask.png`), or null if absent. */
    fun readInnerEntry(document: ThemeDocument, entryName: String): ByteArray? {
        if (entryName.isEmpty() || entryName.contains('\\') || ".." in entryName) return null
        return runCatching {
            synchronized(document.zipLock) {
                if (document.closed || !document.iconsFile.isFile) return@synchronized null
                val zip = document.iconsZip()
                val entry = zip.getEntry(entryName)?.takeUnless { it.isDirectory } ?: return@synchronized null
                if (entry.size !in 1..MAX_ICON_BYTES) return@synchronized null
                val expected = entry.size.toInt()
                val scratch = ByteArray(expected.coerceIn(1024, 16 * 1024))
                ByteArrayOutputStream(expected).also { buffer ->
                    readEntry(zip, entry, Budget(), buffer, MAX_ICON_BYTES.toLong(), scratch)
                }.toByteArray()
            }
        }.getOrNull()
    }

    /** Lists top-level fallback assets (`icon_mask.png`, `icon_border.png`, `icon_background*.png`) in `icons`. */
    fun listFallbackEntries(document: ThemeDocument): List<String> = runCatching {
        synchronized(document.zipLock) {
            if (document.closed || !document.iconsFile.isFile) return@synchronized emptyList()
            document.iconsZip().entries().asSequence()
                .filter { !it.isDirectory && isFallbackAssetName(it.name) }
                .map { it.name }
                .sorted()
                .toList()
        }
    }.getOrDefault(emptyList())

    private fun isFallbackAssetName(name: String): Boolean =
        !name.contains('/') &&
            (name == "icon_mask.png" || name == "icon_border.png" ||
                (name.startsWith("icon_background") && name.endsWith(".png")))

    /** Writes a new theme, preserving unrelated member contents and metadata nodes. */
    fun write(
        document: ThemeDocument,
        output: OutputStream,
        title: String,
        designer: String,
        briefInfo: String,
        replacements: Map<String, ByteArray>,
        removedPackages: Set<String> = emptySet(),
        replaceAllIcons: Boolean = false,
        preview: ByteArray? = null,
        iconsPreview: ByteArray? = null,
        upgradeMinimalProfile: Boolean = false,
        fallbackStyle: ThemeFallbackStyle? = null,
        dynamicCalendar: ThemeDynamicCalendar? = null,
        wallpaper: ByteArray? = null,
        bumpVersion: Boolean = false,
        removedFallbackEntries: Set<String> = emptySet(),
        /** With [bumpVersion], the newest version of this theme already on the phone; the copy must beat it to show up. */
        versionFloor: String? = null,
        /** New contents for entries in `icons` that aren't app icons, such as calendar days; absent entries aren't added. */
        redrawnEntries: Map<String, ByteArray> = emptyMap(),
        /** Replaced packages whose own `<package>/foreground.png` and `background.png` go, because HONOR draws that pair first. */
        supersedeAdaptive: Set<String> = emptySet(),
    ) {
        checkText(title, 64, "Theme title", allowBlank = false)
        checkText(designer, 128, "Designer")
        checkText(briefInfo, 4096, "Description")
        require(replacements.size <= MAX_ENTRIES) { "Too many replacement icons." }
        fun checkReplacementPng(label: String, png: ByteArray) {
            require(png.size in pngSignature.size..MAX_ICON_BYTES && pngSignature.indices.all { png[it] == pngSignature[it] }) {
                "Replacement for $label is not a supported PNG (maximum 512 KiB)."
            }
        }
        replacements.forEach { (name, png) ->
            require(name.length <= 255 && activityPattern.matches(name)) { "Invalid Android package name." }
            checkReplacementPng(name, png)
        }
        val activeFallback = fallbackStyle?.takeUnless { it.isEmpty }
        activeFallback?.let { style ->
            require(style.backgroundPngs.size <= ThemeDynamicAssets.MAX_BACKGROUNDS) { "Too many fallback background icons." }
            style.images().forEach { (name, png) -> checkReplacementPng(name, png) }
        }
        dynamicCalendar?.let { calendar ->
            if (calendar.usesDaySprites) {
                require(calendar.dayPngs.keys.all { it in 1..31 }) { "Calendar day sprites must be numbered 1..31." }
                calendar.dayPngs.toSortedMap().forEach { (day, png) -> checkReplacementPng("calendar$day.png", png) }
            } else {
                val bg = requireNotNull(calendar.backgroundPng) { "Dynamic calendar requires day sprites or a background PNG." }
                val color = requireNotNull(calendar.dateColorHex) { "Dynamic calendar background requires a date color." }
                checkReplacementPng("calendar_background.png", bg)
                require(ThemeDynamicAssets.isValidHexColor(color)) { "Invalid dynamic calendar date color." }
            }
        }
        redrawnEntries.forEach { (name, png) -> checkReplacementPng(name, png) }
        removedPackages.forEach { require(it.length <= 255 && activityPattern.matches(it)) }
        require(replacements.keys.intersect(removedPackages).isEmpty()) { "An icon cannot be replaced and removed at the same time." }
        require(!upgradeMinimalProfile || document.compatibilityRepairAvailable) { "Only the supported minimal legacy profile can use this compatibility conversion." }
        listOfNotNull(preview, iconsPreview, wallpaper).forEach { jpeg ->
            require(jpeg.size in 3..MAX_PREVIEW_BYTES && jpeg[0] == 0xff.toByte() && jpeg[1] == 0xd8.toByte() && jpeg[2] == 0xff.toByte()) {
                "Preview must be a JPEG of at most 4 MiB."
            }
        }
        if (!digest(document.sourceFile).contentEquals(document.sourceDigest)) throw NoticeException(Notice(Notice.Kind.THEME_SOURCE_CHANGED))
        if (!digest(document.iconsFile).contentEquals(document.iconsDigest)) throw NoticeException(Notice(Notice.Kind.THEME_SOURCE_CHANGED))

        val iconChanges = replacements.isNotEmpty() || removedPackages.isNotEmpty() || replaceAllIcons || upgradeMinimalProfile || activeFallback != null || dynamicCalendar != null || removedFallbackEntries.isNotEmpty() || redrawnEntries.isNotEmpty()
        val editedIcons = if (iconChanges) File.createTempFile("theme-edited-", ".zip", document.sourceFile.parentFile) else null
        var addedLauncher: File? = null
        try {
            val innerExpandedBytes = if (editedIcons != null) rewriteIcons(document, editedIcons, replacements, removedPackages, replaceAllIcons, upgradeMinimalProfile, activeFallback, dynamicCalendar, removedFallbackEntries, redrawnEntries, supersedeAdaptive)
                else ZipFile(document.iconsFile, StandardCharsets.UTF_8).use { checkedEntries(it, MAX_ENTRIES).sumOf { entry -> entry.size } }
            ZipFile(document.sourceFile, StandardCharsets.UTF_8).use { source ->
                val entries = checkedEntries(source, MAX_OUTER_ENTRIES)
                val originalXml = ByteArrayOutputStream().also {
                    readEntry(source, source.getEntry("description.xml"), Budget(), it, MAX_METADATA_BYTES.toLong())
                }.toByteArray()
                val xml = parseMetadata(originalXml)
                val metadataChanges = linkedMapOf<String, String>()
                val previousTitle = metadataText(xml, "title")
                if (title != previousTitle && metadataElement(xml, "title-cn")?.textContent == previousTitle) metadataChanges["title-cn"] = title
                if (title != previousTitle) metadataChanges["title"] = title
                if (designer != metadataText(xml, "designer")) metadataChanges["designer"] = designer
                if (briefInfo != metadataText(xml, "briefInfo", "briefinfo")) metadataChanges[metadataElement(xml, "briefInfo", "briefinfo")?.tagName ?: "briefInfo"] = briefInfo
                val hasActualEdits = iconChanges || preview != null || iconsPreview != null || wallpaper != null || metadataChanges.isNotEmpty()
                if (bumpVersion && hasActualEdits && !upgradeMinimalProfile) {
                    val currentVer = metadataText(xml, "version")
                    if (currentVer.isNotEmpty() || versionFloor != null) {
                        metadataChanges["version"] = ThemeMetadata.bumpVersion(ThemeMetadata.newestVersion(listOfNotNull(currentVer, versionFloor)))
                    }
                }
                val newXml = if (upgradeMinimalProfile) {
                    metadataChanges.forEach { (name, value) -> updateMetadata(xml, name, value) }
                    upgradeMetadataProfile(xml, title, designer)
                    if (bumpVersion && versionFloor != null) {
                        ThemeMetadata.newestVersion(listOf(ThemeArchive.SCHEMA_VERSION, ThemeMetadata.bumpVersion(versionFloor)))?.let { updateMetadata(xml, "version", it) }
                    }
                    serializeMetadata(xml).also { parseMetadata(it) }
                } else ThemeMetadata.patch(originalXml, metadataChanges).also { bytes ->
                    require(bytes.size <= MAX_METADATA_BYTES) { "Edited metadata must be smaller than 1 MiB." }
                    val checked = parseMetadata(bytes)
                    require(metadataChanges.all { (name, value) -> metadataText(checked, name) == value }) { "Edited metadata could not be preserved safely." }
                }
                val changed = linkedMapOf<String, ByteArray>()
                if (!newXml.contentEquals(originalXml)) changed["description.xml"] = newXml
                preview?.let { changed["preview/icon_small.jpg"] = it }
                iconsPreview?.let { changed[ICONS_PREVIEW] = it }
                // A lock screen preview that repeated the old icons preview follows the new one.
                if (iconsPreview != null && !upgradeMinimalProfile && document.iconsPreview != null) {
                    entries.firstOrNull { it.name == UNLOCK_PREVIEW && !it.isDirectory && it.size == document.iconsPreview.size.toLong() }?.let { entry ->
                        val unlock = ByteArrayOutputStream().also { readEntry(source, entry, Budget(), it, MAX_PREVIEW_BYTES.toLong()) }.toByteArray()
                        if (unlock.contentEquals(document.iconsPreview)) changed[UNLOCK_PREVIEW] = iconsPreview
                    }
                }
                if (upgradeMinimalProfile) {
                    changed["unlock/theme.xml"] = "<HWTheme />".toByteArray(StandardCharsets.UTF_8)
                    val unlockPreview = iconsPreview ?: preview ?: entries.firstOrNull {
                        it.name == ICONS_PREVIEW || it.name == "preview/icon_small.jpg"
                    }?.let { entry ->
                        ByteArrayOutputStream().also {
                            readEntry(source, entry, Budget(), it, MAX_PREVIEW_BYTES.toLong())
                        }.toByteArray()
                    }
                    unlockPreview?.let { changed[UNLOCK_PREVIEW] = it }
                }
                wallpaper?.let {
                    changed[HOME_WALLPAPER] = it
                    changed[UNLOCK_WALLPAPER] = it
                    if (entries.none { entry -> entry.name == "wallpaper/" }) changed["wallpaper/"] = ByteArray(0)
                }
                if (dynamicCalendar?.needsLauncherModule == true && entries.none { it.name == "com.hihonor.android.launcher" }) {
                    val launcher = File.createTempFile("theme-edited-launcher-", ".zip", document.sourceFile.parentFile)
                    addedLauncher = launcher
                    val themeXml = ThemeDynamicAssets.launcherThemeXml(checkNotNull(dynamicCalendar.dateColorHex))
                    val folder = ThemeZip.Bytes(ByteArray(0))
                    launcher.outputStream().use { stream ->
                        ThemeZip.create(stream, linkedMapOf(
                            "theme.xml" to ThemeZip.Bytes(themeXml),
                            "night/" to folder,
                            "night/theme.xml" to ThemeZip.Bytes(themeXml),
                        ), document.sourceFile.parentFile, System.currentTimeMillis())
                    }
                }
                // Validate the completed output's expanded size before touching the destination.
                var outputBytes = (editedIcons ?: document.iconsFile).length() + (addedLauncher?.length() ?: 0L)
                entries.filter { it.name != "icons" }.forEach { outputBytes += changed[it.name]?.size?.toLong() ?: it.size }
                changed.filterKeys { name -> entries.none { it.name == name } }.values.forEach { outputBytes += it.size }
                require(outputBytes <= MAX_EXPANDED_BYTES - innerExpandedBytes) { "Edited theme data exceeds 512 MiB." }
                val newOuterEntries = changed.keys.count { name -> entries.none { it.name == name } } + if (addedLauncher != null) 1 else 0
                require(entries.size + newOuterEntries <= MAX_OUTER_ENTRIES) { "Edited theme exceeds $MAX_OUTER_ENTRIES outer entries." }

                val changedMembers = linkedMapOf<String, ThemeZip.Content>()
                changed.forEach { (name, bytes) -> changedMembers[name] = ThemeZip.Bytes(bytes) }
                addedLauncher?.let { changedMembers["com.hihonor.android.launcher"] = ThemeZip.FileContent(it) }
                editedIcons?.takeUnless { digest(it).contentEquals(document.iconsDigest) }?.let { changedMembers["icons"] = ThemeZip.FileContent(it) }
                output.use { ThemeZip.rewrite(document.sourceFile, it, changedMembers, normalizeDescriptors = upgradeMinimalProfile) }
            }
        } finally {
            editedIcons?.delete()
            addedLauncher?.delete()
        }
    }

    /** Disposes only the private icons copy made by [open], leaving the source untouched. */
    fun close(document: ThemeDocument) {
        synchronized(document.zipLock) {
            document.closed = true
            document.closeIconsZip()
            document.iconsFile.delete()
        }
    }

    private fun rewriteIcons(
        document: ThemeDocument,
        target: File,
        replacements: Map<String, ByteArray>,
        removed: Set<String>,
        replaceAll: Boolean,
        normalizeDescriptors: Boolean,
        fallbackStyle: ThemeFallbackStyle?,
        dynamicCalendar: ThemeDynamicCalendar?,
        removedFallbackEntries: Set<String>,
        redrawnEntries: Map<String, ByteArray>,
        supersedeAdaptive: Set<String>,
    ): Long {
        val budget = Budget()
        ZipFile(document.iconsFile, StandardCharsets.UTF_8).use { source ->
            val entries = checkedEntries(source, MAX_ENTRIES)
            val existingNames = entries.mapTo(hashSetOf()) { it.name }
            val handled = hashSetOf<String>()
            var writtenCount = 0
            val changes = linkedMapOf<String, ThemeZip.Content>()
            val removedEntries = hashSetOf<String>()
            val extraAssets = linkedMapOf<String, ByteArray>()
            val superseded = if (replaceAll) replacements.keys else supersedeAdaptive.filterTo(linkedSetOf(), replacements::containsKey)
            extraAssets += redrawnEntries.filterKeys(existingNames::contains)
            fallbackStyle?.let { extraAssets += it.entries() }
            dynamicCalendar?.let { calendar ->
                if (calendar.usesDaySprites) {
                    calendar.dayPngs.toSortedMap().forEach { (day, png) ->
                        extraAssets["dynamic_icons/com.android.calendar/calendar$day.png"] = png
                    }
                } else {
                    val bg = checkNotNull(calendar.backgroundPng)
                    extraAssets["dynamic_icons/com.android.calendar/ic_calendar_background.png"] = bg
                    extraAssets["dynamic_icons/com.android.calendar/calendar_background.png"] = bg
                }
            }
            entries.forEach { entry ->
                val name = iconPackage(entry.name).takeUnless { entry.isDirectory }
                val adaptive = adaptivePackage(entry.name)
                when {
                    extraAssets.containsKey(entry.name) -> {
                        val bytes = extraAssets.getValue(entry.name)
                        budget.add(bytes.size.toLong())
                        val unchanged = entry.size == bytes.size.toLong() && source.getInputStream(entry).use { it.readBytes().contentEquals(bytes) }
                        if (!unchanged) changes[entry.name] = ThemeZip.Bytes(bytes)
                        writtenCount++
                    }
                    dynamicCalendar != null &&
                        entry.name.startsWith("dynamic_icons/com.android.calendar/") &&
                        !entry.isDirectory &&
                        !extraAssets.containsKey(entry.name) -> {
                        // Replace previous calendar assets cleanly so stale ic_calendar_background.png
                        // or day*.png entries don't override new per-day sprites (or vice versa).
                        removedEntries.add(entry.name)
                    }
                    ((fallbackStyle != null && !fallbackStyle.isEmpty && isFallbackAssetName(entry.name)) ||
                        (entry.name in removedFallbackEntries && isFallbackAssetName(entry.name))) &&
                        !extraAssets.containsKey(entry.name) -> {
                        removedEntries.add(entry.name)
                    }
                    fallbackStyle?.replacesLevelMasks == true && entry.name.startsWith(ThemeFallbackStyle.LEVEL_FOLDER) -> removedEntries.add(entry.name)
                    // A kept icon whose replacement failed must retain its layers. Explicit
                    // removal and replacing the entire icon set also apply to adaptive-only apps.
                    adaptive != null && (replaceAll || adaptive in removed || adaptive in superseded) -> removedEntries.add(entry.name)
                    name != null && name in removed -> removedEntries.add(entry.name)
                    name != null && replacements.containsKey(name) -> {
                        val bytes = replacements.getValue(name)
                        budget.add(bytes.size.toLong())
                        val unchanged = entry.size == bytes.size.toLong() && source.getInputStream(entry).use { it.readBytes().contentEquals(bytes) }
                        if (!unchanged) changes[entry.name] = ThemeZip.Lazy { replacements.getValue(name) }
                        handled.add(name)
                        writtenCount++
                    }
                    name != null && replaceAll -> removedEntries.add(entry.name)
                    else -> { budget.add(entry.size); writtenCount++ }
                }
            }
            replacements.keys.filter { it !in handled }.sorted().forEach { name ->
                budget.add(replacements.getValue(name).size.toLong())
                changes["$name.png"] = ThemeZip.Lazy { replacements.getValue(name) }
                writtenCount++
            }
            // HONOR looks for a flat icon at the top level, so one only stored deeper can't stand in for the removed pair.
            superseded.filter { name ->
                name in handled && "$name.png" !in existingNames && ("$name/foreground.png" in existingNames || "$name/background.png" in existingNames)
            }.forEach { name ->
                budget.add(replacements.getValue(name).size.toLong())
                changes["$name.png"] = ThemeZip.Lazy { replacements.getValue(name) }
                writtenCount++
            }
            if (dynamicCalendar != null) {
                for (dir in listOf("dynamic_icons/", "dynamic_icons/com.android.calendar/")) {
                    if (dir !in existingNames) {
                        changes[dir] = ThemeZip.Bytes(ByteArray(0))
                        writtenCount++
                    }
                }
            }
            extraAssets.filterKeys { it !in existingNames }.forEach { (entryName, bytes) ->
                budget.add(bytes.size.toLong())
                changes[entryName] = ThemeZip.Bytes(bytes)
                writtenCount++
            }
            if (writtenCount > MAX_ENTRIES) throw NoticeException(Notice(Notice.Kind.THEME_ICON_LIMIT))
            target.outputStream().use { ThemeZip.rewrite(document.iconsFile, it, changes, removedEntries, normalizeDescriptors) }
        }
        require(target.length() <= MAX_MEMBER_BYTES) { "Edited icons module exceeds ${MAX_MEMBER_BYTES / (1024 * 1024)} MiB." }
        return budget.total
    }

    private fun checkedEntries(zip: ZipFile, maxEntries: Int): List<ZipEntry> {
        require(zip.size() <= maxEntries) { "Archive contains more than $maxEntries entries." }
        val seen = hashSetOf<String>()
        return zip.entries().asSequence().map { entry ->
            val name = entry.name
            // Known working themes include flat launcher aliases such as
            // :CAMERA.png. No member is extracted to a path on disk.
            val supportedAlias = launcherAliasPattern.matches(name)
            require(name.isNotEmpty() && name.length <= 512 && !name.startsWith('/') && !name.contains('\\') && (!name.contains(':') || supportedAlias) && name.none { it.code < 32 || it.code == 127 }) { "Archive contains an unsafe entry name." }
            val segments = name.removeSuffix("/").split('/')
            require(segments.none { it.isEmpty() || it == "." || it == ".." }) { "Archive contains an unsafe path." }
            require(seen.add(name)) { "Archive contains duplicate entry: $name" }
            require(entry.size in 0..MAX_MEMBER_BYTES) { "Archive member exceeds ${MAX_MEMBER_BYTES / (1024 * 1024)} MiB: $name" }
            require(entry.method == ZipEntry.STORED || entry.method == ZipEntry.DEFLATED) { "Unsupported ZIP compression method." }
            entry
        }.toList()
    }

    /** Fully reads a member, checking its actual size and CRC; populates [prefixBuf] with leading bytes and returns how many were written. */
    private fun readEntry(
        zip: ZipFile,
        entry: ZipEntry,
        budget: Budget,
        sink: OutputStream? = null,
        limit: Long = MAX_MEMBER_BYTES,
        scratch: ByteArray = ByteArray(32 * 1024),
        crc: CRC32 = CRC32(),
        prefixBuf: ByteArray? = null,
        digest: MessageDigest? = null,
    ): Int {
        require(entry.size in 0..limit) { "Archive member exceeds its supported size: ${entry.name}" }
        crc.reset()
        var prefixCount = 0
        var bytesRead = 0L
        zip.getInputStream(entry).use { input ->
            while (true) {
                val count = input.read(scratch)
                if (count < 0) break
                bytesRead += count
                require(bytesRead <= limit) { "Expanded archive member exceeds its supported size." }
                budget.add(count.toLong())
                crc.update(scratch, 0, count)
                if (prefixBuf != null && prefixCount < prefixBuf.size) {
                    val copy = minOf(count, prefixBuf.size - prefixCount)
                    scratch.copyInto(prefixBuf, prefixCount, 0, copy)
                    prefixCount += copy
                }
                digest?.update(scratch, 0, count)
                sink?.write(scratch, 0, count)
            }
        }
        require(bytesRead == entry.size && crc.value == entry.crc) { "Corrupt ZIP member: ${entry.name}" }
        return prefixCount
    }

    /** Only the two layer names directly under a launcher package, never nested module artwork. */
    private fun adaptivePackage(path: String): String? {
        val layer = path.substringAfter('/', "")
        if (layer != "foreground.png" && layer != "background.png") return null
        return path.substringBefore('/').takeIf { it.length <= 255 && activityPattern.matches(it) }
    }

    private fun iconPackage(path: String): String? {
        if (path.startsWith("dynamic_icons/")) return null
        if (!path.endsWith(".png")) return null
        return path.substringAfterLast('/').removeSuffix(".png").takeIf { it.length <= 255 && activityPattern.matches(it) }
    }

    /** The name, designer and version in a theme's validated `description.xml`. */
    internal fun identity(description: ByteArray): ThemeIdentity = parseMetadata(description).let { xml ->
        ThemeIdentity(metadataText(xml, "title"), metadataText(xml, "designer"), metadataText(xml, "version"))
    }

    private fun parseMetadata(bytes: ByteArray): Document {
        require(bytes.size <= MAX_METADATA_BYTES) { "Theme metadata must be smaller than 1 MiB." }
        val text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        require(!Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE).containsMatchIn(text)) { "Theme XML cannot contain a DTD or entity declaration." }
        checkXmlStructure(text)
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { isXIncludeAware = false }
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        }
        val builder = factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> throw SAXException("External XML entities are not supported.") }
        }
        return builder.parse(InputSource(StringReader(text.removePrefix("\uFEFF")))).also {
            require(it.documentElement.tagName in setOf("HnTheme", "HwTheme")) { "Unsupported theme metadata root." }
            require(it.doctype == null) { "Theme XML cannot contain a DTD." }
        }
    }

    private fun checkXmlStructure(text: String) {
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val reader = factory.newSAXParser().xmlReader
        reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> throw SAXException("External XML entities are not supported.") }
        reader.contentHandler = object : DefaultHandler() {
            private var depth = 0
            private var count = 0
            private var textLength = 0
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (depth == 0) return
                textLength += length
                require(textLength <= 5_000) { "Theme XML text exceeds 5,000 characters." }
            }
            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                textLength = 0
                depth++
                count++
                require(depth <= 64 && count <= MAX_ENTRIES) { "Theme XML is too deeply nested or contains too many elements." }
            }
            override fun endElement(uri: String?, localName: String?, qName: String?) { depth--; textLength = 0 }
        }
        reader.parse(InputSource(StringReader(text.removePrefix("\uFEFF"))))
    }

    private fun metadataElement(document: Document, vararg names: String): Element? =
        (0 until document.documentElement.childNodes.length).map { document.documentElement.childNodes.item(it) }
            .filterIsInstance<Element>().firstOrNull { it.tagName in names }

    private fun metadataText(document: Document, vararg names: String): String = metadataElement(document, *names)?.textContent.orEmpty()

    /** Recognize the exact minimal legacy layout, including copies with edited designer credit. */
    private fun isMinimalOldExport(xml: Document, outerNames: Set<String>): Boolean {
        val root = xml.documentElement
        val expected = setOf("title", "designer", "screen", "version", "briefInfo")
        val children = (0 until root.childNodes.length).map { root.childNodes.item(it) }.filterIsInstance<Element>()
        return root.tagName == "HnTheme" && root.attributes.length == 0 && children.map { it.tagName }.toSet() == expected &&
            children.size == expected.size && children.all { it.attributes.length == 0 && it.childNodes.let { nodes ->
                (0 until nodes.length).none { nodes.item(it) is Element }
            } } && metadataText(xml, "version") == "8.0.0" && metadataText(xml, "screen") == "FHD" &&
            outerNames.all {
                it in setOf("description.xml", "icons", "preview/", "preview/icon_small.jpg", "preview/preview_icons_0.jpg")
            }
    }

    private fun upgradeMetadataProfile(xml: Document, title: String, designer: String) {
        val previousRoot = xml.documentElement
        val newRoot = xml.createElement("HwTheme")
        while (previousRoot.hasChildNodes()) newRoot.appendChild(previousRoot.firstChild)
        xml.replaceChild(newRoot, previousRoot)
        metadataElement(xml, "screen")?.let { xml.documentElement.removeChild(it) }
        updateMetadata(xml, "title-cn", title)
        updateMetadata(xml, "author", designer)
        updateMetadata(xml, "version", ThemeArchive.SCHEMA_VERSION)
        updateMetadata(xml, "font", "Default")
        updateMetadata(xml, "font-cn", "Default")
    }

    private fun updateMetadata(document: Document, name: String, value: String, vararg aliases: String) {
        val existing = metadataElement(document, name, *aliases)
        if (existing != null) {
            // Leave an unchanged element entirely intact, including attributes/children.
            if (existing.textContent != value) existing.textContent = value
        } else document.documentElement.appendChild(document.createElement(name).apply { textContent = value })
    }

    private fun serializeMetadata(document: Document): ByteArray {
        val factory = TransformerFactory.newInstance().apply {
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalStylesheet", "") }
        }
        return ByteArrayOutputStream().also { buffer ->
            factory.newTransformer().apply {
                setOutputProperty(OutputKeys.ENCODING, "UTF-8")
                setOutputProperty(OutputKeys.INDENT, "no")
            }.transform(DOMSource(document), StreamResult(buffer))
        }.toByteArray().also { require(it.size <= MAX_METADATA_BYTES) { "Edited metadata must be smaller than 1 MiB." } }
    }

    private fun checkText(value: String, max: Int, label: String, allowBlank: Boolean = true) {
        require(value.length <= max && (allowBlank || value.isNotBlank())) { "$label must contain ${if (allowBlank) "0" else "1"}–$max characters." }
        var index = 0
        while (index < value.length) {
            val cp = Character.codePointAt(value, index)
            require(cp == 9 || cp == 10 || cp == 13 || cp in 0x20..0xd7ff || cp in 0xe000..0xfffd || cp in 0x10000..0x10ffff) { "$label contains invalid XML characters." }
            index += Character.charCount(cp)
        }
    }

    private fun digest(file: File): ByteArray = MessageDigest.getInstance("SHA-256").also { digest ->
        require(file.isFile && file.length() <= MAX_ARCHIVE_BYTES) { "Theme working file is unavailable or too large." }
        file.inputStream().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
    }.digest()

    private class Budget {
        var total = 0L
            private set
        fun add(bytes: Long) {
            require(bytes >= 0 && bytes <= MAX_EXPANDED_BYTES - total) { "Expanded theme data exceeds 512 MiB." }
            total += bytes
        }
    }
}
