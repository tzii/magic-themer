package dev.magicthemer

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Arc2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-JVM Android APK resource reader (resources.arsc + AXML + raster/vector/adaptive
 * drawable renderer) used strictly by CorpusBenchmarkTest to exercise Magic Themer's
 * real parsers and archive writer against real-world icon pack APKs without an emulator.
 */
internal class ApkResourceReader(val apkFile: File) : AutoCloseable {
    private val zip = ZipFile(apkFile, StandardCharsets.UTF_8)
    private val zipEntries: Set<String> = zip.entries().asSequence().map { it.name }.toHashSet()
    val packageName: String
    private val resById = HashMap<Int, MutableList<ResCandidate>>()
    private val idByTypeAndName = HashMap<String, HashMap<String, Int>>()

    data class ResCandidate(val density: Int, val dataType: Int, val data: Int, val stringVal: String?)

    init {
        val arscBytes = zip.getEntry("resources.arsc")?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
        packageName = if (arscBytes != null) parseArsc(arscBytes) else apkFile.nameWithoutExtension
    }

    override fun close() {
        zip.close()
    }

    fun hasEntry(path: String): Boolean = path in zipEntries
    fun readEntry(path: String): ByteArray? = zip.getEntry(path)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
    fun allEntries(): Set<String> = zipEntries

    fun getIdentifier(name: String, type: String): Int = idByTypeAndName[type]?.get(name) ?: 0

    fun drawableId(name: String): Int {
        val d = getIdentifier(name, "drawable")
        return if (d != 0) d else getIdentifier(name, "mipmap")
    }

    fun resolveResourcePath(resId: Int, depth: Int = 0): String? {
        if (depth > 8) return null
        val candidates = resById[resId] ?: return null
        // Prefer highest-density raster over XML when both exist, else highest-density / anydpi XML
        val sorted = candidates.sortedWith(
            compareByDescending<ResCandidate> { isRasterPath(it.stringVal) }
                .thenByDescending { densityRank(it.density) }
        )
        for (c in sorted) {
            if (c.dataType == TYPE_STRING && c.stringVal != null && c.stringVal in zipEntries) return c.stringVal
            if (c.dataType == TYPE_REFERENCE && c.data != 0 && c.data != resId) {
                resolveResourcePath(c.data, depth + 1)?.let { return it }
            }
        }
        return null
    }

    fun resolveColor(resId: Int, depth: Int = 0): Int? {
        if (depth > 8) return null
        // Handle Android Material You dynamic system colors (SDK 31+) with sensible defaults
        if ((resId ushr 24) == 0x01) {
            return when (resId) {
                0x0106000b -> 0xFFFFFFFF.toInt() // white
                0x0106000c -> 0xFF000000.toInt() // black
                0x0106000d -> 0x00000000         // transparent
                else -> {
                    // system_accent1_*, system_neutral1_* etc.
                    val low = resId and 0xFF
                    if (low % 2 == 0) 0xFF2B4C7E.toInt() else 0xFFD6E4FF.toInt()
                }
            }
        }
        val candidates = resById[resId] ?: return null
        for (c in candidates) {
            when (c.dataType) {
                TYPE_INT_COLOR_ARGB8, TYPE_INT_COLOR_RGB8, TYPE_INT_COLOR_ARGB4, TYPE_INT_COLOR_RGB4 -> return c.data
                TYPE_REFERENCE -> if (c.data != 0 && c.data != resId) resolveColor(c.data, depth + 1)?.let { return it }
            }
        }
        return null
    }

    fun renderDrawable(name: String, size: Int, webpDecoder: ((ByteArray) -> BufferedImage?)? = null): BufferedImage? {
        val id = drawableId(name)
        if (id != 0) return renderResourceId(id, size, webpDecoder, 0)
        // Fallback: direct filename lookup if ARSC lacked entry
        val direct = zipEntries.firstOrNull {
            (it.startsWith("res/drawable") || it.startsWith("res/mipmap")) &&
                it.substringAfterLast('/').substringBeforeLast('.') == name
        } ?: return null
        return renderPath(direct, size, webpDecoder, 0)
    }

    fun renderResourceId(resId: Int, size: Int, webpDecoder: ((ByteArray) -> BufferedImage?)?, depth: Int): BufferedImage? {
        if (depth > 8) return null
        val candidates = resById[resId]
        if (candidates != null) {
            val sorted = candidates.sortedWith(
                compareByDescending<ResCandidate> { isRasterPath(it.stringVal) }
                    .thenByDescending { densityRank(it.density) }
            )
            for (c in sorted) {
                when (c.dataType) {
                    TYPE_STRING -> if (c.stringVal != null && c.stringVal in zipEntries) {
                        renderPath(c.stringVal, size, webpDecoder, depth + 1)?.let { return it }
                    }
                    TYPE_REFERENCE -> if (c.data != 0 && c.data != resId) {
                        renderResourceId(c.data, size, webpDecoder, depth + 1)?.let { return it }
                    }
                    TYPE_INT_COLOR_ARGB8, TYPE_INT_COLOR_RGB8, TYPE_INT_COLOR_ARGB4, TYPE_INT_COLOR_RGB4 -> {
                        return solidImage(size, c.data)
                    }
                }
            }
        }
        resolveColor(resId, depth)?.let { return solidImage(size, it) }
        return null
    }

