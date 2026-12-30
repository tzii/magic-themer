package dev.magicthemer.theme

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How an exported theme covers the phone's own system apps. */
enum class SystemIconStyle {
    /** Whatever the icon pack provides. */
    PACK,
    LIGHT,
    DARK;

    companion object {
        fun parse(raw: String?): SystemIconStyle = entries.firstOrNull { it.name == raw } ?: PACK

        private val PREFIXES = listOf("com.hihonor.", "com.huawei.", "com.android.")
        /** Google apps that keep an AOSP package name. */
        private val NOT_HONOR = setOf("com.android.chrome", "com.android.vending")

        /** Apps [LIGHT] and [DARK] cover: preinstalled ones from HONOR or Android itself. */
        fun covers(packageName: String, systemApp: Boolean): Boolean =
            systemApp && packageName !in NOT_HONOR && PREFIXES.any(packageName::startsWith)
    }
}

/**
 * Builds matching light and dark versions of a system app's own icon.
 *
 * HONOR's system icons are single flat images: no adaptive layers and no monochrome layer to
 * restyle, and MagicOS never picks a dark variant from a theme. So this separates the tile from
 * the glyph by colour and repaints the tile, keeping the glyph's own colours. White-on-colour
 * icons swap: the glyph takes the tile's colour. The result is fixed; it can't follow dark mode.
 */
object SystemIconRecolor {
    fun recolor(pixels: IntArray, size: Int, dark: Boolean): IntArray {
        require(size > 0 && pixels.size == size * size) { "Invalid icon dimensions." }
        // An icon without a tile gets one first, or it would stand out from the rest of the set.
        return if (IconShaper.isTile(pixels, size)) recolorTile(pixels, size, dark, glyphOnly = false)
            else recolorTile(IconShaper.shape(pixels, size, IconShapeStyle(IconShapeStyle.Shape.ROUNDED)), size, dark, glyphOnly = true)
    }

    private fun recolorTile(pixels: IntArray, size: Int, dark: Boolean, glyphOnly: Boolean): IntArray {
        val plate = Plate.fit(pixels, size) ?: return pixels.copyOf()
        return if (plate.isNeutral) {
            // Already the wanted kind of tile: HONOR's own drawing is better than any conversion.
            if (plate.isLight != dark) pixels.copyOf() else repaintNeutral(pixels, size, plate, dark, glyphOnly)
        } else repaintColoured(pixels, size, plate, dark)
    }

    private fun repaintNeutral(pixels: IntArray, size: Int, plate: Plate, dark: Boolean, glyphOnly: Boolean): IntArray {
        // Large black areas are drawings such as a camera lens, which must not turn white.
        // A bare glyph has no such detail and would vanish on the dark tile.
        val opaque = pixels.count { (it ushr 24) > 229 }
        val blacks = pixels.count { (it ushr 24) > 229 && luminance(it) < 0.35f && saturation(it) < 0.2f }
        val keepBlacks = dark && !glyphOnly && blacks > opaque * 0.12f
        return IntArray(pixels.size) { index ->
            val pixel = pixels[index]
            if (pixel ushr 24 == 0) return@IntArray 0
            val y = index / size
            val away = maxOf(abs(red(pixel) - plate.red(y)), abs(green(pixel) - plate.green(y)), abs(blue(pixel) - plate.blue(y)))
            val glyph = smooth(0.05f, 0.30f, away)
            val coloured = smooth(0.10f, 0.35f, saturation(pixel))
            // Greys and blacks turn into light strokes on a dark tile, and the reverse.
            val contrast = smooth(0.05f, 0.8f, abs(luminance(pixel) - plate.luminance(y)))
            val flipped = if (dark) 0.36f + 0.62f * contrast else 0.64f - 0.6f * contrast
            blend(pixel) { shift ->
                val own = channel(pixel, shift)
                val ink = own * coloured + (if (keepBlacks) own else flipped) * (1f - coloured)
                tile(dark, y, size, shift) * (1f - glyph) + ink * glyph
            }
        }
    }

    private fun repaintColoured(pixels: IntArray, size: Int, plate: Plate, dark: Boolean): IntArray = IntArray(pixels.size) { index ->
        val pixel = pixels[index]
        if (pixel ushr 24 == 0) return@IntArray 0
        val y = index / size
        val pr = plate.red(y); val pg = plate.green(y); val pb = plate.blue(y)
        // Where the pixel sits between the tile's colour (0) and white (1).
        val wr = 1f - pr; val wg = 1f - pg; val wb = 1f - pb
        val dot = (red(pixel) - pr) * wr + (green(pixel) - pg) * wg + (blue(pixel) - pb) * wb
        val white = (dot / max(wr * wr + wg * wg + wb * wb, 1e-4f)).coerceIn(0f, 1f)
        val off = maxOf(abs(red(pixel) - pr - wr * white), abs(green(pixel) - pg - wg * white), abs(blue(pixel) - pb - wb * white))
        // Colours away from that line, like a yellow sun on blue, are part of the drawing.
        val keep = smooth(0.10f, 0.30f, off)
        val glyph = smooth(0.04f, 0.75f, white)
        blend(pixel) { shift ->
            val swapped = tile(dark, y, size, shift) * (1f - glyph) + plate.channel(shift, y) * glyph
            swapped * (1f - keep) + channel(pixel, shift) * keep
        }
    }

