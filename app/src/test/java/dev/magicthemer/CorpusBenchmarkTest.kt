package dev.magicthemer

import dev.magicthemer.icons.AppFilterParser
import dev.magicthemer.icons.DrawableListParser
import dev.magicthemer.icons.PackFallbackStyle
import dev.magicthemer.icons.ParsedAppFilter
import dev.magicthemer.theme.ThemeArchive
import dev.magicthemer.theme.ThemeDynamicAssets
import dev.magicthemer.theme.ThemeDynamicCalendar
import dev.magicthemer.theme.ThemeFallbackStyle
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Real-pack corpus benchmark exercising Magic Themer's actual AppFilterParser,
 * DrawableListParser, ThemeMappingSelector, ThemeDynamicAssets, and ThemeArchive
 * across a directory of real icon pack APKs.
 *
 * Skipped during standard unit test runs unless -Dmagicthemer.corpusDir=<path> is set.
 */
class CorpusBenchmarkTest {
    private data class PackResult(
        val apkName: String,
        val packageName: String,
        val apkSizeMb: Double,
        val parseStatus: String,
        val appfilterSource: String,
        val appfilterEntries: Int,
        val mappedPackages: Int,
        val drawableCatalogue: Int,
        val missingResources: Int,
        val renderedOk: Int,
        val renderFailures: Int,
        val exportedPngs: Int,
        val verified192x192: Int,
        val badDimPngs: Int,
        val blankPngs: Int,
        val corruptPngs: Int,
        val fallbackAssets: Int,
        val dynamicCalendar: Boolean,
        val exportMs: Long,
        val peakMemMb: Double,
        val hntSizeMb: Double,
        val blankExamples: List<String>,
        val error: String?,
    )