    private fun renderPath(path: String, size: Int, webpDecoder: ((ByteArray) -> BufferedImage?)?, depth: Int): BufferedImage? {
        if (depth > 8) return null
        val bytes = readEntry(path) ?: return null
        val lower = path.lowercase(Locale.ROOT)
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            val src = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull() ?: return null
            return scaleToSquare(src, size)
        }
        if (lower.endsWith(".webp")) {
            val src = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull()
                ?: webpDecoder?.invoke(bytes)
                ?: return null
            return scaleToSquare(src, size)
        }
        if (lower.endsWith(".xml") || (bytes.size >= 4 && bytes[0] == 0x03.toByte() && bytes[1] == 0x00.toByte())) {
            return renderXmlDrawable(bytes, size, webpDecoder, depth)
        }
        return null
    }

    private fun renderXmlDrawable(bytes: ByteArray, size: Int, webpDecoder: ((ByteArray) -> BufferedImage?)?, depth: Int): BufferedImage? {
        val doc = runCatching { AxmlParser.parseTree(bytes) }.getOrNull() ?: return null
        return when (doc.name) {
            "vector" -> renderVector(doc, size)
            "adaptive-icon" -> renderAdaptive(doc, size, webpDecoder, depth)
            "bitmap" -> {
                val srcAttr = doc.attr("src")
                if (srcAttr?.resId != null) renderResourceId(srcAttr.resId, size, webpDecoder, depth + 1) else null
            }
            "inset", "scale", "rotate", "clip" -> {
                val drAttr = doc.attr("drawable")
                if (drAttr?.resId != null) renderResourceId(drAttr.resId, size, webpDecoder, depth + 1)
                else doc.children.firstNotNullOfOrNull { child -> renderElementDrawable(child, size, webpDecoder, depth + 1) }
            }
            "layer-list" -> {
                val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
                val g = out.createGraphics()
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                var drewAny = false
                for (item in doc.children) {
                    val drAttr = item.attr("drawable")
                    val layer = if (drAttr?.resId != null) renderResourceId(drAttr.resId, size, webpDecoder, depth + 1)
                    else item.children.firstNotNullOfOrNull { renderElementDrawable(it, size, webpDecoder, depth + 1) }
                    if (layer != null) {
                        g.drawImage(layer, 0, 0, size, size, null)
                        drewAny = true
                    }
                }
                g.dispose()
                if (drewAny) out else null
            }
            "shape" -> renderShape(doc, size)
            "selector" -> {
                val first = doc.children.firstOrNull { it.attr("drawable")?.resId != null }
                first?.attr("drawable")?.resId?.let { renderResourceId(it, size, webpDecoder, depth + 1) }
            }
            else -> null
        }
    }

    private fun renderElementDrawable(el: AxmlNode, size: Int, webpDecoder: ((ByteArray) -> BufferedImage?)?, depth: Int): BufferedImage? = when (el.name) {
        "vector" -> renderVector(el, size)
        "adaptive-icon" -> renderAdaptive(el, size, webpDecoder, depth)
        "shape" -> renderShape(el, size)
        "bitmap" -> el.attr("src")?.resId?.let { renderResourceId(it, size, webpDecoder, depth + 1) }
        else -> null
    }

    private fun renderAdaptive(root: AxmlNode, size: Int, webpDecoder: ((ByteArray) -> BufferedImage?)?, depth: Int): BufferedImage? {
        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        var drewAny = false
        for (layerName in listOf("background", "foreground")) {
            val layerNode = root.children.firstOrNull { it.name == layerName } ?: continue
            val dr = layerNode.attr("drawable")
            val img = when {
                dr?.color != null -> solidImage(size, dr.color)
                dr?.resId != null -> renderResourceId(dr.resId, size, webpDecoder, depth + 1)
                layerNode.children.isNotEmpty() -> layerNode.children.firstNotNullOfOrNull { renderElementDrawable(it, size, webpDecoder, depth + 1) }
                else -> null
            }
            if (img != null) {
                g.drawImage(img, 0, 0, size, size, null)
                drewAny = true
            }
        }
        g.dispose()
        return if (drewAny) out else null
    }

    private fun renderShape(shape: AxmlNode, size: Int): BufferedImage? {
        val solid = shape.children.firstOrNull { it.name == "solid" }?.attr("color")
        val argb = resolveAttrColor(solid) ?: 0xFFFFFFFF.toInt()
        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(argb, true)
        val kind = shape.attr("shape")?.intVal ?: 0
        if (kind == 1) g.fillOval(0, 0, size, size) else g.fillRect(0, 0, size, size)
        g.dispose()
        return out
    }

    private fun renderVector(root: AxmlNode, size: Int): BufferedImage? {
        val vw = root.attr("viewportWidth")?.floatVal ?: root.attr("width")?.floatVal ?: 24f
        val vh = root.attr("viewportHeight")?.floatVal ?: root.attr("height")?.floatVal ?: 24f
        if (vw <= 0f || vh <= 0f) return null
        val tintColor = resolveAttrColor(root.attr("tint"))

        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.scale(size.toDouble() / vw, size.toDouble() / vh)

        var drew = false
        fun walk(node: AxmlNode, parentTx: AffineTransform) {
            when (node.name) {
                "group" -> {
                    val tx = AffineTransform(parentTx)
                    val px = node.attr("pivotX")?.floatVal?.toDouble() ?: 0.0
                    val py = node.attr("pivotY")?.floatVal?.toDouble() ?: 0.0
                    val trX = node.attr("translateX")?.floatVal?.toDouble() ?: 0.0
                    val trY = node.attr("translateY")?.floatVal?.toDouble() ?: 0.0
                    val scX = node.attr("scaleX")?.floatVal?.toDouble() ?: 1.0
                    val scY = node.attr("scaleY")?.floatVal?.toDouble() ?: 1.0
                    val rot = node.attr("rotation")?.floatVal?.toDouble() ?: 0.0
                    tx.translate(trX + px, trY + py)
                    if (rot != 0.0) tx.rotate(Math.toRadians(rot))
                    if (scX != 1.0 || scY != 1.0) tx.scale(scX, scY)
                    tx.translate(-px, -py)
                    for (c in node.children) walk(c, tx)
                }
                "path" -> {
                    val d = node.attr("pathData")?.stringVal ?: return
                    val fillType = node.attr("fillType")?.intVal ?: 0
                    val path = parseSvgPath(d, if (fillType == 1) Path2D.WIND_EVEN_ODD else Path2D.WIND_NON_ZERO) ?: return
                    val saved = g.transform
                    g.transform(parentTx)
                    val fillArgb = resolveAttrColor(node.attr("fillColor"))
                    val fillAlpha = (node.attr("fillAlpha")?.floatVal ?: 1f).coerceIn(0f, 1f)
                    if (fillArgb != null && ((fillArgb ushr 24) and 0xFF) > 0 && fillAlpha > 0f) {
                        val effective = tintColor ?: fillArgb
                        val a = (((effective ushr 24) and 0xFF) * fillAlpha).toInt().coerceIn(0, 255)
                        if (a > 0) {
                            g.color = Color((a shl 24) or (effective and 0x00FFFFFF), true)
                            g.fill(path)
                            drew = true
                        }
                    }
                    val strokeArgb = resolveAttrColor(node.attr("strokeColor"))
                    val strokeWidth = node.attr("strokeWidth")?.floatVal ?: 0f
                    val strokeAlpha = (node.attr("strokeAlpha")?.floatVal ?: 1f).coerceIn(0f, 1f)
                    if (strokeArgb != null && strokeWidth > 0f && strokeAlpha > 0f) {
                        val effective = tintColor ?: strokeArgb
                        val a = (((effective ushr 24) and 0xFF) * strokeAlpha).toInt().coerceIn(0, 255)
                        if (a > 0) {
                            val cap = when (node.attr("strokeLineCap")?.intVal) {
                                1 -> BasicStroke.CAP_ROUND
                                2 -> BasicStroke.CAP_SQUARE
                                else -> BasicStroke.CAP_BUTT
                            }
                            val join = when (node.attr("strokeLineJoin")?.intVal) {
                                1 -> BasicStroke.JOIN_ROUND
                                2 -> BasicStroke.JOIN_BEVEL
                                else -> BasicStroke.JOIN_MITER
                            }
                            g.color = Color((a shl 24) or (effective and 0x00FFFFFF), true)
                            g.stroke = BasicStroke(strokeWidth, cap, join)
                            g.draw(path)
                            drew = true
                        }
                    }
                    g.transform = saved
                }
                else -> for (c in node.children) walk(c, parentTx)
            }
        }
        walk(root, AffineTransform())
        g.dispose()
        return if (drew) out else null
    }

    private fun resolveAttrColor(attr: AxmlAttr?): Int? {
        if (attr == null) return null
        if (attr.color != null) return attr.color
        if (attr.resId != null) return resolveColor(attr.resId)
        val s = attr.stringVal?.trim()
        if (s != null && s.startsWith("#")) {
            val hex = s.substring(1)
            return when (hex.length) {
                6 -> (0xFF000000L or hex.toLong(16)).toInt()
                8 -> hex.toLong(16).toInt()
                3 -> {
                    val r = hex[0].digitToInt(16) * 17
                    val g = hex[1].digitToInt(16) * 17
                    val b = hex[2].digitToInt(16) * 17
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                else -> null
            }
        }
        return null
    }

    private fun parseArsc(bytes: ByteArray): String {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.remaining() < 12) return apkFile.nameWithoutExtension
        val type = buf.short.toInt() and 0xFFFF
        val headerSize = buf.short.toInt() and 0xFFFF
        val totalSize = buf.int
        if (type != 0x0002) return apkFile.nameWithoutExtension
        val pkgCount = buf.int
        var pos = headerSize
        var globalStrings: List<String> = emptyList()
        var foundPkg = apkFile.nameWithoutExtension

        while (pos + 8 <= min(totalSize, bytes.size)) {
            val cType = u16(bytes, pos)
            val cHeader = u16(bytes, pos + 2)
            val cSize = u32(bytes, pos + 4)
            if (cSize < 8 || pos + cSize > bytes.size) break
            when (cType) {
                0x0001 -> globalStrings = readStringPool(bytes, pos)
                0x0200 -> {
                    val p = parsePackage(bytes, pos, cHeader, cSize, globalStrings)
                    if (p.isNotEmpty() && foundPkg == apkFile.nameWithoutExtension) foundPkg = p
                }
            }
            pos += cSize
        }
        return foundPkg
    }

    private fun parsePackage(bytes: ByteArray, start: Int, headerSize: Int, size: Int, globalStrings: List<String>): String {
        val pkgId = u32(bytes, start + 8)
        val nameChars = StringBuilder()
        for (i in 0 until 128) {
            val ch = u16(bytes, start + 12 + i * 2)
            if (ch == 0) break
            nameChars.append(ch.toChar())
        }
        val typeStringsOff = u32(bytes, start + 268)
        val keyStringsOff = u32(bytes, start + 276)
        val typeStrings = if (typeStringsOff > 0) readStringPool(bytes, start + typeStringsOff) else emptyList()
        val keyStrings = if (keyStringsOff > 0) readStringPool(bytes, start + keyStringsOff) else emptyList()

        var pos = start + headerSize
        val end = start + size
        while (pos + 8 <= end) {
            val cType = u16(bytes, pos)
            val cHeader = u16(bytes, pos + 2)
            val cSize = u32(bytes, pos + 4)
            if (cSize < 8 || pos + cSize > end) break
            if (cType == 0x0201) {
                parseTypeChunk(bytes, pos, cHeader, cSize, pkgId, typeStrings, keyStrings, globalStrings)
            }
            pos += cSize
        }
        return nameChars.toString()
    }

    private fun parseTypeChunk(
        bytes: ByteArray,
        start: Int,
        headerSize: Int,
        size: Int,
        pkgId: Int,
        typeStrings: List<String>,
        keyStrings: List<String>,
        globalStrings: List<String>,
    ) {
        val typeId = bytes[start + 8].toInt() and 0xFF
        val flags = bytes[start + 9].toInt() and 0xFF
        val entryCount = u32(bytes, start + 12)
        val entriesStart = u32(bytes, start + 16)
        val typeName = typeStrings.getOrNull(typeId - 1) ?: return
        if (typeName !in setOf("drawable", "mipmap", "xml", "raw", "color")) return

        val configSize = u32(bytes, start + 20)
        val density = if (configSize >= 16 && start + 36 <= start + headerSize) u16(bytes, start + 34) else 0

        val isSparse = (flags and 0x01) != 0
        val isOffset16 = (flags and 0x02) != 0
        val offsetsStart = start + headerSize
        val dataBase = start + entriesStart
        val chunkEnd = start + size
        val nameMap = idByTypeAndName.getOrPut(typeName) { HashMap() }

        for (i in 0 until entryCount) {
            val entryIdx: Int
            val relOff: Int
            when {
                isSparse -> {
                    val p = offsetsStart + i * 4
                    if (p + 4 > chunkEnd) break
                    entryIdx = u16(bytes, p)
                    relOff = u16(bytes, p + 2) * 4
                }
                isOffset16 -> {
                    val p = offsetsStart + i * 2
                    if (p + 2 > chunkEnd) break
                    val raw = u16(bytes, p)
                    if (raw == 0xFFFF) continue
                    entryIdx = i
                    relOff = raw * 4
                }
                else -> {
                    val p = offsetsStart + i * 4
                    if (p + 4 > chunkEnd) break
                    val raw = u32(bytes, p)
                    if (raw == -1) continue
                    entryIdx = i
                    relOff = raw
                }
            }
            val ePos = dataBase + relOff
            if (ePos + 8 > chunkEnd) continue
            val eSizeOrKey = u16(bytes, ePos)
            val eFlags = u16(bytes, ePos + 2)
            val isCompact = (eFlags and 0x08) != 0
            val isComplex = !isCompact && (eFlags and 0x01) != 0
            if (isComplex) continue

            val keyIdx: Int
            val valType: Int
            val valData: Int
            if (isCompact) {
                keyIdx = eSizeOrKey
                valType = (eFlags ushr 8) and 0xFF
                valData = u32(bytes, ePos + 4)
            } else {
                keyIdx = u32(bytes, ePos + 4)
                val vPos = ePos + eSizeOrKey
                if (vPos + 8 > chunkEnd) continue
                valType = bytes[vPos + 3].toInt() and 0xFF
                valData = u32(bytes, vPos + 4)
            }
            val keyName = keyStrings.getOrNull(keyIdx) ?: continue
            val resId = (pkgId shl 24) or (typeId shl 16) or entryIdx
            nameMap.putIfAbsent(keyName, resId)
            val strVal = if (valType == TYPE_STRING) globalStrings.getOrNull(valData) else null
            resById.getOrPut(resId) { ArrayList(2) }.add(ResCandidate(density, valType, valData, strVal))
        }
    }

    companion object {
        const val TYPE_REFERENCE = 0x01
        const val TYPE_STRING = 0x03
        const val TYPE_FLOAT = 0x04
        const val TYPE_DIMENSION = 0x05
        const val TYPE_INT_DEC = 0x10
        const val TYPE_INT_HEX = 0x11
        const val TYPE_INT_BOOLEAN = 0x12
        const val TYPE_INT_COLOR_ARGB8 = 0x1C
        const val TYPE_INT_COLOR_RGB8 = 0x1D
        const val TYPE_INT_COLOR_ARGB4 = 0x1E
        const val TYPE_INT_COLOR_RGB4 = 0x1F

        fun scaleToSquare(src: BufferedImage, size: Int): BufferedImage {
            val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val g = out.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.drawImage(src, 0, 0, size, size, null)
            g.dispose()
            return out
        }

        fun solidImage(size: Int, argb: Int): BufferedImage {
            val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val g = out.createGraphics()
            g.color = Color(argb, true)
            g.fillRect(0, 0, size, size)
            g.dispose()
            return out
        }

        fun encodePng(image: BufferedImage): ByteArray {
            val baos = ByteArrayOutputStream(8192)
            ImageIO.write(image, "png", baos)
            return baos.toByteArray()
        }

        fun isBlank(image: BufferedImage): Boolean {
            val w = image.width
            val h = image.height
            val pixels = IntArray(w * h)
            image.getRGB(0, 0, w, h, pixels, 0, w)
            for (p in pixels) {
                if ((p ushr 24) > 0) return false
            }
            return true
        }

        private fun isRasterPath(p: String?): Boolean {
            if (p == null) return false
            val l = p.lowercase(Locale.ROOT)
            return !l.endsWith(".9.png") && (l.endsWith(".png") || l.endsWith(".webp") || l.endsWith(".jpg") || l.endsWith(".jpeg"))
        }

        private fun densityRank(density: Int): Int = when (density) {
            65535 -> 600 // nodpi
            65534 -> 500 // anydpi
            640 -> 640   // xxxhdpi
            480 -> 480   // xxhdpi
            320 -> 320   // xhdpi
            240 -> 240   // hdpi
            160 -> 160   // mdpi
            0 -> 100     // default
            else -> density
        }

        internal fun u16(b: ByteArray, off: Int): Int =
            (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

        internal fun u32(b: ByteArray, off: Int): Int =
            (b[off].toInt() and 0xFF) or
                ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or
                ((b[off + 3].toInt() and 0xFF) shl 24)

        internal fun readStringPool(bytes: ByteArray, chunkStart: Int): List<String> {
            val stringCount = u32(bytes, chunkStart + 8)
            val flags = u32(bytes, chunkStart + 16)
            val stringsStart = u32(bytes, chunkStart + 20)
            val isUtf8 = (flags and (1 shl 8)) != 0
            val offsetsBase = chunkStart + u16(bytes, chunkStart + 2)
            val poolBase = chunkStart + stringsStart
            val result = ArrayList<String>(stringCount)
            for (i in 0 until stringCount) {
                val strOff = poolBase + u32(bytes, offsetsBase + i * 4)
                if (strOff < 0 || strOff >= bytes.size) {
                    result.add("")
                    continue
                }
                if (isUtf8) {
                    var p = strOff
                    // Skip UTF-16 length (1 or 2 bytes)
                    val u16Len = bytes[p++].toInt() and 0xFF
                    if ((u16Len and 0x80) != 0) p++
                    // Read UTF-8 byte length (1 or 2 bytes)
                    var u8Len = bytes[p++].toInt() and 0xFF
                    if ((u8Len and 0x80) != 0) {
                        u8Len = ((u8Len and 0x7F) shl 8) or (bytes[p++].toInt() and 0xFF)
                    }
                    val safeLen = min(u8Len, bytes.size - p).coerceAtLeast(0)
                    result.add(String(bytes, p, safeLen, StandardCharsets.UTF_8))
                } else {
                    var p = strOff
                    var len = u16(bytes, p)
                    p += 2
                    if ((len and 0x8000) != 0) {
                        len = ((len and 0x7FFF) shl 16) or u16(bytes, p)
                        p += 2
                    }
                    val byteLen = min(len * 2, bytes.size - p).coerceAtLeast(0)
                    result.add(String(bytes, p, byteLen, StandardCharsets.UTF_16LE))
                }
            }
            return result
        }
    }
}