    /** A near-white or near-black tile, slightly lighter at the top. */
    private fun tile(dark: Boolean, y: Int, size: Int, shift: Int): Float {
        val position = y / size.toFloat()
        return if (dark) channel(DARK_TILE, shift) * (1.12f - 0.24f * position) else min(1f, channel(LIGHT_TILE, shift) * (1.02f - 0.04f * position))
    }

    private inline fun blend(pixel: Int, channel: (Int) -> Float): Int {
        return (pixel and 0xFF000000.toInt()) or (byte(channel(16)) shl 16) or (byte(channel(8)) shl 8) or byte(channel(0))
    }

    private fun byte(value: Float): Int = (value * 255f).roundToInt().coerceIn(0, 255)

    /** The tile's colour, as a vertical gradient fitted to the pixels just inside the icon's rim. */
    private class Plate(private val base: FloatArray, private val slope: FloatArray, private val size: Int) {
        fun channel(shift: Int, y: Int): Float { val i = (16 - shift) / 8; return (base[i] + slope[i] * (y / size.toFloat())).coerceIn(0f, 1f) }
        fun red(y: Int) = channel(16, y)
        fun green(y: Int) = channel(8, y)
        fun blue(y: Int) = channel(0, y)
        fun luminance(y: Int) = 0.299f * red(y) + 0.587f * green(y) + 0.114f * blue(y)
        val isNeutral: Boolean get() { val y = size / 2; return maxOf(red(y), green(y), blue(y)) - minOf(red(y), green(y), blue(y)) < 0.22f }
        val isLight: Boolean get() = luminance(size / 2) > 0.5f

        companion object {
            fun fit(pixels: IntArray, size: Int): Plate? {
                val rows = ArrayList<Int>(size * 4); val colors = ArrayList<Int>(size * 4)
                val inset = max(1, size / 32)
                fun rim(line: (Int) -> Int) {
                    var first = -1; var last = -1; var count = 0
                    for (i in 0 until size) if ((pixels[line(i)] ushr 24) > 229) { if (first < 0) first = i; last = i; count++ }
                    if (count < inset * 2) return
                    for (i in intArrayOf(first + inset, last - inset)) {
                        val index = line(i)
                        if ((pixels[index] ushr 24) > 229) { rows += index / size; colors += pixels[index] }
                    }
                }
                for (y in 0 until size) rim { x -> y * size + x }
                for (x in 0 until size) rim { y -> y * size + x }
                if (colors.size < 8) return null
                val shifts = intArrayOf(16, 8, 0)
                val median = FloatArray(3) { i -> colors.map { channel(it, shifts[i]) }.sorted()[colors.size / 2] }
                // A header strip or badge touching the rim isn't the tile.
                val kept = colors.indices.filter { c -> shifts.indices.all { i -> abs(channel(colors[c], shifts[i]) - median[i]) < 0.22f } }
                if (kept.isEmpty()) return Plate(median, FloatArray(3), size)
                val meanY = kept.sumOf { rows[it] / size.toDouble() } / kept.size
                val spread = kept.sumOf { (rows[it] / size.toDouble() - meanY).let { d -> d * d } } + 1e-6
                val base = FloatArray(3); val slope = FloatArray(3)
                for (i in 0..2) {
                    val mean = kept.sumOf { channel(colors[it], shifts[i]).toDouble() } / kept.size
                    val k = kept.sumOf { (rows[it] / size.toDouble() - meanY) * (channel(colors[it], shifts[i]) - mean) } / spread
                    slope[i] = k.toFloat(); base[i] = (mean - k * meanY).toFloat()
                }
                return Plate(base, slope, size)
            }
        }
    }

    private fun channel(color: Int, shift: Int): Float = ((color ushr shift) and 0xFF) / 255f
    private fun red(color: Int) = channel(color, 16)
    private fun green(color: Int) = channel(color, 8)
    private fun blue(color: Int) = channel(color, 0)
    private fun luminance(color: Int) = 0.299f * red(color) + 0.587f * green(color) + 0.114f * blue(color)
    private fun saturation(color: Int) = maxOf(red(color), green(color), blue(color)) - minOf(red(color), green(color), blue(color))
    private fun smooth(from: Float, to: Float, value: Float): Float { val t = ((value - from) / (to - from)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

    private val DARK_TILE = 0xFF2A2C30.toInt()
    private val LIGHT_TILE = 0xFFF7F9FB.toInt()
}