    @Test
    fun benchmarkRealCorpus() {
        val dirPath = (System.getProperty("magicthemer.corpusDir") ?: System.getenv("MAGIC_THEMER_CORPUS_DIR"))
            ?.takeIf { it.isNotBlank() }
        assumeTrue("Set MAGIC_THEMER_CORPUS_DIR or -Dmagicthemer.corpusDir to run corpus benchmark", dirPath != null)
        val corpusDir = File(dirPath!!)
        assumeTrue("Corpus dir does not exist: $corpusDir", corpusDir.isDirectory)

        val apks = corpusDir.listFiles { f -> f.isFile && f.extension.equals("apk", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase(Locale.ROOT) }
            .orEmpty()
        assumeTrue("No APKs found in $corpusDir", apks.isNotEmpty())

        val outJsonPath = (System.getProperty("magicthemer.corpusOut") ?: System.getenv("MAGIC_THEMER_CORPUS_OUT"))
            ?.takeIf { it.isNotBlank() }
        val strictAssert = (System.getProperty("magicthemer.corpusStrict") ?: System.getenv("MAGIC_THEMER_CORPUS_STRICT"))
            ?.equals("true", ignoreCase = true) == true
        val workDir = File(System.getProperty("java.io.tmpdir"), "mt-corpus-bench").apply { mkdirs() }

        val webpBridge = WebpHelper()
        val results = ArrayList<PackResult>(apks.size)

        try {
            for (apk in apks) {
                results += runSinglePack(apk, workDir, webpBridge)
            }
        } finally {
            webpBridge.close()
        }

        printTable(results)

        if (outJsonPath != null) {
            val outFile = File(outJsonPath)
            outFile.parentFile?.mkdirs()
            outFile.writeText(toJson(results), StandardCharsets.UTF_8)
            println("Wrote raw JSON benchmark report to ${outFile.absolutePath}")
        }

        if (strictAssert) {
            val crashes = results.count { it.error != null }
            val badDims = results.sumOf { it.badDimPngs }
            val blanks = results.sumOf { it.blankPngs }
            val corrupt = results.sumOf { it.corruptPngs }
            assertEquals("Expected zero crashes across corpus", 0, crashes)
            assertEquals("Expected zero non-192x192 PNGs across corpus", 0, badDims)
            assertEquals("Expected zero blank PNGs across corpus", 0, blanks)
            assertEquals("Expected zero corrupt PNGs across corpus", 0, corrupt)
        }
    }

    private fun runSinglePack(apk: File, workDir: File, webpHelper: WebpHelper): PackResult {
        System.gc()
        val rt = Runtime.getRuntime()
        fun usedMb(): Double = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0)
        var peakMb = usedMb()
        val t0 = System.nanoTime()
        val apkSizeMb = apk.length() / (1024.0 * 1024.0)

        var pkgName = apk.nameWithoutExtension
        var parseStatus = "ERROR"
        var afSource = "none"
        var afEntries = 0
        var mappedPkgs = 0
        var catalogueCount = 0
        var missingRes = 0
        var renderedOk = 0
        var renderFailures = 0
        var exportedPngs = 0
        var verified192 = 0
        var badDims = 0
        var blankPngs = 0
        var corruptPngs = 0
        var fallbackAssets = 0
        var hasDynCal = false
        var hntSizeMb = 0.0
        val blankExamples = ArrayList<String>()
        var errorMsg: String? = null
        val outHnt = File.createTempFile("bench-", ".hnt", workDir)

        try {
            ApkResourceReader(apk).use { reader ->
                pkgName = reader.packageName
                val (af, src) = readAppFilter(reader)
                afSource = src
                val drawables = readDrawableLists(reader)
                catalogueCount = drawables.size

                if (af == null) {
                    parseStatus = if (drawables.isNotEmpty()) "NO_APPFILTER" else "NO_METADATA"
                } else {
                    parseStatus = "OK"
                    afEntries = af.mappings.size
                    val selected = ThemeMappingSelector.select(af.mappings, emptyList(), includeAll = true)
                    mappedPkgs = selected.size

                    val streaming = ThemeArchive.StreamingIcons(workDir)
                    val renderPool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 6))
                    try {
                        // Render batches in parallel for benchmark speed while streaming sequentially into ThemeArchive.
                        val batchSize = 128
                        for (start in selected.indices step batchSize) {
                            val end = minOf(start + batchSize, selected.size)
                            val chunk = selected.subList(start, end)
                            val futures = chunk.map { mapping ->
                                renderPool.submit(Callable {
                                    val id = reader.drawableId(mapping.drawableName)
                                    if (id == 0) return@Callable Triple(mapping.packageName, null as ByteArray?, 1) // missing
                                    val img = reader.renderDrawable(mapping.drawableName, ICON_SIZE, webpHelper::decode)
                                        ?: return@Callable Triple(mapping.packageName, null as ByteArray?, 2) // render fail
                                    if (ApkResourceReader.isBlank(img)) {
                                        return@Callable Triple(mapping.packageName, null as ByteArray?, 2)
                                    }
                                    val png = ApkResourceReader.encodePng(img)
                                    if (png.size > ThemeArchive.MAX_ICON_BYTES) {
                                        Triple(mapping.packageName, null as ByteArray?, 2)
                                    } else {
                                        Triple(mapping.packageName, png, 0)
                                    }
                                })
                            }
                            for (fut in futures) {
                                val (pkg, png, status) = fut.get()
                                when (status) {
                                    1 -> missingRes++
                                    2 -> renderFailures++
                                    0 -> if (png != null && streaming.canAccept(png.size)) {
                                        streaming.addIcon(pkg, png)
                                        renderedOk++
                                    }
                                }
                            }
                            val u = usedMb()
                            if (u > peakMb) peakMb = u
                        }

                        if (streaming.count > 0) {
                            val fallback = buildFallbackStyle(reader, af.fallbackStyle, webpHelper)
                            if (fallback != null) {
                                fallbackAssets = (if (fallback.maskPng != null) 1 else 0) +
                                    (if (fallback.borderPng != null) 1 else 0) +
                                    fallback.backgroundPngs.size
                            }
                            val dynCal = buildDynamicCalendar(reader, af, webpHelper)
                            hasDynCal = dynCal != null

                            val previewJpg = minimalPreviewJpeg()
                            val safeTitle = ThemeDynamicAssets.sanitizeHonorFilenameStem(pkgName, 60)
                            outHnt.outputStream().use { os ->
                                ThemeArchive.writeStreamed(
                                    output = os,
                                    title = safeTitle,
                                    sourceLabel = pkgName,
                                    streamedIcons = streaming,
                                    extension = "hnt",
                                    preview = previewJpg,
                                    iconsPreview = previewJpg,
                                    tempDirectory = workDir,
                                    fallbackStyle = fallback,
                                    dynamicCalendar = dynCal,
                                )
                            }
                            val goldenOut = System.getenv("MAGIC_THEMER_GOLDEN_OUT")?.takeIf { it.isNotBlank() }
                            if (goldenOut != null && reader.packageName == "com.lknninex.enix") {
                                File(goldenOut).apply { parentFile?.mkdirs(); outHnt.copyTo(this, overwrite = true) }
                            }
                            hntSizeMb = outHnt.length() / (1024.0 * 1024.0)
                            val u = usedMb()
                            if (u > peakMb) peakMb = u

                            // Post-export independent PNG audit of every PNG inside exported .hnt
                            auditExportedHnt(outHnt, renderPool) { name, w, h, isBlank, corrupt ->
                                exportedPngs++
                                if (corrupt) {
                                    corruptPngs++
                                } else {
                                    if (w == ICON_SIZE && h == ICON_SIZE) verified192++ else badDims++
                                    if (isBlank) {
                                        blankPngs++
                                        if (blankExamples.size < 5) blankExamples.add(name)
                                    }
                                }
                            }
                        }
                    } finally {
                        renderPool.shutdownNow()
                        streaming.close()
                    }
                }
            }
        } catch (t: Throwable) {
            errorMsg = "${t.javaClass.simpleName}: ${t.message}"
            parseStatus = "CRASH"
        } finally {
            outHnt.delete()
        }

        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        val uEnd = usedMb()
        if (uEnd > peakMb) peakMb = uEnd

        return PackResult(
            apkName = apk.name,
            packageName = pkgName,
            apkSizeMb = apkSizeMb,
            parseStatus = parseStatus,
            appfilterSource = afSource,
            appfilterEntries = afEntries,
            mappedPackages = mappedPkgs,
            drawableCatalogue = catalogueCount,
            missingResources = missingRes,
            renderedOk = renderedOk,
            renderFailures = renderFailures,
            exportedPngs = exportedPngs,
            verified192x192 = verified192,
            badDimPngs = badDims,
            blankPngs = blankPngs,
            corruptPngs = corruptPngs,
            fallbackAssets = fallbackAssets,
            dynamicCalendar = hasDynCal,
            exportMs = elapsedMs,
            peakMemMb = peakMb,
            hntSizeMb = hntSizeMb,
            blankExamples = blankExamples,
            error = errorMsg,
        )
    }

    private fun readAppFilter(reader: ApkResourceReader): Pair<ParsedAppFilter?, String> {
        // Mirror IconPackRepository.readMetadata order: xml -> raw -> assets
        val xmlId = reader.getIdentifier("appfilter", "xml")
        if (xmlId != 0) {
            val path = reader.resolveResourcePath(xmlId)
            val bytes = path?.let(reader::readEntry)
            if (bytes != null) {
                runCatching {
                    val builder = AppFilterParser.Builder()
                    AxmlParser.parseEvents(bytes, builder::startElement)
                    return builder.build() to "xml($path)"
                }
            }
        }
        val rawId = reader.getIdentifier("appfilter", "raw")
        if (rawId != 0) {
            val path = reader.resolveResourcePath(rawId)
            val bytes = path?.let(reader::readEntry)
            if (bytes != null) {
                runCatching { return AppFilterParser.parse(ByteArrayInputStream(bytes)) to "raw($path)" }
            }
        }
        val assetBytes = reader.readEntry("assets/appfilter.xml")
        if (assetBytes != null) {
            runCatching { return AppFilterParser.parse(ByteArrayInputStream(assetBytes)) to "assets/appfilter.xml" }
        }
        // Fallback: scan any xml/*appfilter* entry in case ARSC lookup missed
        val fallbackXml = reader.allEntries().firstOrNull { it.endsWith("/appfilter.xml") && it.startsWith("res/xml") }
        if (fallbackXml != null) {
            val bytes = reader.readEntry(fallbackXml)
            if (bytes != null) {
                runCatching {
                    val builder = AppFilterParser.Builder()
                    AxmlParser.parseEvents(bytes, builder::startElement)
                    return builder.build() to "xml-scan($fallbackXml)"
                }
            }
        }
        return null to "none"
    }

    private fun readDrawableLists(reader: ApkResourceReader): Set<String> {
        val out = LinkedHashSet<String>()
        val xmlId = reader.getIdentifier("drawable", "xml")
        if (xmlId != 0) {
            reader.resolveResourcePath(xmlId)?.let(reader::readEntry)?.let { bytes ->
                runCatching {
                    val b = DrawableListParser.Builder()
                    AxmlParser.parseEvents(bytes, b::startElement)
                    out += b.build().drawables
                }
            }
        }
        reader.readEntry("assets/drawable.xml")?.let { bytes ->
            runCatching { out += DrawableListParser.parse(ByteArrayInputStream(bytes)).drawables }
        }
        return out
    }

    /**
     * Mirrors MainActivity.buildFallbackStyle() (including blank-asset rejection and
     * minimal non-blank border synthesis).
     */
    private fun buildFallbackStyle(
        reader: ApkResourceReader,
        style: PackFallbackStyle,
        webpHelper: WebpHelper,
    ): ThemeFallbackStyle? {
        if (!style.hasAssets) return null
        val backgroundPngs = ArrayList<ByteArray>()
        var firstBgPixels: IntArray? = null
        for (name in style.backgrounds.take(ThemeDynamicAssets.MAX_BACKGROUNDS)) {
            val img = reader.renderDrawable(name, ICON_SIZE, webpHelper::decode) ?: continue
            val pixels = IntArray(ICON_SIZE * ICON_SIZE).also { img.getRGB(0, 0, ICON_SIZE, ICON_SIZE, it, 0, ICON_SIZE) }
            if (ThemeDynamicAssets.isBlank(pixels)) continue
            val png = ApkResourceReader.encodePng(img)
            if (png.size <= ThemeArchive.MAX_ICON_BYTES) {
                if (firstBgPixels == null) firstBgPixels = pixels
                backgroundPngs += png
            }
        }
        val maskScale = if (backgroundPngs.isNotEmpty()) style.scale else 1f
        var maskPng: ByteArray? = null
        for (name in style.masks) {
            val img = reader.renderDrawable(name, ICON_SIZE, webpHelper::decode) ?: continue
            val src = IntArray(ICON_SIZE * ICON_SIZE).also { img.getRGB(0, 0, ICON_SIZE, ICON_SIZE, it, 0, ICON_SIZE) }
            val honorPixels = ThemeDynamicAssets.invertAlphaToBlackMask(src, ICON_SIZE, ICON_SIZE, maskScale)
            if (ThemeDynamicAssets.isBlank(honorPixels)) continue
            val out = BufferedImage(ICON_SIZE, ICON_SIZE, BufferedImage.TYPE_INT_ARGB).apply {
                setRGB(0, 0, ICON_SIZE, ICON_SIZE, honorPixels, 0, ICON_SIZE)
            }
            val png = ApkResourceReader.encodePng(out)
            if (png.size <= ThemeArchive.MAX_ICON_BYTES) { maskPng = png; break }
        }
        if (maskPng == null && firstBgPixels != null) {
            val silhouette = ThemeDynamicAssets.alphaSilhouetteToBlackMask(firstBgPixels, ICON_SIZE, ICON_SIZE, style.scale)
            if (!ThemeDynamicAssets.isBlank(silhouette)) {
                val out = BufferedImage(ICON_SIZE, ICON_SIZE, BufferedImage.TYPE_INT_ARGB).apply {
                    setRGB(0, 0, ICON_SIZE, ICON_SIZE, silhouette, 0, ICON_SIZE)
                }
                val png = ApkResourceReader.encodePng(out)
                if (png.size <= ThemeArchive.MAX_ICON_BYTES) maskPng = png
            }
        }
        var borderPng: ByteArray? = null
        for (name in style.upons) {
            val img = reader.renderDrawable(name, ICON_SIZE, webpHelper::decode) ?: continue
            val pixels = IntArray(ICON_SIZE * ICON_SIZE).also { img.getRGB(0, 0, ICON_SIZE, ICON_SIZE, it, 0, ICON_SIZE) }
            if (ThemeDynamicAssets.isBlank(pixels)) continue
            val png = ApkResourceReader.encodePng(img)
            if (png.size <= ThemeArchive.MAX_ICON_BYTES) { borderPng = png; break }
        }
        if (borderPng == null && backgroundPngs.isNotEmpty()) {
            val borderPixels = ThemeDynamicAssets.minimalInvisibleBorderPixels(ICON_SIZE)
            val invisible = BufferedImage(ICON_SIZE, ICON_SIZE, BufferedImage.TYPE_INT_ARGB).apply {
                setRGB(0, 0, ICON_SIZE, ICON_SIZE, borderPixels, 0, ICON_SIZE)
            }
            borderPng = ApkResourceReader.encodePng(invisible)
        }
        return ThemeFallbackStyle(maskPng, borderPng, backgroundPngs).takeUnless { it.isEmpty }
    }

    private fun buildDynamicCalendar(
        reader: ApkResourceReader,
        af: ParsedAppFilter,
        webpHelper: WebpHelper,
    ): ThemeDynamicCalendar? {
        val validCals = af.calendarMappings.filter { cal ->
            listOf(1, 8, 15, 22).count { day -> reader.drawableId(cal.prefix + day) != 0 } >= 4
        }
        val chosen = ThemeDynamicAssets.selectCalendarMapping(validCals, emptySet()) ?: return null
        val dayPngs = linkedMapOf<Int, ByteArray>()
        val fallbackSamples = ArrayList<IntArray>()
        for (day in 1..31) {
            val img = reader.renderDrawable(chosen.prefix + day, ICON_SIZE, webpHelper::decode) ?: continue
            val pixels = IntArray(ICON_SIZE * ICON_SIZE).also { img.getRGB(0, 0, ICON_SIZE, ICON_SIZE, it, 0, ICON_SIZE) }
            if (ThemeDynamicAssets.isBlank(pixels)) continue
            val png = ApkResourceReader.encodePng(img)
            if (png.size <= ThemeArchive.MAX_ICON_BYTES) {
                dayPngs[day] = png
                if (day in ThemeDynamicAssets.CALENDAR_SAMPLE_DAYS || fallbackSamples.size < ThemeDynamicAssets.CALENDAR_SAMPLE_DAYS.size) {
                    fallbackSamples += pixels
                }
            }
        }
        if (dayPngs.size == 31) return ThemeDynamicCalendar(dayPngs = dayPngs)
        if (fallbackSamples.size < 4) return null
        val (bgPixels, dateColorHex) = ThemeDynamicAssets.extractBackgroundAndDateColor(
            fallbackSamples.take(ThemeDynamicAssets.CALENDAR_SAMPLE_DAYS.size), ICON_SIZE, ICON_SIZE,
        )
        if (ThemeDynamicAssets.isBlank(bgPixels)) return null
        val out = BufferedImage(ICON_SIZE, ICON_SIZE, BufferedImage.TYPE_INT_ARGB).apply {
            setRGB(0, 0, ICON_SIZE, ICON_SIZE, bgPixels, 0, ICON_SIZE)
        }
        val png = ApkResourceReader.encodePng(out)
        return if (png.size <= ThemeArchive.MAX_ICON_BYTES) ThemeDynamicCalendar(backgroundPng = png, dateColorHex = dateColorHex) else null
    }

    private fun auditExportedHnt(
        hntFile: File,
        pool: java.util.concurrent.ExecutorService,
        onPng: (name: String, w: Int, h: Int, isBlank: Boolean, corrupt: Boolean) -> Unit,
    ) {
        ZipFile(hntFile, StandardCharsets.UTF_8).use { outer ->
            val iconsEntry = outer.getEntry("icons") ?: return
            val tmpIcons = File.createTempFile("audit-icons-", ".zip", hntFile.parentFile)
            try {
                outer.getInputStream(iconsEntry).use { input ->
                    tmpIcons.outputStream().use { input.copyTo(it) }
                }
                ZipFile(tmpIcons, StandardCharsets.UTF_8).use { inner ->
                    val pngEntries = inner.entries().asSequence()
                        .filter { !it.isDirectory && it.name.lowercase(Locale.ROOT).endsWith(".png") }
                        .toList()
                    val batchSize = 256
                    for (start in pngEntries.indices step batchSize) {
                        val end = minOf(start + batchSize, pngEntries.size)
                        val batch = pngEntries.subList(start, end)
                        val futures = batch.map { e ->
                            val raw = inner.getInputStream(e).use { it.readBytes() }
                            pool.submit(Callable {
                                val img = runCatching { ImageIO.read(ByteArrayInputStream(raw)) }.getOrNull()
                                if (img == null) {
                                    arrayOf<Any>(e.name, 0, 0, true, true)
                                } else {
                                    arrayOf<Any>(e.name, img.width, img.height, ApkResourceReader.isBlank(img), false)
                                }
                            })
                        }
                        for (fut in futures) {
                            val r = fut.get()
                            onPng(r[0] as String, r[1] as Int, r[2] as Int, r[3] as Boolean, r[4] as Boolean)
                        }
                    }
                }
            } finally {
                tmpIcons.delete()
            }
        }
    }

    private fun minimalPreviewJpeg(): ByteArray {
        val img = BufferedImage(720, 1280, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color(28, 29, 33)
        g.fillRect(0, 0, 720, 1280)
        g.dispose()
        val baos = ByteArrayOutputStream()
        ImageIO.write(img, "jpg", baos)
        return baos.toByteArray()
    }

    private fun printTable(results: List<PackResult>) {
        println()
        println("=".repeat(142))
        println("MAGIC THEMER REAL-PACK CORPUS BENCHMARK (${results.size} APKs)")
        println("=".repeat(142))
        println(
            String.format(
                Locale.ROOT,
                "%-36s | %-8s | %7s | %6s | %6s | %6s | %5s | %6s | %5s | %7s | %6s | %s",
                "Pack APK", "Parse", "AFItems", "Mapped", "MissRs", "RendOK", "RFail", "PNG192", "Blank", "TimeMs", "PeakMB", "Notes"
            )
        )
        println("-".repeat(142))
        for (r in results) {
            val notes = buildList {
                if (r.badDimPngs > 0) add("badDim=${r.badDimPngs}")
                if (r.corruptPngs > 0) add("corrupt=${r.corruptPngs}")
                if (r.blankExamples.isNotEmpty()) add("blank=${r.blankExamples}")
                if (r.dynamicCalendar) add("dynCal")
                if (r.fallbackAssets > 0) add("fb=${r.fallbackAssets}")
                if (r.error != null) add("ERR:${r.error}")
            }.joinToString(" ")
            println(
                String.format(
                    Locale.ROOT,
                    "%-36s | %-8s | %7d | %6d | %6d | %6d | %5d | %6d | %5d | %7d | %6.1f | %s",
                    r.apkName.take(36), r.parseStatus.take(8), r.appfilterEntries, r.mappedPackages,
                    r.missingResources, r.renderedOk, r.renderFailures, r.verified192x192,
                    r.blankPngs, r.exportMs, r.peakMemMb, notes
                )
            )
        }
        println("-".repeat(142))
        val totalCrashes = results.count { it.error != null }
        val totalPngs = results.sumOf { it.exportedPngs }
        val total192 = results.sumOf { it.verified192x192 }
        val totalBlank = results.sumOf { it.blankPngs }
        val totalBadDim = results.sumOf { it.badDimPngs }
        val totalCorrupt = results.sumOf { it.corruptPngs }
        val totalRFail = results.sumOf { it.renderFailures }
        val maxPeak = results.maxOfOrNull { it.peakMemMb } ?: 0.0
        val totalMs = results.sumOf { it.exportMs }
        println(
            String.format(
                Locale.ROOT,
                "TOTAL: packs=%d, crashes=%d, exportedPngs=%d, verified192x192=%d, badDims=%d, blank=%d, corrupt=%d, renderFailures=%d, totalMs=%d, maxPeakMB=%.1f",
                results.size, totalCrashes, totalPngs, total192, totalBadDim, totalBlank, totalCorrupt, totalRFail, totalMs, maxPeak
            )
        )
        println("=".repeat(142))
    }

    private fun toJson(results: List<PackResult>): String {
        fun esc(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
        val items = results.joinToString(",\n") { r ->
            """  {
    "apkName": ${esc(r.apkName)},
    "packageName": ${esc(r.packageName)},
    "apkSizeMb": ${String.format(Locale.ROOT, "%.2f", r.apkSizeMb)},
    "parseStatus": ${esc(r.parseStatus)},
    "appfilterSource": ${esc(r.appfilterSource)},
    "appfilterEntries": ${r.appfilterEntries},
    "mappedPackages": ${r.mappedPackages},
    "drawableCatalogue": ${r.drawableCatalogue},
    "missingResources": ${r.missingResources},
    "renderedOk": ${r.renderedOk},
    "renderFailures": ${r.renderFailures},
    "exportedPngs": ${r.exportedPngs},
    "verified192x192": ${r.verified192x192},
    "badDimPngs": ${r.badDimPngs},
    "blankPngs": ${r.blankPngs},
    "corruptPngs": ${r.corruptPngs},
    "fallbackAssets": ${r.fallbackAssets},
    "dynamicCalendar": ${r.dynamicCalendar},
    "exportMs": ${r.exportMs},
    "peakMemMb": ${String.format(Locale.ROOT, "%.1f", r.peakMemMb)},
    "hntSizeMb": ${String.format(Locale.ROOT, "%.2f", r.hntSizeMb)},
    "blankExamples": [${r.blankExamples.joinToString(", ") { esc(it) }}],
    "error": ${if (r.error == null) "null" else esc(r.error)}
  }"""
        }
        return "[\n$items\n]\n"
    }

    /** Lazy persistent Python Pillow bridge for decoding WebP icons when encountered. */
    private class WebpHelper : AutoCloseable {
        private var proc: Process? = null
        private var failed = false

        @Synchronized
        fun decode(bytes: ByteArray): BufferedImage? {
            if (failed) return null
            return runCatching {
                val p = proc ?: startProcess().also { proc = it }
                val out = p.outputStream
                val inp = p.inputStream
                val lenHdr = byteArrayOf(
                    ((bytes.size ushr 24) and 0xFF).toByte(),
                    ((bytes.size ushr 16) and 0xFF).toByte(),
                    ((bytes.size ushr 8) and 0xFF).toByte(),
                    (bytes.size and 0xFF).toByte(),
                )
                out.write(lenHdr)
                out.write(bytes)
                out.flush()
                val respHdr = ByteArray(4)
                var read = 0
                while (read < 4) {
                    val r = inp.read(respHdr, read, 4 - read)
                    if (r < 0) return null
                    read += r
                }
                val respLen = ((respHdr[0].toInt() and 0xFF) shl 24) or
                    ((respHdr[1].toInt() and 0xFF) shl 16) or
                    ((respHdr[2].toInt() and 0xFF) shl 8) or
                    (respHdr[3].toInt() and 0xFF)
                if (respLen <= 0) return null
                val pngBytes = ByteArray(respLen)
                var got = 0
                while (got < respLen) {
                    val r = inp.read(pngBytes, got, respLen - got)
                    if (r < 0) return null
                    got += r
                }
                ImageIO.read(ByteArrayInputStream(pngBytes))
            }.onFailure { failed = true }.getOrNull()
        }

        private fun startProcess(): Process {
            val script = """
import sys, struct, io
from PIL import Image
stdin = sys.stdin.buffer
stdout = sys.stdout.buffer
while True:
    hdr = stdin.read(4)
    if len(hdr) < 4: break
    n = struct.unpack('>I', hdr)[0]
    data = stdin.read(n)
    try:
        im = Image.open(io.BytesIO(data)).convert('RGBA')
        buf = io.BytesIO()
        im.save(buf, format='PNG')
        out = buf.getvalue()
        stdout.write(struct.pack('>I', len(out)) + out)
    except Exception:
        stdout.write(struct.pack('>I', 0))
    stdout.flush()
""".trimIndent()
            return ProcessBuilder("python", "-u", "-c", script).start()
        }

        override fun close() {
            runCatching { proc?.destroyForcibly() }
            proc = null
        }
    }

    companion object {
        private const val ICON_SIZE = 192
    }
}