internal data class AxmlAttr(
    val name: String,
    val stringVal: String?,
    val dataType: Int,
    val rawData: Int,
) {
    val resId: Int? = if (dataType == ApkResourceReader.TYPE_REFERENCE && rawData != 0) rawData else null
    val color: Int? = when (dataType) {
        ApkResourceReader.TYPE_INT_COLOR_ARGB8,
        ApkResourceReader.TYPE_INT_COLOR_RGB8,
        ApkResourceReader.TYPE_INT_COLOR_ARGB4,
        ApkResourceReader.TYPE_INT_COLOR_RGB4,
        -> rawData
        else -> null
    }
    val floatVal: Float?
        get() = when (dataType) {
            ApkResourceReader.TYPE_FLOAT -> java.lang.Float.intBitsToFloat(rawData)
            ApkResourceReader.TYPE_DIMENSION -> complexToFloat(rawData)
            ApkResourceReader.TYPE_INT_DEC, ApkResourceReader.TYPE_INT_HEX -> rawData.toFloat()
            else -> stringVal?.replace(Regex("[a-zA-Z%]+$"), "")?.toFloatOrNull()
        }
    val intVal: Int?
        get() = when (dataType) {
            ApkResourceReader.TYPE_INT_DEC, ApkResourceReader.TYPE_INT_HEX, ApkResourceReader.TYPE_INT_BOOLEAN -> rawData
            else -> stringVal?.toIntOrNull()
        }

    companion object {
        private val RADIX_MULTS = floatArrayOf(1.0f, 1.0f / (1 shl 7), 1.0f / (1 shl 15), 1.0f / (1 shl 23))
        private fun complexToFloat(complex: Int): Float {
            val mantissa = (complex and 0xFFFFFF00.toInt()).toFloat()
            val radix = (complex shr 4) and 0x3
            return mantissa * RADIX_MULTS[radix] / 256f
        }
    }
}

