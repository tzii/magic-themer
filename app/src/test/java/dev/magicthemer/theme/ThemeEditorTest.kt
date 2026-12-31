package dev.magicthemer.theme

import dev.magicthemer.Notice
import dev.magicthemer.NoticeException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThemeEditorTest {
    @get:Rule val folder = TemporaryFolder()

    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aL1sAAAAASUVORK5CYII="
    )
    private val replacementPng = png + byteArrayOf(42)
    private val metadata = """<?xml version="1.0" encoding="UTF-8"?>
        <HnTheme vendor="custom"><title>Original</title><designer>Artist</designer>
        <screen>FHD</screen><version>8.0.37</version><briefInfo>Existing description</briefInfo>
        <!-- keep this --><custom><nested flag="yes">untouched</nested></custom></HnTheme>""".trimIndent().toByteArray()
    private val assets = linkedMapOf(
        "com.example.first.png" to png,
        "res/drawable/com.example.second.png" to png,
        "icon_mask.png" to byteArrayOf(4, 3, 2, 1),
        "theme.xml" to "<icons keep='yes'/>".toByteArray(),
        "dynamic_icons/com.example.clock/config.xml" to "<clock/>".toByteArray(),
        "dynamic_icons/com.example.clock/com.example.clock.png" to png,
    )
    private val unrelated = linkedMapOf(
        "wallpaper/home_wallpaper_0.jpg" to byteArrayOf(3, 7, 9),
        "com.android.systemui" to archive(linkedMapOf("colors.xml" to "<colors/>".toByteArray())),
        "fonts/custom.ttf" to byteArrayOf(10, 20, 30),
        "preview/cover.jpg" to byteArrayOf(1, 5, 8),
    )

    @Test fun opensAndReadsFlatAndNestedStaticIconsWithoutChangingSource() {
        val source = theme()
        val original = source.readBytes()
        val document = ThemeEditor.open(source)
        assertEquals("Original", document.title)
        assertEquals("Artist", document.designer)
        assertEquals("Existing description", document.briefInfo)
        assertEquals(mapOf("com.example.first" to "com.example.first.png", "com.example.second" to "res/drawable/com.example.second.png"), document.iconEntries)
        assertArrayEquals(png, ThemeEditor.readIcon(document, "com.example.first"))
        assertArrayEquals(png, ThemeEditor.readIcon(document, "com.example.second"))
        // Repeated reads reuse the cached inner ZipFile and still release it cleanly on close().
        assertArrayEquals(png, ThemeEditor.readIcon(document, "com.example.first"))
        assertArrayEquals(assets.getValue("theme.xml"), ThemeEditor.readInnerEntry(document, "theme.xml"))
        assertNull(ThemeEditor.readIcon(document, "com.example.missing"))
        assertArrayEquals(original, source.readBytes())
        val cache = document.iconsFile
        assertTrue(cache.isFile)
        ThemeEditor.close(document)
        assertFalse(cache.exists())
        assertNull(ThemeEditor.readIcon(document, "com.example.first"))
        assertArrayEquals(original, source.readBytes())
    }

    @Test fun concurrentReadIconAndCloseNeverLeaksIconsFile() {
        val source = theme()
        val document = ThemeEditor.open(source)
        val cache = document.iconsFile
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val started = java.util.concurrent.CountDownLatch(1)
        val reader = Thread {
            started.countDown()
            try {
                repeat(200) {
                    val bytes = ThemeEditor.readIcon(document, "com.example.first")
                    if (bytes != null) assertArrayEquals(png, bytes)
                }
            } catch (t: Throwable) {
                errors += t
            }
        }
        reader.start()
        started.await()
        Thread.yield()
        ThemeEditor.close(document)
        reader.join(5_000)
        assertTrue("Unexpected error during concurrent readIcon/close: $errors", errors.isEmpty())
        assertFalse(cache.exists())
        assertNull(ThemeEditor.readIcon(document, "com.example.first"))
    }

    @Test fun editsMetadataAndMergesIconsWhilePreservingOtherContents() {
        val source = theme()
        val original = source.readBytes()
        val document = ThemeEditor.open(source)
        val output = edit(document, title = "New & <theme>", designer = "New artist", briefInfo = "Edited description",
            replacements = mapOf("com.example.second" to replacementPng, "org.example.newapp" to png))
        val entries = unzip(output)
        unrelated.forEach { (name, bytes) -> assertArrayEquals("Preserve $name", bytes, entries[name]) }
        val icons = unzip(entries.getValue("icons"))
        assertArrayEquals(png, icons["com.example.first.png"])
        assertArrayEquals(replacementPng, icons["res/drawable/com.example.second.png"])
        assertArrayEquals(png, icons["org.example.newapp.png"])
        assets.filterKeys { !it.endsWith("com.example.first.png") && !it.endsWith("com.example.second.png") }
            .forEach { (name, bytes) -> assertArrayEquals(bytes, icons[name]) }
        val xml = xml(entries.getValue("description.xml"))
        assertEquals("HnTheme", xml.documentElement.tagName)
        assertEquals("custom", xml.documentElement.getAttribute("vendor"))
        assertEquals("New & <theme>", xml.getElementsByTagName("title").item(0).textContent)
        assertEquals("New artist", xml.getElementsByTagName("designer").item(0).textContent)
        assertEquals("Edited description", xml.getElementsByTagName("briefInfo").item(0).textContent)
        assertEquals("8.0.37", xml.getElementsByTagName("version").item(0).textContent)
        assertEquals("untouched", xml.getElementsByTagName("nested").item(0).textContent)
        assertTrue(entries.getValue("description.xml").decodeToString().contains("keep this"))
        assertArrayEquals(original, source.readBytes())
        ThemeEditor.close(document)
    }

    @Test fun unchangedSaveAndIdenticalAssignmentsPreserveTheEntireArchive() {
        val original = theme()
        val document = ThemeEditor.open(original)
        assertArrayEquals(original.readBytes(), edit(document))
        assertArrayEquals(original.readBytes(), edit(document, replacements = mapOf("com.example.first" to png)))
        ThemeEditor.close(document)
    }

    @Test fun iconOnlyEditPreservesOriginalXmlWithoutAddingMissingBlankFields() {
        val description = "<?xml version='1.0' encoding='UTF-8'?>\r\n<HwTheme>\r\n<title>Original</title><designer>Artist</designer><version>12</version>\r\n</HwTheme>\r\n".toByteArray()
        val document = ThemeEditor.open(theme(description = description))
        val saved = unzip(edit(document, replacements = mapOf("com.example.first" to replacementPng)))
        assertArrayEquals(description, saved.getValue("description.xml"))
        assertArrayEquals(replacementPng, unzip(saved.getValue("icons")).getValue("com.example.first.png"))
        ThemeEditor.close(document)
    }

    @Test fun metadataEditsPreserveDeclarationWhitespaceCommentsAndQuotedMarkup() {
        val description = """<?xml version='1.0' encoding='UTF-8'?>
<HwTheme><!-- <title>Fake</title> --><title hint='a > b'><![CDATA[Original]]></title>
<designer>Artist</designer><version>12</version><briefInfo hint='keep' />
<other><title>Nested title</title></other></HwTheme>
""".toByteArray()
        val document = ThemeEditor.open(theme(description = description))
        val saved = unzip(edit(document, title = "A & <B>", briefInfo = "A\rB")).getValue("description.xml")
        val expected = description.decodeToString().replace("<![CDATA[Original]]>", "A &amp; &lt;B&gt;")
            .replace("<briefInfo hint='keep' />", "<briefInfo hint='keep' >A&#13;B</briefInfo>").toByteArray()
        assertArrayEquals(expected, saved)
        assertEquals("A\rB", xml(saved).getElementsByTagName("briefInfo").item(0).textContent)
        ThemeEditor.close(document)
    }

    @Test fun removesOnlyRequestedPackageAndReplaceAllKeepsConfiguration() {
        val document = ThemeEditor.open(theme())
        val removed = unzip(unzip(edit(document, removed = setOf("com.example.first"))).getValue("icons"))
        assertFalse(removed.containsKey("com.example.first.png"))
        assertArrayEquals(png, removed["res/drawable/com.example.second.png"])
        val replaced = unzip(unzip(edit(document, replacements = mapOf("org.example.newapp" to png), replaceAll = true)).getValue("icons"))
        assertEquals(setOf("org.example.newapp.png", "icon_mask.png", "theme.xml", "dynamic_icons/com.example.clock/config.xml", "dynamic_icons/com.example.clock/com.example.clock.png"), replaced.keys)
        assertArrayEquals(assets.getValue("theme.xml"), replaced["theme.xml"])
        assertArrayEquals(png, replaced["dynamic_icons/com.example.clock/com.example.clock.png"])
        ThemeEditor.close(document)
    }

    @Test fun appliesFallbackStyleAndLiveCalendarWhenEditingWithoutTouchingExistingLauncher() {
        val document = ThemeEditor.open(theme())
        val maskPng = png + byteArrayOf(9)
        val calBg = png + byteArrayOf(8)
        val output = ByteArrayOutputStream().also {
            ThemeEditor.write(
                document, it, document.title, document.designer, document.briefInfo, emptyMap(),
                fallbackStyle = ThemeFallbackStyle(maskPng = maskPng, borderPng = png, backgroundPngs = listOf(png)),
                dynamicCalendar = ThemeDynamicCalendar(calBg, "#abcdef"),
            )
        }.toByteArray()
        val outer = unzip(output)
        assertTrue(outer.containsKey("com.hihonor.android.launcher"))
        val inner = unzip(outer.getValue("icons"))
        assertArrayEquals(maskPng, inner["icon_mask.png"])
        assertArrayEquals(png, inner["icon_border.png"])
        assertArrayEquals(png, inner["icon_background_0.png"])
        assertArrayEquals(calBg, inner["dynamic_icons/com.android.calendar/calendar_background.png"])
        ThemeEditor.close(document)

        // If the imported theme already ships its own launcher module, keep it untouched.
        val existingLauncher = archive(mapOf("night/theme.xml" to "<resources/>".toByteArray()))
        val withLauncher = ThemeEditor.open(theme(extras = unrelated + ("com.hihonor.android.launcher" to existingLauncher)))
        assertTrue(withLauncher.hasLauncherModule)
        val edited = ByteArrayOutputStream().also {
            ThemeEditor.write(withLauncher, it, withLauncher.title, withLauncher.designer, withLauncher.briefInfo, emptyMap(),
                dynamicCalendar = ThemeDynamicCalendar(calBg, "#abcdef"))
        }.toByteArray()
        assertArrayEquals(existingLauncher, unzip(edited).getValue("com.hihonor.android.launcher"))
        ThemeEditor.close(withLauncher)

        // Stale icon_background_*.png entries are removed when replacing backgrounds.
        val withOldBgs = ThemeEditor.open(theme(iconEntries = assets + mapOf("icon_background_0.png" to png, "icon_background_1.png" to png)))
        val replacedBgs = ByteArrayOutputStream().also {
            ThemeEditor.write(withOldBgs, it, withOldBgs.title, withOldBgs.designer, withOldBgs.briefInfo, emptyMap(),
                fallbackStyle = ThemeFallbackStyle(backgroundPngs = listOf(replacementPng)))
        }.toByteArray()
        val replacedInner = unzip(unzip(replacedBgs).getValue("icons"))
        assertArrayEquals(replacementPng, replacedInner["icon_background_0.png"])
        assertFalse(replacedInner.containsKey("icon_background_1.png"))
        assertFalse(replacedInner.containsKey("icon_mask.png"))
        ThemeEditor.close(withOldBgs)
    }

    @Test fun newShapeReplacesOldRoundnessLevelsButOtherEditsKeepThem() {
        val old = linkedMapOf("icon_masks/default.png" to png, "icon_masks/round_9.png" to png, "icon_masks/icons_config.xml" to "<old/>".toByteArray())
        fun innerAfter(style: ThemeFallbackStyle?): Map<String, ByteArray> {
            val document = ThemeEditor.open(theme(iconEntries = assets + old))
            val output = ByteArrayOutputStream()
            ThemeEditor.write(document, output, document.title, document.designer, document.briefInfo,
                mapOf("com.example.first" to replacementPng), fallbackStyle = style)
            ThemeEditor.close(document)
            return unzip(unzip(output.toByteArray()).getValue("icons"))
        }
        val untouched = innerAfter(null)
        old.forEach { (name, bytes) -> assertArrayEquals(bytes, untouched[name]) }
        val baked = innerAfter(ThemeFallbackStyle(maskPng = replacementPng, borderPng = png, replacesLevelMasks = true))
        assertTrue(baked.keys.none { it.startsWith("icon_masks/") })
        assertArrayEquals(replacementPng, baked["icon_mask.png"])
        val levels = IconShaper.honorLevels(10).associate { it.first to replacementPng }
        val adjustable = innerAfter(ThemeFallbackStyle(maskPng = replacementPng, borderPng = png, levelMasks = levels, replacesLevelMasks = true))
        assertFalse("icon_masks/round_9.png" in adjustable)
        levels.keys.forEach { assertArrayEquals(replacementPng, adjustable["icon_masks/$it.png"]) }
        assertEquals(IconShaper.HONOR_LEVELS_CONFIG, adjustable.getValue("icon_masks/icons_config.xml").decodeToString())
    }

    @Test fun knowsWhetherHonorClipsAnOpenedThemesIcons() {
        val plain = ThemeEditor.open(theme())
        assertFalse(plain.hasLevelMasks)
        ThemeEditor.close(plain)
        val adjustable = ThemeEditor.open(theme(iconEntries = assets + ("icon_masks/default.png" to png)))
        assertTrue(adjustable.hasLevelMasks)
        ThemeEditor.close(adjustable)
    }

    @Test fun redrawnCalendarKeepsWeekdayLabelsAndAddsNothing() {
        val calendar = "dynamic_icons/com.android.calendar/"
        val old = linkedMapOf("${calendar}calendar1.png" to png, "${calendar}day1_en.png" to png, "${calendar}ic_calendar_background.png" to png)
        val document = ThemeEditor.open(theme(iconEntries = assets + old))
        val output = ByteArrayOutputStream()
        ThemeEditor.write(document, output, document.title, document.designer, document.briefInfo, emptyMap(),
            redrawnEntries = mapOf("${calendar}calendar1.png" to replacementPng, "${calendar}calendar2.png" to replacementPng))
        ThemeEditor.close(document)
        val inner = unzip(unzip(output.toByteArray()).getValue("icons"))
        assertArrayEquals(replacementPng, inner["${calendar}calendar1.png"])
        assertArrayEquals(png, inner["${calendar}day1_en.png"])
        assertArrayEquals(png, inner["${calendar}ic_calendar_background.png"])
        assertFalse("${calendar}calendar2.png" in inner)
    }

    @Test fun replacedIconIsNotHiddenByItsAdaptivePair() {
        val pairs = listOf("com.example.first", "com.example.other").flatMap { listOf("$it/foreground.png" to png, "$it/background.png" to png) }
        val document = ThemeEditor.open(theme(iconEntries = assets + pairs))
        val output = ByteArrayOutputStream()
        ThemeEditor.write(document, output, document.title, document.designer, document.briefInfo, mapOf("com.example.first" to replacementPng),
            supersedeAdaptive = setOf("com.example.first", "com.example.other"))
        ThemeEditor.close(document)
        val inner = unzip(unzip(output.toByteArray()).getValue("icons"))
        assertArrayEquals(replacementPng, inner["com.example.first.png"])
        assertFalse("com.example.first/foreground.png" in inner || "com.example.first/background.png" in inner)
        // The other app got no new icon, so its pair is all it has.
        assertTrue("com.example.other/foreground.png" in inner && "com.example.other/background.png" in inner)
    }

    @Test fun iconStoredOnlyInAFolderGetsATopLevelCopyWhenItsPairGoes() {
        val name = "com.example.second"
        val document = ThemeEditor.open(theme(iconEntries = assets + mapOf("$name/foreground.png" to png, "$name/background.png" to png)))
        val output = ByteArrayOutputStream()
        ThemeEditor.write(document, output, document.title, document.designer, document.briefInfo, mapOf(name to replacementPng), supersedeAdaptive = setOf(name))
        ThemeEditor.close(document)
        val inner = unzip(unzip(output.toByteArray()).getValue("icons"))
        assertFalse("$name/foreground.png" in inner)
        assertArrayEquals(replacementPng, inner["$name.png"])
        assertArrayEquals(replacementPng, inner["res/drawable/$name.png"])
    }

    @Test fun useOriginalAndReplaceAllRemoveAdaptiveLayersButKeepOtherModuleArt() {
        val pair = listOf("foreground.png", "background.png")
        val selected = pair.map { "com.example.first/$it" } + pair.map { "com.example.first.Main/$it" } + "com.example.first.Main.png"
        val uncovered = pair.map { "com.example.uncovered/$it" }
        val unrelatedArt = listOf("dynamic_icons/com.example.first/foreground.png", "com.example.first/extra.png",
            "images/background.png", ":CAMERA.png")
        val document = ThemeEditor.open(theme(iconEntries = assets + (selected + uncovered + unrelatedArt).associateWith { png }))
        try {
            val remove = ThemeEditor.removalTargets(setOf("com.example.first"), mapOf(
                "com.example.first" to listOf("com.example.first.Main", "com.example.uncovered", "com.example.Shared"),
                "com.example.uncovered" to listOf("com.example.Shared"),
            ))
            assertEquals(setOf("com.example.first", "com.example.first.Main"), remove)
            val removed = unzip(unzip(edit(document, removed = remove)).getValue("icons"))
            assertFalse("com.example.first.png" in removed)
            selected.forEach { assertFalse(it in removed) }
            (uncovered + unrelatedArt).forEach { assertArrayEquals(it, png, removed[it]) }

            val replaced = unzip(unzip(edit(document, replacements = mapOf("com.example.new" to replacementPng), replaceAll = true)).getValue("icons"))
            (selected + uncovered).forEach { assertFalse(it in replaced) }
            unrelatedArt.forEach { assertArrayEquals(it, png, replaced[it]) }
            assertArrayEquals(replacementPng, replaced["com.example.new.png"])
        } finally { ThemeEditor.close(document) }
    }

    @Test fun nestedActivityIconCanBeReplacedAndSaved() {
        val cls = "com.example.Launcher\$Main"
        val doc = ThemeEditor.open(theme(iconEntries = assets + ("$cls.png" to png)))
        try {
            val saved = edit(doc, replacements = mapOf(cls to replacementPng))
            assertArrayEquals(replacementPng, unzip(unzip(saved).getValue("icons")).getValue("$cls.png"))
            rejects { edit(doc, replacements = mapOf("../$cls" to replacementPng)) }
        } finally { ThemeEditor.close(doc) }
    }

    @Test fun nestedActivityIsRemovedWithItsAdaptiveLayers() {
        val cls = "com.example.Launcher\$Main"
        val keys = listOf("$cls.png", "$cls/foreground.png", "$cls/background.png")
        val doc = ThemeEditor.open(theme(iconEntries = assets + keys.associateWith { png }))
        try {
            val remove = ThemeEditor.removalTargets(setOf("com.example.first"), mapOf("com.example.first" to listOf(cls)))
            assertTrue(cls in remove)
            for (output in listOf(edit(doc, removed = remove),
                edit(doc, replacements = mapOf("com.example.new" to replacementPng), replaceAll = true))) {
                val icons = unzip(unzip(output).getValue("icons"))
                keys.forEach { assertFalse(it in icons) }
            }
        } finally { ThemeEditor.close(doc) }
    }

    @Test fun metadataTextLimitCountsAcrossSaxChunks() {
        fun source(n: Int) = theme(description = ("<HwTheme><title>A</title><author>" +
            "x".repeat(n) + "&amp;<![CDATA[y]]></author><other>ok</other></HwTheme>").toByteArray())
        ThemeEditor.close(ThemeEditor.open(source(4998)))
        rejects { ThemeEditor.open(source(4999)) }
        rejects { ThemeEditor.checkExportLimits(source(4999)) }
    }

    @Test fun outerEntryLimitIncludesNewWallpaperFilesAndTheirDirectory() {
        fun source(count: Int) = theme(extras = (1..count - 2).associate { "other/$it" to byteArrayOf() })
        fun addWallpaper(count: Int, output: ByteArrayOutputStream) {
            val document = ThemeEditor.open(source(count))
            try {
                ThemeEditor.write(document, output, document.title, document.designer, document.briefInfo, emptyMap(),
                    wallpaper = byteArrayOf(-1, -40, -1))
            } finally { ThemeEditor.close(document) }
        }
        val valid = ByteArrayOutputStream()
        addWallpaper(2_997, valid)
        assertEquals(3_000, unzip(valid.toByteArray()).size)
        val boundary = writeFile(valid.toByteArray())
        ThemeEditor.checkExportLimits(boundary)
        ThemeEditor.close(ThemeEditor.open(boundary))
        val rejected = ByteArrayOutputStream()
        rejects { addWallpaper(2_998, rejected) }
        assertEquals(0, rejected.size())
        val tooMany = source(3_001)
        rejects { ThemeEditor.open(tooMany) }
        rejects { ThemeEditor.checkExportLimits(tooMany) }
    }

    @Test fun descriptionMustStayStrictlyBelowOneMiBWhenOpenedOrEdited() {
        val limit = 1024 * 1024
        val largest = metadata + ByteArray(limit - 1 - metadata.size) { 32 }
        val valid = theme(description = largest)
        assertNotNull(ThemeFileInfo.read(valid))
        val document = ThemeEditor.open(valid)
        try {
            rejects { edit(document, title = document.title + "X") }
        } finally { ThemeEditor.close(document) }
        val tooLarge = theme(description = largest + byteArrayOf(32))
        assertNull(ThemeFileInfo.read(tooLarge))
        rejects { ThemeEditor.checkExportLimits(tooLarge) }
        rejects { ThemeEditor.open(tooLarge) }
    }

    @Test fun packedLimitAppliesToAllWritesIndependentOfExpandedSize() {
        var written = 0L
        val sink = ThemeZip.BoundedOutput(object : OutputStream() {
            override fun write(b: Int) { written++ }
            override fun write(b: ByteArray, off: Int, len: Int) { written += len }
        })
        val block = ByteArray(1024 * 1024)
        repeat(279) { sink.write(block) }
        sink.write(block, 0, block.size - 1)
        rejects { sink.write(block, 0, 2) }
        sink.write(0)
        rejects { sink.write(0) }
        assertEquals(280L * 1024 * 1024, written)
    }

    @Test fun sliderMasksFitUpToTheEntryLimitAndFailClearlyBeyondIt() {
        val style = ThemeFallbackStyle(maskPng = png, borderPng = png, levelMasks = IconShaper.honorLevels(24).associate { it.first to png }, replacesLevelMasks = true)
        assertEquals(8, style.entries().size)
        fun reshape(icons: Int): Int {
            val names = (1..icons).map { "com.example.app$it" }
            val document = ThemeEditor.open(theme(iconEntries = names.associate { "$it.png" to png }))
            return try {
                SpooledIcons(folder.root).use { spool ->
                    names.forEach { spool.add(it, replacementPng) }
                    val output = ByteArrayOutputStream()
                    ThemeEditor.write(document, output, document.title, document.designer, document.briefInfo, spool, fallbackStyle = style)
                    val inner = unzip(unzip(output.toByteArray()).getValue("icons"))
                    names.forEach { assertArrayEquals(replacementPng, inner["$it.png"]) }
                    inner.size
                }
            } finally { ThemeEditor.close(document) }
        }
        assertEquals(20_000, reshape(19_992))
        try { reshape(19_993); fail("Expected too many entries") } catch (failure: NoticeException) {
            assertEquals(Notice.Kind.THEME_ICON_LIMIT, failure.notice.kind)
        }
    }

    @Test fun spooledIconsReadBackAndCleanUp() {
        val directory = folder.newFolder()
        val spool = SpooledIcons(directory)
        spool.add("com.example.a", png); spool.add("com.example.b", replacementPng); spool.add("com.example.a", replacementPng)
        assertEquals(setOf("com.example.a", "com.example.b"), spool.keys)
        assertEquals(2, spool.size)
        assertArrayEquals(replacementPng, spool["com.example.a"])
        assertNull(spool["com.example.c"])
        spool.forEach { (_, bytes) -> assertArrayEquals(replacementPng, bytes) }
        spool.close()
        assertEquals(0, directory.list()!!.size)
    }

    @Test fun replacesAllAliasesAndWarnsAboutAmbiguousPackagePaths() {
        val aliases = LinkedHashMap(assets).apply { put("res/other/com.example.first.png", png) }
        val document = ThemeEditor.open(theme(iconEntries = aliases))
        assertEquals("com.example.first.png", document.iconEntries["com.example.first"])
        assertTrue(document.warnings.any { it.english.contains("several icon paths") })
        val icons = unzip(unzip(edit(document, replacements = mapOf("com.example.first" to replacementPng))).getValue("icons"))
        assertArrayEquals(replacementPng, icons["com.example.first.png"])
        assertArrayEquals(replacementPng, icons["res/other/com.example.first.png"])
        ThemeEditor.close(document)
    }

    @Test fun preservesLegacyRootBriefInfoCaseAndUnchangedMetadataAttributes() {
        val legacy = """<HwTheme flag="legacy"><title role="label">Original</title><designer>Artist</designer><version>6.0.9</version><briefinfo>Existing description</briefinfo><other enabled="yes"/></HwTheme>""".toByteArray()
        val document = ThemeEditor.open(theme(description = legacy))
        assertFalse(document.warnings.any { it.english.contains("legacy Huawei") })
        val metadata = xml(unzip(edit(document, briefInfo = "Updated legacy description")).getValue("description.xml"))
        assertEquals("HwTheme", metadata.documentElement.tagName)
        assertEquals("label", (metadata.getElementsByTagName("title").item(0) as org.w3c.dom.Element).getAttribute("role"))
        assertEquals("Updated legacy description", metadata.getElementsByTagName("briefinfo").item(0).textContent)
        assertEquals(0, metadata.getElementsByTagName("briefInfo").length)
        assertNotNull(metadata.getElementsByTagName("other").item(0))
        ThemeEditor.close(document)
    }

    @Test fun optionalPreviewsReplaceTheirOwnEntriesAndAddMissingEntries() {
        val document = ThemeEditor.open(theme())
        val small = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 1)
        val large = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 2)
        val entries = unzip(edit(document, preview = small, iconsPreview = large))
        assertArrayEquals(small, entries["preview/icon_small.jpg"])
        assertArrayEquals(large, entries["preview/preview_icons_0.jpg"])
        assertArrayEquals(unrelated.getValue("preview/cover.jpg"), entries["preview/cover.jpg"])
        ThemeEditor.close(document)
    }

    @Test fun refreshedIconsPreviewReplacesAMatchingLockScreenPreviewOnly() {
        val old = ThemePreview.withMarker(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 7))
        val fresh = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 8)
        // Same length as the old preview, so the byte comparison (not the size check) decides.
        val authored = ThemePreview.withMarker(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 9))
        val matching = ThemeEditor.open(theme(extras = unrelated + mapOf("preview/preview_icons_0.jpg" to old, "preview/preview_unlock_0.jpg" to old)))
        assertArrayEquals(old, matching.iconsPreview)
        assertTrue(matching.hasCurrentGeneratedPreview)
        val saved = unzip(edit(matching, preview = fresh, iconsPreview = fresh))
        assertArrayEquals(fresh, saved["preview/preview_icons_0.jpg"])
        assertArrayEquals(fresh, saved["preview/preview_unlock_0.jpg"])
        ThemeEditor.close(matching)

        val distinct = ThemeEditor.open(theme(extras = unrelated + mapOf("preview/preview_icons_0.jpg" to old, "preview/preview_unlock_0.jpg" to authored)))
        val kept = unzip(edit(distinct, preview = fresh, iconsPreview = fresh))
        assertArrayEquals(authored, kept["preview/preview_unlock_0.jpg"])
        ThemeEditor.close(distinct)

        val plain = ThemeEditor.open(theme())
        assertNull(plain.iconsPreview)
        assertFalse(plain.hasCurrentGeneratedPreview)
        ThemeEditor.close(plain)
    }

    @Test fun wallpaperIsAddedOrReplacedForHomeAndLockScreen() {
        val wallpaper = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 5)
        val others = unrelated.filterKeys { !it.startsWith("wallpaper/") }
        val plain = ThemeEditor.open(theme(extras = others))
        assertFalse(plain.hasWallpaper)
        val added = ByteArrayOutputStream().also {
            ThemeEditor.write(plain, it, plain.title, plain.designer, plain.briefInfo, emptyMap(), wallpaper = wallpaper)
        }.toByteArray()
        val addedEntries = unzip(added)
        assertArrayEquals(wallpaper, addedEntries[ThemeEditor.HOME_WALLPAPER])
        assertArrayEquals(wallpaper, addedEntries[ThemeEditor.UNLOCK_WALLPAPER])
        assertTrue("wallpaper/" in addedEntries)
        others.forEach { (name, bytes) -> assertArrayEquals(bytes, addedEntries[name]) }
        ThemeEditor.close(plain)
        // The usual fixture already carries a home wallpaper without a folder record.
        val existing = ThemeEditor.open(theme())
        assertTrue(existing.hasWallpaper)
        ThemeEditor.close(existing)

        val reopened = ThemeEditor.open(writeFile(added))
        assertTrue(reopened.hasWallpaper)
        val replacement = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 6)
        val replaced = unzip(ByteArrayOutputStream().also {
            ThemeEditor.write(reopened, it, reopened.title, reopened.designer, reopened.briefInfo, emptyMap(), wallpaper = replacement)
        }.toByteArray())
        assertArrayEquals(replacement, replaced[ThemeEditor.HOME_WALLPAPER])
        assertArrayEquals(replacement, replaced[ThemeEditor.UNLOCK_WALLPAPER])
        assertEquals(1, replaced.keys.count { it == "wallpaper/" })
        rejects { ThemeEditor.write(reopened, ByteArrayOutputStream(), reopened.title, reopened.designer, reopened.briefInfo, emptyMap(), wallpaper = png) }
        ThemeEditor.close(reopened)
    }

    @Test fun rejectsUnsafeOrDuplicateArchivePathsAndDtdBeforeCaching() {
        listOf("../escape", "/absolute", "a/../escape", "a\\escape", "C:/escape", "a//escape").forEach { unsafe ->
            rejects { ThemeEditor.open(theme(extras = mapOf(unsafe to byteArrayOf(1)))) }
        }
        val duplicate = archive(linkedMapOf("description.xml" to metadata, "icons" to archive(assets), "x.txt" to byteArrayOf(1), "y.txt" to byteArrayOf(2)))
        for (index in 0..duplicate.size - 5) {
            if (duplicate.copyOfRange(index, index + 5).contentEquals("y.txt".toByteArray())) "x.txt".toByteArray().copyInto(duplicate, index)
        }
        rejects { ThemeEditor.open(writeFile(duplicate)) }
        rejects { ThemeEditor.open(theme(description = "<!DOCTYPE HnTheme [<!ENTITY e 'blocked'>]><HnTheme><title>&e;</title></HnTheme>".toByteArray())) }
        rejects { ThemeEditor.open(theme(iconEntries = mapOf("../com.example.app.png" to png))) }
        assertTrue(folder.root.listFiles().orEmpty().none { it.name.startsWith("theme-icons-") })
    }

    @Test fun rejectsNonZipMissingModulesInvalidIconsAndMetadataLimits() {
        rejects { ThemeEditor.open(writeFile("not a ZIP".toByteArray())) }
        rejects { ThemeEditor.open(writeFile(archive(mapOf("description.xml" to metadata)))) }
        rejects { ThemeEditor.open(writeFile(archive(mapOf("icons" to archive(assets))))) }
        rejects { ThemeEditor.open(theme(iconEntries = mapOf("com.example.app.png" to byteArrayOf(1, 2, 3)))) }
        rejects { ThemeEditor.open(theme(iconEntries = mapOf("com.example.app.png" to ByteArray(ThemeEditor.MAX_ICON_BYTES + 1)))) }
        rejects { ThemeEditor.open(theme(description = ByteArray(ThemeEditor.MAX_METADATA_BYTES + 1))) }
        rejects { ThemeEditor.open(theme(description = "<OtherTheme/>".toByteArray())) }
        rejects { ThemeEditor.open(theme(description = byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0))) }
        rejects { ThemeEditor.open(theme(description = ("<HnTheme>" + "<nested>".repeat(65) + "</nested>".repeat(65) + "</HnTheme>").toByteArray())) }
    }

    @Test fun validatesReplacementsAndDetectsChangedSourceBeforeOutput() {
        val source = theme()
        val document = ThemeEditor.open(source)
        val destination = ByteArrayOutputStream()
        rejects { ThemeEditor.write(document, destination, "Title", "Artist", "Description", mapOf("../escape" to png)) }
        rejects { ThemeEditor.write(document, destination, "Title", "Artist", "Description", mapOf("com.example.app" to byteArrayOf(1))) }
        rejects { ThemeEditor.write(document, destination, "Title", "Artist", "Description", mapOf("com.example.app" to png), setOf("com.example.app")) }
        rejects { ThemeEditor.write(document, destination, "bad\u0000title", "Artist", "Description", emptyMap()) }
        source.appendBytes(byteArrayOf(1))
        rejects { ThemeEditor.write(document, destination, "Title", "Artist", "Description", emptyMap()) }
        assertEquals(0, destination.size())
        ThemeEditor.close(document)
        assertTrue(folder.root.listFiles().orEmpty().none { it.name.startsWith("theme-edited-") })
    }

    @Test fun memberAndEntryCountBoundsRejectHighlyCompressedArchives() {
        val hugeMember = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("huge.bin"))
                val chunk = ByteArray(32 * 1024)
                repeat((ThemeEditor.MAX_MEMBER_BYTES / chunk.size).toInt()) { zip.write(chunk) }
                zip.write(0)
                zip.closeEntry()
                mapOf("description.xml" to metadata, "icons" to archive(assets)).forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
                }
            }
        }.toByteArray()
        rejects { ThemeEditor.open(writeFile(hugeMember)) }
        val manyEntries = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                repeat(ThemeEditor.MAX_ENTRIES + 1) { zip.putNextEntry(ZipEntry("item$it")); zip.closeEntry() }
            }
        }.toByteArray()
        rejects { ThemeEditor.open(writeFile(manyEntries)) }
    }

    @Test fun preservesObservedRootLauncherAliasesWithoutTreatingThemAsPackages() {
        val aliases = LinkedHashMap(assets).apply {
            put(":CAMERA.png", png)
            put(":LAUNCHER_ACTION_APP_DRAWER.png", png)
        }
        val document = ThemeEditor.open(theme(iconEntries = aliases))
        assertFalse(document.iconEntries.keys.any { it.startsWith(":") })
        val saved = unzip(unzip(edit(document, replacements = mapOf("com.example.first" to replacementPng))).getValue("icons"))
        assertArrayEquals(png, saved[":CAMERA.png"])
        assertArrayEquals(png, saved[":LAUNCHER_ACTION_APP_DRAWER.png"])
        ThemeEditor.close(document)
        listOf("folder/:CAMERA.png", ":camera.png", "C:/drive.png", ":CAMERA/other.png").forEach { unsafe ->
            rejects { ThemeEditor.open(theme(iconEntries = mapOf(unsafe to png))) }
        }
    }

    @Test fun workingHwThemeProfileKeepsAuthorAndVersionAndUpdatesOnlyMatchingLocalizedTitle() {
        val working = """<HwTheme><title>Original</title><title-cn>Original</title-cn><author>Original author</author><designer>Artist</designer><version>12</version><font>Default</font><font-cn>Default</font-cn></HwTheme>""".toByteArray()
        val document = ThemeEditor.open(theme(description = working))
        assertFalse(document.compatibilityRepairAvailable)
        val saved = xml(unzip(edit(document, title = "Edited", designer = "New designer")).getValue("description.xml"))
        assertEquals("HwTheme", saved.documentElement.tagName)
        assertEquals("12", saved.getElementsByTagName("version").item(0).textContent)
        assertEquals("Original author", saved.getElementsByTagName("author").item(0).textContent)
        assertEquals("Edited", saved.getElementsByTagName("title-cn").item(0).textContent)
        ThemeEditor.close(document)
        val localized = ThemeEditor.open(theme(description = working.decodeToString().replace("<title-cn>Original</title-cn>", "<title-cn>本地名称</title-cn>").toByteArray()))
        val unchanged = xml(unzip(edit(localized, title = "Edited")).getValue("description.xml"))
        assertEquals("本地名称", unchanged.getElementsByTagName("title-cn").item(0).textContent)
        ThemeEditor.close(localized)
    }

    @Test fun compatibilityUpgradeRecognizesMinimalLegacyExportsWithCustomizedDesigner() {
        val old = """<HnTheme><title>Old export</title><designer>Magic Themer</designer><screen>FHD</screen><version>8.0.0</version><briefInfo/></HnTheme>""".toByteArray()
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte())
        val original = theme(description = old, iconEntries = mapOf("com.example.first.png" to png), extras = mapOf("preview/preview_icons_0.jpg" to jpeg))
        val originalBytes = original.readBytes()
        val document = ThemeEditor.open(original)
        assertTrue(document.compatibilityRepairAvailable)
        val ordinary = xml(unzip(edit(document)).getValue("description.xml"))
        assertEquals("HnTheme", ordinary.documentElement.tagName)
        val output = ByteArrayOutputStream().also { ThemeEditor.write(document, it, "Repaired", document.designer, document.briefInfo, emptyMap(), upgradeMinimalProfile = true) }.toByteArray()
        val saved = unzip(output)
        assertKnownLocalSizes(output)
        assertKnownLocalSizes(saved.getValue("icons"))
        val xml = xml(saved.getValue("description.xml"))
        assertEquals("HwTheme", xml.documentElement.tagName)
        assertEquals(ThemeArchive.SCHEMA_VERSION, xml.getElementsByTagName("version").item(0).textContent)
        assertEquals("Repaired", xml.getElementsByTagName("title-cn").item(0).textContent)
        assertEquals("Magic Themer", xml.getElementsByTagName("author").item(0).textContent)
        assertEquals("Default", xml.getElementsByTagName("font").item(0).textContent)
        assertEquals(0, xml.getElementsByTagName("screen").length)
        assertArrayEquals(jpeg, saved["preview/preview_unlock_0.jpg"])
        assertEquals("<HWTheme />", saved.getValue("unlock/theme.xml").decodeToString())
        assertArrayEquals(png, unzip(saved.getValue("icons"))["com.example.first.png"])
        assertArrayEquals(originalBytes, original.readBytes())
        ThemeEditor.close(document)

        val customized = ThemeEditor.open(theme(description = old.decodeToString().replace("Magic Themer", "Simo").toByteArray(),
            iconEntries = mapOf("com.example.first.png" to png), extras = emptyMap()))
        assertTrue(customized.compatibilityRepairAvailable)
        val converted = ByteArrayOutputStream().also { ThemeEditor.write(customized, it, customized.title, customized.designer,
            customized.briefInfo, emptyMap(), upgradeMinimalProfile = true) }.toByteArray()
        assertEquals("Simo", xml(unzip(converted).getValue("description.xml")).getElementsByTagName("designer").item(0).textContent)
        val updated = ByteArrayOutputStream().also { ThemeEditor.write(customized, it, customized.title, customized.designer,
            customized.briefInfo, emptyMap(), upgradeMinimalProfile = true, bumpVersion = true, versionFloor = "12.0.4") }.toByteArray()
        assertEquals("12.0.5", xml(unzip(updated).getValue("description.xml")).getElementsByTagName("version").item(0).textContent)
        ThemeEditor.close(customized)
        listOf(old.decodeToString().replace("<HnTheme>", "<HnTheme vendor='custom'>").toByteArray(),
            old.decodeToString().replace("8.0.0", "10.0.0").toByteArray()).forEach { metadata ->
            val other = ThemeEditor.open(theme(description = metadata, iconEntries = mapOf("com.example.first.png" to png), extras = emptyMap()))
            assertFalse(other.compatibilityRepairAvailable)
            rejects { ThemeEditor.write(other, ByteArrayOutputStream(), other.title, other.designer, other.briefInfo, emptyMap(), upgradeMinimalProfile = true) }
            ThemeEditor.close(other)
        }
        val fullTheme = ThemeEditor.open(theme(description = old, iconEntries = mapOf("com.example.first.png" to png)))
        assertFalse(fullTheme.compatibilityRepairAvailable)
        ThemeEditor.close(fullTheme)
    }

    @Test fun fileBackedFullThemeOverOldExpandedBudgetPreservesLargeModules() {
        val inner = folder.newFile("large-icons.zip")
        val chunk = ByteArray(32 * 1024)
        ZipOutputStream(inner.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("configuration.bin"))
            repeat(2048) { zip.write(chunk) }
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("com.example.first.png")); zip.write(png); zip.closeEntry()
        }
        val source = folder.newFile("large-theme.hnt")
        ZipOutputStream(source.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("description.xml")); zip.write(metadata); zip.closeEntry()
            zip.putNextEntry(ZipEntry("icons")); inner.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
            zip.putNextEntry(ZipEntry("wallpaper/home_wallpaper_0.jpg"))
            repeat(2080) { zip.write(chunk) }
            zip.closeEntry()
        }
        val document = ThemeEditor.open(source)
        val saved = folder.newFile("large-theme-edited.hnt")
        ThemeEditor.write(document, saved.outputStream(), "Edited", document.designer, document.briefInfo, mapOf("com.example.first" to replacementPng))
        ZipFile(source).use { before -> ZipFile(saved).use { after ->
            assertEquals(65L * 1024 * 1024, after.getEntry("wallpaper/home_wallpaper_0.jpg").size)
            assertArrayEquals(memberDigest(before, "wallpaper/home_wallpaper_0.jpg"), memberDigest(after, "wallpaper/home_wallpaper_0.jpg"))
        } }
        val reopened = ThemeEditor.open(saved)
        assertArrayEquals(replacementPng, ThemeEditor.readIcon(reopened, "com.example.first"))
        ThemeEditor.close(reopened)
        ThemeEditor.close(document)
    }

    /** Optional local validation; no external theme artwork is a test dependency. */
    @Test fun optionalUserSuppliedWorkingThemeOpensAndRoundTripsUnchangedModules() {
        val path = System.getProperty("magicthemer.compatibilityTheme") ?: System.getenv("MAGIC_THEMER_COMPATIBILITY_THEME")
        assumeTrue("Set MAGIC_THEMER_COMPATIBILITY_THEME to validate a supplied local theme.", !path.isNullOrBlank())
        val source = folder.newFile("user-working-theme.hnt")
        File(requireNotNull(path)).inputStream().use { input -> source.outputStream().use { input.copyTo(it) } }
        val document = ThemeEditor.open(source)
        assertTrue(document.iconEntries.isNotEmpty())
        assertFalse(document.compatibilityRepairAvailable)
        val untouched = folder.newFile("user-working-theme-untouched.hnt")
        ThemeEditor.write(document, untouched.outputStream(), document.title, document.designer, document.briefInfo, emptyMap())
        assertArrayEquals(fileDigest(source), fileDigest(untouched))
        val saved = folder.newFile("user-working-theme-edited.hnt")
        ThemeEditor.write(document, saved.outputStream(), "Compatibility round trip", document.designer, document.briefInfo, emptyMap())
        ZipFile(source).use { before -> ZipFile(saved).use { after ->
            before.entries().asSequence().filter { it.name != "description.xml" && it.name != "icons" }.forEach { entry ->
                assertArrayEquals("Preserve ${entry.name}", memberDigest(before, entry.name), memberDigest(after, entry.name))
            }
            val oldXml = xml(before.getInputStream(before.getEntry("description.xml")).use { it.readBytes() })
            val newXml = xml(after.getInputStream(after.getEntry("description.xml")).use { it.readBytes() })
            assertEquals(oldXml.documentElement.tagName, newXml.documentElement.tagName)
            assertEquals(oldXml.getElementsByTagName("version").item(0).textContent, newXml.getElementsByTagName("version").item(0).textContent)
        } }
        val reopened = ThemeEditor.open(saved)
        assertEquals(document.iconEntries.keys, reopened.iconEntries.keys)
        ThemeEditor.close(reopened)
        ThemeEditor.close(document)
    }

    /** Optional personal diagnostics generated by the same writer used in the APK. */
    @Test fun optionalPhoneEditedThemeRepairsAdditionsUsingUntouchedWorkingBase() {
        val basePath = System.getenv("MAGIC_THEMER_COMPATIBILITY_THEME")
        val editedPath = System.getenv("MAGIC_THEMER_EDITED_THEME")
        assumeTrue("Set both local theme paths for the phone-export comparison.", !basePath.isNullOrBlank() && !editedPath.isNullOrBlank())
        val base = File(requireNotNull(basePath))
        val edited = File(requireNotNull(editedPath))
        val beforeHashes = listOf(fileDigest(base), fileDigest(edited))
        val source = folder.newFile("phone-base.hnt").also { base.inputStream().use { input -> it.outputStream().use { input.copyTo(it) } } }
        val incoming = folder.newFile("phone-edited.hnt").also { edited.inputStream().use { input -> it.outputStream().use { input.copyTo(it) } } }
        val document = ThemeEditor.open(source)
        val edits = ThemeEditor.open(incoming)
        val replacements = linkedMapOf<String, ByteArray>()
        ZipFile(document.iconsFile).use { original -> ZipFile(edits.iconsFile).use { changed ->
            edits.iconEntries.forEach { (pkg, name) ->
                val bytes = changed.getInputStream(changed.getEntry(name)).use { it.readBytes() }
                val old = document.iconEntries[pkg]?.let { original.getInputStream(original.getEntry(it)).use { stream -> stream.readBytes() } }
                if (old == null || !bytes.contentEquals(old)) replacements[pkg] = bytes
            }
        } }
        val headerTest = folder.newFile("Chic V6 Header Test.hnt")
        val fixed = folder.newFile("Chic V6 Fixed.hnt")
        ThemeEditor.write(document, headerTest.outputStream(), "Chic V6 Header Test", document.designer, document.briefInfo, emptyMap())
        ThemeEditor.write(document, fixed.outputStream(), "Chic V6 Fixed", document.designer, document.briefInfo, replacements)
        ZipFile(base).use { original -> ZipFile(fixed).use { output ->
            original.entries().asSequence().filter { it.name !in setOf("description.xml", "icons") }.forEach { entry ->
                assertArrayEquals(entry.name, memberDigest(original, entry.name), memberDigest(output, entry.name))
            }
            assertFalse(output.getInputStream(output.getEntry("description.xml")).use { it.readBytes().decodeToString() }.contains("briefInfo"))
        } }
        val repaired = ThemeEditor.open(fixed)
        assertEquals(document.iconEntries.keys + edits.iconEntries.keys, repaired.iconEntries.keys)
        replacements.forEach { (pkg, bytes) -> assertArrayEquals(bytes, ThemeEditor.readIcon(repaired, pkg)) }
        ThemeEditor.close(repaired)
        ThemeEditor.close(edits)
        ThemeEditor.close(document)
        assertArrayEquals(beforeHashes[0], fileDigest(base)); assertArrayEquals(beforeHashes[1], fileDigest(edited))
        System.getenv("MAGIC_THEMER_DIAGNOSTIC_OUTPUT")?.takeIf { it.isNotBlank() }?.let { directory ->
            val output = File(directory).apply { mkdirs() }
            for (file in listOf(headerTest, fixed)) file.copyTo(File(output, file.name), overwrite = true)
        }
    }

    @Test fun readInnerEntryAndRemovedFallbackEntriesStripOnlySelectedBlankAssets() {
        val entriesWithFallback = LinkedHashMap(assets).apply {
            put("icon_mask.png", png)
            put("icon_border.png", png)
            put("icon_background_0.png", png)
        }
        val document = ThemeEditor.open(theme(iconEntries = entriesWithFallback))
        assertEquals(entriesWithFallback.size, document.innerEntryCount)
        assertEquals(listOf("icon_background_0.png", "icon_border.png", "icon_mask.png"), ThemeEditor.listFallbackEntries(document))
        assertArrayEquals(png, ThemeEditor.readInnerEntry(document, "icon_mask.png"))
        assertEquals(null, ThemeEditor.readInnerEntry(document, "nonexistent.png"))
        val stripped = ByteArrayOutputStream().also { out ->
            ThemeEditor.write(
                document, out, document.title, document.designer, document.briefInfo, emptyMap(),
                removedFallbackEntries = setOf("icon_mask.png"),
                bumpVersion = true,
            )
        }.toByteArray()
        val outer = unzip(stripped)
        val inner = unzip(outer.getValue("icons"))
        assertFalse("icon_mask.png" in inner)
        assertTrue("icon_border.png" in inner)
        assertTrue("icon_background_0.png" in inner)
        assertTrue("com.example.first.png" in inner)
        val patchedVersion = xml(outer.getValue("description.xml")).getElementsByTagName("version").item(0).textContent
        assertEquals("8.0.38", patchedVersion)
        ThemeEditor.close(document)
    }

    @Test fun updateBeatsTheNewestVersionAlreadyOnThePhone() {
        val document = ThemeEditor.open(theme())
        fun version(floor: String?, title: String = document.title): String = ByteArrayOutputStream().also {
            ThemeEditor.write(document, it, title, document.designer, "Changed", emptyMap(), bumpVersion = true, versionFloor = floor)
        }.toByteArray().let { xml(unzip(it).getValue("description.xml")).getElementsByTagName("version").item(0).textContent }
        assertEquals("8.0.38", version(null))
        assertEquals("12.0.4", version("12.0.3"))
        // The saved file is identified without opening it fully.
        val saved = java.io.File.createTempFile("edited", ".hnt").apply { deleteOnExit() }
        saved.outputStream().use { ThemeEditor.write(document, it, "Tom & Jerry", "Ann", "Changed", emptyMap(), bumpVersion = true, versionFloor = "12.0.3") }
        assertEquals(ThemeIdentity("Tom & Jerry", "Ann", "12.0.4"), ThemeFileInfo.read(saved))
        assertEquals("8.0.38", version("7.9.9", "Another theme"))
        // Without an edit the copy stays byte-identical, whatever the floor.
        val untouched = ByteArrayOutputStream().also {
            ThemeEditor.write(document, it, document.title, document.designer, document.briefInfo, emptyMap(), bumpVersion = true, versionFloor = "12.0.3")
        }.toByteArray()
        assertArrayEquals(document.sourceFile.readBytes(), untouched)
        ThemeEditor.close(document)
    }

    @Test fun editingWithPerDayCalendarSpritesReplacesLegacyCalendarBackground() {
        val legacyCalEntries = LinkedHashMap(assets).apply {
            put("dynamic_icons/", ByteArray(0))
            put("dynamic_icons/com.android.calendar/", ByteArray(0))
            put("dynamic_icons/com.android.calendar/ic_calendar_background.png", png)
            put("dynamic_icons/com.android.calendar/calendar_background.png", png)
        }
        val document = ThemeEditor.open(theme(iconEntries = legacyCalEntries))
        val dayPngs = (1..31).associateWith { day -> png + byteArrayOf(day.toByte()) }
        val edited = ByteArrayOutputStream().also { out ->
            ThemeEditor.write(
                document, out, document.title, document.designer, document.briefInfo,
                emptyMap(), dynamicCalendar = ThemeDynamicCalendar(dayPngs = dayPngs),
            )
        }.toByteArray()
        val inner = unzip(unzip(edited).getValue("icons"))
        assertFalse("dynamic_icons/com.android.calendar/ic_calendar_background.png" in inner)
        assertFalse("dynamic_icons/com.android.calendar/calendar_background.png" in inner)
        for (day in 1..31) {
            assertArrayEquals(dayPngs[day], inner["dynamic_icons/com.android.calendar/calendar$day.png"])
        }
        ThemeEditor.close(document)
    }

    private fun fileDigest(file: File): ByteArray = MessageDigest.getInstance("SHA-256").also { digest ->
        file.inputStream().use { input -> val buffer = ByteArray(32 * 1024); while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) } }
    }.digest()

    private fun assertKnownLocalSizes(bytes: ByteArray) {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                assertTrue("Local size is missing: ${entry.name}", entry.size >= 0)
                assertTrue("Local packed size is missing: ${entry.name}", entry.compressedSize >= 0)
                assertTrue("Local CRC is missing: ${entry.name}", entry.crc >= 0)
                zip.readBytes()
            }
        }
    }

    private fun memberDigest(zip: ZipFile, name: String): ByteArray = MessageDigest.getInstance("SHA-256").also { hash ->
        zip.getInputStream(zip.getEntry(name)).use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; hash.update(buffer, 0, count) }
        }
    }.digest()

    private fun theme(description: ByteArray = metadata, iconEntries: Map<String, ByteArray> = assets, extras: Map<String, ByteArray> = unrelated): File =
        writeFile(archive(linkedMapOf("description.xml" to description, "icons" to archive(iconEntries)).apply { putAll(extras) }))

    private fun writeFile(bytes: ByteArray): File = folder.newFile().also { it.writeBytes(bytes) }

    private fun edit(document: ThemeDocument, title: String = document.title, designer: String = document.designer,
        briefInfo: String = document.briefInfo, replacements: Map<String, ByteArray> = emptyMap(),
        removed: Set<String> = emptySet(), replaceAll: Boolean = false, preview: ByteArray? = null, iconsPreview: ByteArray? = null): ByteArray =
        ByteArrayOutputStream().also { ThemeEditor.write(document, it, title, designer, briefInfo, replacements, removed, replaceAll, preview, iconsPreview) }.toByteArray()

    private fun archive(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> entries.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() } }
    }.toByteArray()

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> = linkedMapOf<String, ByteArray>().also { entries ->
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip -> while (true) { val entry = zip.nextEntry ?: break; entries[entry.name] = zip.readBytes() } }
    }

    private fun xml(bytes: ByteArray) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun rejects(block: () -> Unit) {
        try { block(); fail("Expected this input to be rejected") } catch (_: IllegalArgumentException) { }
    }
}