internal class AxmlNode(val name: String, val attrs: Map<String, AxmlAttr>) {
    val children = ArrayList<AxmlNode>()
    fun attr(name: String): AxmlAttr? = attrs[name]
}

internal object AxmlParser {
    private val ANDROID_ATTR_NAMES = mapOf(
        0x01010003 to "name",
        0x010100d0 to "id",
        0x01010119 to "src",
        0x01010121 to "tint",
        0x01010155 to "width",
        0x01010159 to "height",
        0x01010199 to "drawable",
        0x0101019a to "shape",
        0x010101a5 to "color",
        0x01010326 to "rotation",
        0x010103b5 to "pivotX",
        0x010103b6 to "pivotY",
        0x01010402 to "viewportWidth",
        0x01010403 to "viewportHeight",
        0x01010404 to "fillColor",
        0x01010405 to "pathData",
        0x01010406 to "strokeColor",
        0x01010407 to "strokeWidth",
        0x01010408 to "trimPathStart",
        0x01010409 to "trimPathEnd",
        0x0101040a to "trimPathOffset",
        0x0101040b to "strokeLineCap",
        0x0101040c to "strokeLineJoin",
        0x0101040d to "strokeMiterLimit",
        0x01010457 to "translateX",
        0x01010458 to "translateY",
        0x0101046f to "fillAlpha",
        0x01010470 to "strokeAlpha",
        0x0101051e to "fillType",
        0x01010324 to "scaleX",
        0x01010325 to "scaleY",
    )

    fun parseEvents(bytes: ByteArray, onStartElement: (String, Map<String, String>) -> Unit) {
        if (bytes.size < 8 || ApkResourceReader.u16(bytes, 0) != 0x0003) {
            throw IllegalArgumentException("Not a compiled AXML document")
        }
        var strings: List<String> = emptyList()
        var resMap: IntArray = IntArray(0)
        var pos = ApkResourceReader.u16(bytes, 2)
        val total = min(ApkResourceReader.u32(bytes, 4), bytes.size)

        while (pos + 8 <= total) {
            val cType = ApkResourceReader.u16(bytes, pos)
            val cHeader = ApkResourceReader.u16(bytes, pos + 2)
            val cSize = ApkResourceReader.u32(bytes, pos + 4)
            if (cSize < 8 || pos + cSize > total) break
            when (cType) {
                0x0001 -> strings = ApkResourceReader.readStringPool(bytes, pos)
                0x0180 -> {
                    val cnt = (cSize - cHeader) / 4
                    resMap = IntArray(cnt) { idx -> ApkResourceReader.u32(bytes, pos + cHeader + idx * 4) }
                }
                0x0102 -> {
                    val nameIdx = ApkResourceReader.u32(bytes, pos + 20)
                    val attrStart = ApkResourceReader.u16(bytes, pos + 24)
                    val attrSize = ApkResourceReader.u16(bytes, pos + 26)
                    val attrCount = ApkResourceReader.u16(bytes, pos + 28)
                    val tagName = strings.getOrNull(nameIdx).orEmpty()
                    val map = LinkedHashMap<String, String>(attrCount)
                    var aPos = pos + cHeader + attrStart
                    for (i in 0 until attrCount) {
                        if (aPos + attrSize > pos + cSize) break
                        val aNameIdx = ApkResourceReader.u32(bytes, aPos + 4)
                        val rawValIdx = ApkResourceReader.u32(bytes, aPos + 8)
                        val dataType = bytes[aPos + 15].toInt() and 0xFF
                        val data = ApkResourceReader.u32(bytes, aPos + 16)
                        val attrName = resolveAttrName(aNameIdx, strings, resMap)
                        val value = when {
                            rawValIdx >= 0 -> strings.getOrNull(rawValIdx).orEmpty()
                            dataType == ApkResourceReader.TYPE_STRING -> strings.getOrNull(data).orEmpty()
                            dataType == ApkResourceReader.TYPE_FLOAT -> java.lang.Float.intBitsToFloat(data).toString()
                            dataType == ApkResourceReader.TYPE_INT_DEC -> data.toString()
                            dataType == ApkResourceReader.TYPE_INT_HEX -> "0x" + Integer.toHexString(data)
                            dataType == ApkResourceReader.TYPE_INT_BOOLEAN -> if (data != 0) "true" else "false"
                            else -> data.toString()
                        }
                        if (attrName.isNotEmpty()) map[attrName] = value
                        aPos += attrSize
                    }
                    onStartElement(tagName, map)
                }
            }
            pos += cSize
        }
    }

    fun parseTree(bytes: ByteArray): AxmlNode? {
        if (bytes.size < 8 || ApkResourceReader.u16(bytes, 0) != 0x0003) return null
        var strings: List<String> = emptyList()
        var resMap: IntArray = IntArray(0)
        var pos = ApkResourceReader.u16(bytes, 2)
        val total = min(ApkResourceReader.u32(bytes, 4), bytes.size)
        val stack = ArrayDeque<AxmlNode>()
        var root: AxmlNode? = null

        while (pos + 8 <= total) {
            val cType = ApkResourceReader.u16(bytes, pos)
            val cHeader = ApkResourceReader.u16(bytes, pos + 2)
            val cSize = ApkResourceReader.u32(bytes, pos + 4)
            if (cSize < 8 || pos + cSize > total) break
            when (cType) {
                0x0001 -> strings = ApkResourceReader.readStringPool(bytes, pos)
                0x0180 -> {
                    val cnt = (cSize - cHeader) / 4
                    resMap = IntArray(cnt) { idx -> ApkResourceReader.u32(bytes, pos + cHeader + idx * 4) }
                }
                0x0102 -> {
                    val nameIdx = ApkResourceReader.u32(bytes, pos + 20)
                    val attrStart = ApkResourceReader.u16(bytes, pos + 24)
                    val attrSize = ApkResourceReader.u16(bytes, pos + 26)
                    val attrCount = ApkResourceReader.u16(bytes, pos + 28)
                    val tagName = strings.getOrNull(nameIdx).orEmpty()
                    val map = LinkedHashMap<String, AxmlAttr>(attrCount)
                    var aPos = pos + cHeader + attrStart
                    for (i in 0 until attrCount) {
                        if (aPos + attrSize > pos + cSize) break
                        val aNameIdx = ApkResourceReader.u32(bytes, aPos + 4)
                        val rawValIdx = ApkResourceReader.u32(bytes, aPos + 8)
                        val dataType = bytes[aPos + 15].toInt() and 0xFF
                        val data = ApkResourceReader.u32(bytes, aPos + 16)
                        val attrName = resolveAttrName(aNameIdx, strings, resMap)
                        val str = when {
                            rawValIdx >= 0 -> strings.getOrNull(rawValIdx)
                            dataType == ApkResourceReader.TYPE_STRING -> strings.getOrNull(data)
                            else -> null
                        }
                        if (attrName.isNotEmpty()) map[attrName] = AxmlAttr(attrName, str, dataType, data)
                        aPos += attrSize
                    }
                    val node = AxmlNode(tagName, map)
                    if (stack.isEmpty()) root = node else stack.last().children.add(node)
                    stack.addLast(node)
                }
                0x0103 -> if (stack.isNotEmpty()) stack.removeLast()
            }
            pos += cSize
        }
        return root
    }

    private fun resolveAttrName(idx: Int, strings: List<String>, resMap: IntArray): String {
        val raw = strings.getOrNull(idx).orEmpty()
        if (raw.isNotEmpty()) return raw
        val resId = resMap.getOrNull(idx) ?: return ""
        return ANDROID_ATTR_NAMES[resId].orEmpty()
    }
}

/** Complete SVG pathData parser supporting M/L/H/V/C/S/Q/T/A/Z (absolute & relative). */
internal fun parseSvgPath(d: String, windingRule: Int): Path2D.Double? {
    val path = Path2D.Double(windingRule)
    var i = 0
    val n = d.length
    var cx = 0.0; var cy = 0.0
    var sx = 0.0; var sy = 0.0
    var lastCtrlX = 0.0; var lastCtrlY = 0.0
    var prevCmd = ' '

    fun skipSep() {
        while (i < n && (d[i].isWhitespace() || d[i] == ',')) i++
    }

    fun hasNumber(): Boolean {
        skipSep()
        if (i >= n) return false
        val c = d[i]
        return c in '0'..'9' || c == '+' || c == '-' || c == '.'
    }

    fun nextFloat(): Double {
        skipSep()
        val start = i
        if (i < n && (d[i] == '+' || d[i] == '-')) i++
        var sawDot = false
        while (i < n && (d[i] in '0'..'9' || (!sawDot && d[i] == '.'))) {
            if (d[i] == '.') sawDot = true
            i++
        }
        if (i < n && (d[i] == 'e' || d[i] == 'E')) {
            i++
            if (i < n && (d[i] == '+' || d[i] == '-')) i++
            while (i < n && d[i] in '0'..'9') i++
        }
        return d.substring(start, i).toDoubleOrNull() ?: 0.0
    }

    fun nextFlag(): Boolean {
        skipSep()
        if (i >= n) return false
        val c = d[i++]
        return c == '1'
    }

    var cmd = ' '
    while (i < n) {
        skipSep()
        if (i >= n) break
        val ch = d[i]
        if (ch in 'A'..'Z' || ch in 'a'..'z') {
            cmd = ch
            i++
        } else if (cmd == ' ') {
            break
        }
        when (cmd) {
            'M', 'm' -> {
                var first = true
                while (hasNumber()) {
                    var x = nextFloat(); var y = nextFloat()
                    if (cmd == 'm') { x += cx; y += cy }
                    if (first) {
                        path.moveTo(x, y); sx = x; sy = y; first = false
                        cmd = if (cmd == 'M') 'L' else 'l'
                    } else {
                        path.lineTo(x, y)
                    }
                    cx = x; cy = y
                }
                prevCmd = 'L'
            }
            'L', 'l' -> {
                while (hasNumber()) {
                    var x = nextFloat(); var y = nextFloat()
                    if (cmd == 'l') { x += cx; y += cy }
                    path.lineTo(x, y); cx = x; cy = y
                }
                prevCmd = cmd
            }
            'H', 'h' -> {
                while (hasNumber()) {
                    var x = nextFloat()
                    if (cmd == 'h') x += cx
                    path.lineTo(x, cy); cx = x
                }
                prevCmd = cmd
            }
            'V', 'v' -> {
                while (hasNumber()) {
                    var y = nextFloat()
                    if (cmd == 'v') y += cy
                    path.lineTo(cx, y); cy = y
                }
                prevCmd = cmd
            }
            'C', 'c' -> {
                while (hasNumber()) {
                    var x1 = nextFloat(); var y1 = nextFloat()
                    var x2 = nextFloat(); var y2 = nextFloat()
                    var x = nextFloat(); var y = nextFloat()
                    if (cmd == 'c') { x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy }
                    path.curveTo(x1, y1, x2, y2, x, y)
                    lastCtrlX = x2; lastCtrlY = y2; cx = x; cy = y
                }
                prevCmd = cmd
            }
            'S', 's' -> {
                while (hasNumber()) {
                    val x1 = if (prevCmd in "CcSs") 2 * cx - lastCtrlX else cx
                    val y1 = if (prevCmd in "CcSs") 2 * cy - lastCtrlY else cy
                    var x2 = nextFloat(); var y2 = nextFloat()
                    var x = nextFloat(); var y = nextFloat()
                    if (cmd == 's') { x2 += cx; y2 += cy; x += cx; y += cy }
                    path.curveTo(x1, y1, x2, y2, x, y)
                    lastCtrlX = x2; lastCtrlY = y2; cx = x; cy = y
                    prevCmd = cmd
                }
            }
            'Q', 'q' -> {
                while (hasNumber()) {
                    var x1 = nextFloat(); var y1 = nextFloat()
                    var x = nextFloat(); var y = nextFloat()
                    if (cmd == 'q') { x1 += cx; y1 += cy; x += cx; y += cy }
                    path.quadTo(x1, y1, x, y)
                    lastCtrlX = x1; lastCtrlY = y1; cx = x; cy = y
                }
                prevCmd = cmd
            }
            'T', 't' -> {
                while (hasNumber()) {
                    val x1 = if (prevCmd in "QqTt") 2 * cx - lastCtrlX else cx
                    val y1 = if (prevCmd in "QqTt") 2 * cy - lastCtrlY else cy
                    var x = nextFloat(); var y = nextFloat()
                    if (cmd == 't') { x += cx; y += cy }
                    path.quadTo(x1, y1, x, y)
                    lastCtrlX = x1; lastCtrlY = y1; cx = x; cy = y
                    prevCmd = cmd
                }
            }
            'A', 'a' -> {
                while (hasNumber()) {
                    val rx = abs(nextFloat()); val ry = abs(nextFloat())
                    val rot = nextFloat()
                    val largeArc = nextFlag(); val sweep = nextFlag()
                    var x = nextFloat(); var y = nextFloat()
                    if (cmd == 'a') { x += cx; y += cy }
                    drawSvgArc(path, cx, cy, x, y, rx, ry, rot, largeArc, sweep)
                    cx = x; cy = y
                }
                prevCmd = cmd
            }
            'Z', 'z' -> {
                path.closePath()
                cx = sx; cy = sy
                prevCmd = cmd
                cmd = ' '
            }
            else -> break
        }
    }
    return path
}

private fun drawSvgArc(
    path: Path2D.Double,
    x0: Double, y0: Double,
    x: Double, y: Double,
    rxIn: Double, ryIn: Double,
    angleDeg: Double,
    largeArcFlag: Boolean, sweepFlag: Boolean,
) {
    if (rxIn == 0.0 || ryIn == 0.0 || (x0 == x && y0 == y)) {
        path.lineTo(x, y)
        return
    }
    val theta = Math.toRadians(angleDeg)
    val cosT = cos(theta); val sinT = sin(theta)
    val dx2 = (x0 - x) / 2.0; val dy2 = (y0 - y) / 2.0
    val x1p = cosT * dx2 + sinT * dy2
    val y1p = -sinT * dx2 + cosT * dy2
    var rx = rxIn; var ry = ryIn
    val lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
    if (lambda > 1.0) {
        val s = sqrt(lambda); rx *= s; ry *= s
    }
    val rx2 = rx * rx; val ry2 = ry * ry
    val x1p2 = x1p * x1p; val y1p2 = y1p * y1p
    val num = max(0.0, rx2 * ry2 - rx2 * y1p2 - ry2 * x1p2)
    val den = rx2 * y1p2 + ry2 * x1p2
    if (den == 0.0) { path.lineTo(x, y); return }
    val sign = if (largeArcFlag == sweepFlag) -1.0 else 1.0
    val coef = sign * sqrt(num / den)
    val cxp = coef * (rx * y1p / ry)
    val cyp = coef * -(ry * x1p / rx)
    val cx = cosT * cxp - sinT * cyp + (x0 + x) / 2.0
    val cy = sinT * cxp + cosT * cyp + (y0 + y) / 2.0

    fun angle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
        val dot = ux * vx + uy * vy
        val len = sqrt(ux * ux + uy * uy) * sqrt(vx * vx + vy * vy)
        val c = (dot / max(len, 1e-12)).coerceIn(-1.0, 1.0)
        return (if (ux * vy - uy * vx < 0) -1.0 else 1.0) * acos(c)
    }

    val ux = (x1p - cxp) / rx; val uy = (y1p - cyp) / ry
    val vx = (-x1p - cxp) / rx; val vy = (-y1p - cyp) / ry
    val startAng = angle(1.0, 0.0, ux, uy)
    var sweepAng = angle(ux, uy, vx, vy)
    if (!sweepFlag && sweepAng > 0) sweepAng -= 2.0 * Math.PI
    if (sweepFlag && sweepAng < 0) sweepAng += 2.0 * Math.PI

    val segs = max(1, ceil(abs(sweepAng) / (Math.PI / 4.0)).toInt())
    val delta = sweepAng / segs
    var t1 = startAng
    for (s in 0 until segs) {
        val t2 = t1 + delta
        val alpha = sin(delta) * (sqrt(4.0 + 3.0 * Math.tan(delta / 2.0) * Math.tan(delta / 2.0)) - 1.0) / 3.0
        val p1x = cos(t1); val p1y = sin(t1)
        val p2x = cos(t2); val p2y = sin(t2)
        val q1x = p1x - alpha * p1y; val q1y = p1y + alpha * p1x
        val q2x = p2x + alpha * p2y; val q2y = p2y - alpha * p2x
        fun mapX(ex: Double, ey: Double) = cx + cosT * rx * ex - sinT * ry * ey
        fun mapY(ex: Double, ey: Double) = cy + sinT * rx * ex + cosT * ry * ey
        path.curveTo(mapX(q1x, q1y), mapY(q1x, q1y), mapX(q2x, q2y), mapY(q2x, q2y), mapX(p2x, p2y), mapY(p2x, p2y))
        t1 = t2
    }
}
