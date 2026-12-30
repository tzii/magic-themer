package dev.magicthemer.theme

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One silhouette for every icon in an exported theme.
 *
 * HONOR draws flat `<package>.png` icons exactly as supplied when the theme has no
 * `icon_masks/` folder, so the shape is part of each PNG and `icon_mask.png` carries the
 * same shape for apps the theme doesn't cover. With [adjustable], icons fill the whole
 * square instead and `icon_masks/` holds four roundness levels, which is what enables
 * HONOR Themes' own **Icon rounding** slider. Both were verified on a Magic V5 (MagicOS 11).
 */
data class IconShapeStyle(
    val shape: Shape = Shape.PACK,
    /** Corner radius as a percentage of the icon's side; 50 is a circle. Only used by [Shape.ROUNDED]. */
    val roundness: Int = DEFAULT_ROUNDNESS,
    /** Lets HONOR's Icon rounding slider change the corners after the theme is applied. Only for [Shape.ROUNDED]. */
    val adjustable: Boolean = false,
) {
    enum class Shape { PACK, SQUIRCLE, ROUNDED, CIRCLE, TEARDROP }

    val isActive: Boolean get() = shape != Shape.PACK
    val usesHonorSlider: Boolean get() = shape == Shape.ROUNDED && adjustable

    fun serialize(): String = "${shape.name}|${roundness.coerceIn(0, MAX_ROUNDNESS)}|${if (adjustable) 1 else 0}"

    companion object {
        const val DEFAULT_ROUNDNESS = 24
        const val MAX_ROUNDNESS = 50

        /** Reads [serialize]'s format; anything unreadable leaves the pack's own shapes. */
        fun parse(raw: String?): IconShapeStyle {
            val parts = raw?.split('|')?.takeIf { it.size == 3 } ?: return IconShapeStyle()
            val shape = Shape.entries.firstOrNull { it.name == parts[0] } ?: return IconShapeStyle()
            val roundness = parts[1].toIntOrNull()?.takeIf { it in 0..MAX_ROUNDNESS } ?: return IconShapeStyle()
            return IconShapeStyle(shape, roundness, parts[2] == "1")
        }
    }
}

/** Pure pixel math that fits artwork to an [IconShapeStyle]. All images are square ARGB. */
object IconShaper {
    /** HONOR's `icon_masks/` file names in slider order, with the roundness each one gets. */
    fun honorLevels(roundness: Int): List<Pair<String, Int>> {
        val chosen = roundness.coerceIn(0, IconShapeStyle.MAX_ROUNDNESS)
        // The second stop, `default`, is the one a phone starts on, so it holds the user's choice.
        return listOf("round_2" to chosen / 2, "default" to chosen,
            "round_3" to (chosen + IconShapeStyle.MAX_ROUNDNESS) / 2, "round_4" to IconShapeStyle.MAX_ROUNDNESS)
    }

    /** Maps HONOR's four slider stops to [honorLevels]; the launcher needs every listed level to exist. */
    val HONOR_LEVELS_CONFIG = """<?xml version="1.0" encoding="UTF-8"?>
<HnTheme>
    <round_level_1>round_2</round_level_1>
    <round_level_2>default</round_level_2>
    <round_level_3>round_3</round_level_3>
    <round_level_4>round_4</round_level_4>
</HnTheme>
"""

    /** The final look of [pixels]: artwork filling the square, cut to [style]. */
    fun shape(pixels: IntArray, size: Int, style: IconShapeStyle): IntArray =
        if (!style.isActive) pixels else cut(fill(pixels, size, style.shape), size, style)

    /** Clips already square artwork to [style]. */
    fun cut(square: IntArray, size: Int, style: IconShapeStyle): IntArray {
        require(size > 0 && square.size == size * size) { "Invalid icon dimensions." }
        if (!style.isActive) return square
        val kept = lastCut?.takeIf { it.size == size && it.style == style }
            ?: Cut(size, style, FloatArray(size * size) { coverage(it % size + 0.5f, it / size + 0.5f, size.toFloat(), style) }).also { lastCut = it }
        return IntArray(square.size) { index ->
            val pixel = square[index]
            val coverage = kept.coverage[index]
            val alpha = if (coverage == 1f) pixel ushr 24 else ((pixel ushr 24) * coverage).roundToInt()
            if (alpha == 0) 0 else (alpha shl 24) or (pixel and 0xFFFFFF)
        }
    }

    /** [pixels] clipped by an `icon_mask.png` of the same size: its opaque parts stay. */
    fun clip(pixels: IntArray, mask: IntArray): IntArray {
        require(pixels.size == mask.size) { "Mask and icon sizes differ." }
        return IntArray(pixels.size) { index ->
            val alpha = (pixels[index] ushr 24) * (mask[index] ushr 24) / 255
            if (alpha == 0) 0 else (alpha shl 24) or (pixels[index] and 0xFFFFFF)
        }
    }

    /** One theme cuts thousands of icons to the same shape, so its outline is worked out once. */
    private class Cut(val size: Int, val style: IconShapeStyle, val coverage: FloatArray)
    @Volatile private var lastCut: Cut? = null

    /**
     * An `icon_mask.png` for [style]: opaque black keeps a pixel, transparent clips it.
     * [scale] below 1 shrinks the kept area, as packs with a background tile ask for.
     */
    fun mask(size: Int, style: IconShapeStyle, scale: Float = 1f): IntArray {
        require(size > 0) { "Invalid mask size." }
        val factor = if (scale.isFinite()) scale.coerceIn(0.25f, 1f) else 1f
        val inner = size * factor
        val offset = (size - inner) / 2f
        return IntArray(size * size) { index ->
            val x = index % size + 0.5f - offset
            val y = index / size + 0.5f - offset
            (coverage(x, y, inner, style) * 255f).roundToInt() shl 24
        }
    }

    /**
     * Makes the artwork cover the whole square. A tile (circle, squircle, rounded rectangle) is
     * enlarged to the edges and its rim colours continue into the corners, so no second outline
     * shows. Anything else is a free-standing glyph and gets a plain contrasting tile.
     */
    fun fill(pixels: IntArray, size: Int, shape: IconShapeStyle.Shape = IconShapeStyle.Shape.ROUNDED): IntArray {
        require(size > 0 && pixels.size == size * size) { "Invalid icon dimensions." }
        val tile = findTile(pixels, size)
        if (tile != null) return extendTile(pixels, size, tile, shape)
        val glyph = bounds(pixels, size, 16) ?: return pixels.copyOf()
        return placeGlyph(pixels, size, glyph, shape)
    }

    /** Whether [pixels] already sit on a tile of their own rather than being a free-standing glyph. */
    fun isTile(pixels: IntArray, size: Int): Boolean = findTile(pixels, size) != null

    private class Box(val left: Float, val top: Float, val width: Float, val height: Float) {
        val centerX get() = left + width / 2f
        val centerY get() = top + height / 2f
        val shortSide get() = min(width, height)
    }

    /** A rounded rectangle found in the artwork; [corner] is its radius in pixels. */
    private class Tile(val box: Box, val corner: Float)

    private fun bounds(pixels: IntArray, size: Int, minAlpha: Int): Box? {
        var minX = size; var minY = size; var maxX = -1; var maxY = -1
        for (y in 0 until size) for (x in 0 until size) {
            if ((pixels[y * size + x] ushr 24) < minAlpha) continue
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        return if (maxX < 0) null else Box(minX.toFloat(), minY.toFloat(), (maxX - minX + 1).toFloat(), (maxY - minY + 1).toFloat())
    }

    private fun findTile(pixels: IntArray, size: Int): Tile? {
        // Soft shadows stay below this alpha, so they don't count as part of the tile.
        val box = bounds(pixels, size, SOLID_ALPHA) ?: return null
        if (box.shortSide < size * 0.4f || box.shortSide / max(box.width, box.height) < 0.6f) return null
        val rays = 64
        val measured = FloatArray(rays)
        val reach = hypot(box.width, box.height) / 2f + 1f
        for (i in 0 until rays) {
            val angle = 2.0 * Math.PI * (i + 0.5) / rays
            val dx = cos(angle).toFloat(); val dy = sin(angle).toFloat()
            var distance = reach
            while (distance > 0f) {
                val x = (box.centerX + dx * distance).toInt(); val y = (box.centerY + dy * distance).toInt()
                if (x in 0 until size && y in 0 until size && (pixels[y * size + x] ushr 24) >= SOLID_ALPHA) break
                distance -= 0.5f
            }
            measured[i] = distance
        }
        var best: Tile? = null
        var bestError = Float.MAX_VALUE
        val scale = max(box.width, box.height) / 2f
        val errors = FloatArray(rays)
        for (step in 0..10) {
            val corner = box.shortSide * step / 20f
            for (i in 0 until rays) {
                val angle = 2.0 * Math.PI * (i + 0.5) / rays
                val dx = cos(angle).toFloat(); val dy = sin(angle).toFloat()
                var low = 0f; var high = reach
                repeat(9) {
                    val middle = (low + high) / 2f
                    if (roundedDistance(dx * middle, dy * middle, box.width / 2f, box.height / 2f, corner) <= 0f) low = middle else high = middle
                }
                errors[i] = abs(measured[i] - low) / scale
            }
            errors.sort()
            val error = errors[rays * 9 / 10]
            if (error < bestError) { bestError = error; best = Tile(box, corner) }
        }
        val tile = best?.takeIf { bestError <= 0.045f } ?: return teardropTile(pixels, size, box)
        var solid = 0
        for (pixel in pixels) if ((pixel ushr 24) >= SOLID_ALPHA) solid++
        val area = box.width * box.height - (4f - Math.PI.toFloat()) * tile.corner * tile.corner
        return tile.takeIf { solid >= area * 0.93f }
    }

    /**
     * A teardrop, such as a theme saved with that shape has. It counts as the circle inside it:
     * the pointed corner only continues the rim, and so will the corners of its new shape.
     */
    private fun teardropTile(pixels: IntArray, size: Int, box: Box): Tile? {
        val side = max(box.width, box.height)
        if (box.shortSide < side * 0.97f) return null
        val style = IconShapeStyle(IconShapeStyle.Shape.TEARDROP)
        var wrong = 0
        for (y in 0 until size) for (x in 0 until size) {
            val inside = coverage(x + 0.5f - box.left, y + 0.5f - box.top, side, style) >= 0.5f
            if (inside != ((pixels[y * size + x] ushr 24) >= SOLID_ALPHA)) wrong++
        }
        return Tile(box, box.shortSide / 2f).takeIf { wrong <= side * side * 0.02f }
    }

    private fun extendTile(pixels: IntArray, size: Int, tile: Tile, shape: IconShapeStyle.Shape): IntArray {
        val box = tile.box
        // Square artwork is drawn slightly smaller under a round cut, so less of it is lost at the corners.
        val squareness = 1f - tile.corner / (box.shortSide / 2f)
        val round = shape == IconShapeStyle.Shape.CIRCLE || shape == IconShapeStyle.Shape.TEARDROP
        val drawn = if (round) 1f - 0.1f * squareness else 1f
        val ratio = max(box.width, box.height) / (size * drawn)
        // Rims are often outlined, bevelled or anti-aliased: continue the colour from just inside them.
        val inset = box.shortSide * 0.035f
        val halfW = box.width / 2f - inset; val halfH = box.height / 2f - inset
        val corner = (tile.corner - inset).coerceIn(0f, min(halfW, halfH))
        val coreW = halfW - corner; val coreH = halfH - corner
        val rim = rimColors(pixels, size, box, halfW, halfH, corner)
        return IntArray(size * size) { index ->
            var x = (index % size + 0.5f - size / 2f) * ratio
            var y = (index / size + 0.5f - size / 2f) * ratio
            // Most pixels are plainly inside, where no corner needs measuring.
            val inside = (abs(x) <= coreW && abs(y) <= halfH) || (abs(y) <= coreH && abs(x) <= halfW)
            val beyond = !inside && roundedDistance(x, y, halfW, halfH, corner) > 0f
            if (beyond) {
                // The nearest point of the inset outline.
                val baseX = x.coerceIn(-coreW, coreW); val baseY = y.coerceIn(-coreH, coreH)
                val offX = x - baseX; val offY = y - baseY
                val length = sqrt(offX * offX + offY * offY)
                if (length > 0f) {
                    x = baseX + offX / length * corner
                    y = baseY + offY / length * corner
                }
            }
            val sampled = sample(pixels, size, box.centerX + x - 0.5f, box.centerY + y - 0.5f)
            val opaque = sampled ushr 24 == 255
            if (opaque && !beyond) return@IntArray sampled
            val usual = rim[rimIndex(x, y)]
            // A cut-off corner, like a folded page's, takes the tile's colour.
            val color = if (opaque) sampled else over(sampled, usual)
            if (!beyond) return@IntArray color
            // Artwork touching the rim, like a text field's edge, would be drawn out into a streak.
            if (IconImageProcessor.rgbDistance(color, usual) > RIM_TOLERANCE) usual else color
        }
    }

    private fun rimIndex(x: Float, y: Float): Int =
        ((atan2(y, x) / (2 * Math.PI) + 1.0) * RIM_STEPS).toInt() % RIM_STEPS

    /** The tile's colour in every direction along its outline, without details that only touch it. */
    private fun rimColors(pixels: IntArray, size: Int, box: Box, halfW: Float, halfH: Float, corner: Float): IntArray {
        val rim = IntArray(RIM_STEPS); val deeper = IntArray(RIM_STEPS)
        val depth = 1f - box.shortSide * RIM_DEPTH / min(halfW, halfH)
        for (step in 0 until RIM_STEPS) {
            val angle = 2.0 * Math.PI * (step + 0.5) / RIM_STEPS
            val dx = cos(angle).toFloat(); val dy = sin(angle).toFloat()
            var low = 0f; var high = halfW + halfH
            repeat(9) {
                val middle = (low + high) / 2f
                if (roundedDistance(dx * middle, dy * middle, halfW, halfH, corner) <= 0f) low = middle else high = middle
            }
            fun at(distance: Float): Int {
                val color = sample(pixels, size, box.centerX + dx * distance - 0.5f, box.centerY + dy * distance - 0.5f)
                return if (color ushr 24 < SOLID_ALPHA) HOLE else 0xFF000000.toInt() or color
            }
            rim[step] = at(low); deeper[step] = at(low * depth)
        }
        dropTouchingArtwork(rim, deeper)
        val raw = LongArray(RIM_STEPS) { step ->
            val color = 0xFF000000.toInt() or rim[step]
            // Brightness first, so sorting puts the middle colour in the middle.
            val brightness = 299 * ((color ushr 16) and 0xFF) + 587 * ((color ushr 8) and 0xFF) + 114 * (color and 0xFF)
            (brightness.toLong() shl 32) or (color.toLong() and 0xFFFFFFFFL)
        }
        val window = LongArray(RIM_REACH * 2 + 1)
        return IntArray(RIM_STEPS) { step ->
            for (i in window.indices) window[i] = raw[(step + i - RIM_REACH + RIM_STEPS) % RIM_STEPS]
            window.sort()
            window[RIM_REACH].toInt()
        }
    }

    /**
     * A stripe of the tile reaches inwards from the [rim]; a letter's stem or a frame's side only touches it.
     * Such a gap takes the surrounding colour when both of its ends agree on one, so real colour changes stay put.
     */
    private fun dropTouchingArtwork(rim: IntArray, deeper: IntArray) {
        fun wrap(step: Int) = (step + RIM_STEPS) % RIM_STEPS
        fun near(first: Int, second: Int) = IconImageProcessor.rgbDistance(first, second) <= RIM_TOLERANCE
        val sure = BooleanArray(RIM_STEPS) { rim[it] != HOLE && deeper[it] != HOLE && near(rim[it], deeper[it]) }
        // Trust only runs wide enough to be part of the tile.
        val start = (0 until RIM_STEPS).firstOrNull { !sure[it] } ?: return
        var step = 0
        while (step < RIM_STEPS) {
            if (!sure[wrap(start + step)]) { step++; continue }
            var end = step + 1
            while (end < RIM_STEPS && sure[wrap(start + end)]) end++
            if (end - step < RIM_REACH) for (i in step until end) sure[wrap(start + i)] = false
            step = end
        }
        val anchor = (0 until RIM_STEPS).firstOrNull { sure[it] } ?: return
        step = 1
        while (step < RIM_STEPS) {
            if (sure[wrap(anchor + step)]) { step++; continue }
            var end = step
            while (end < RIM_STEPS && !sure[wrap(anchor + end)]) end++
            val before = rim[wrap(anchor + step - 1)]
            val joins = end - step <= RIM_GAP && near(before, rim[wrap(anchor + end)])
            for (i in step until end) if (joins || rim[wrap(anchor + i)] == HOLE) rim[wrap(anchor + i)] = before
            step = end
        }
    }

    private fun placeGlyph(pixels: IntArray, size: Int, box: Box, shape: IconShapeStyle.Shape): IntArray {
        var weight = 0.0; var light = 0.0
        for (pixel in pixels) {
            val alpha = (pixel ushr 24) / 255.0
            light += alpha * luminance(pixel); weight += alpha
        }
        val plate = if (weight > 0 && light / weight > 0.72) DARK_PLATE else LIGHT_PLATE
        val round = shape == IconShapeStyle.Shape.CIRCLE || shape == IconShapeStyle.Shape.TEARDROP
        val ratio = max(box.width, box.height) / (size * if (round) 0.62f else 0.68f)
        return IntArray(size * size) { index ->
            val x = box.centerX + (index % size + 0.5f - size / 2f) * ratio
            val y = box.centerY + (index / size + 0.5f - size / 2f) * ratio
            if (x < 0f || y < 0f || x >= size || y >= size) plate
            else over(sample(pixels, size, x - 0.5f, y - 0.5f), plate)
        }
    }

    /** Bilinear sample. Large themes need this hundreds of millions of times, so opaque neighbours take an integer path. */
    private fun sample(pixels: IntArray, size: Int, x: Float, y: Float): Int {
        val last = (size - 1).toFloat()
        val fixedX = ((if (x < 0f) 0f else if (x > last) last else x) * 256f).toInt()
        val fixedY = ((if (y < 0f) 0f else if (y > last) last else y) * 256f).toInt()
        val x0 = fixedX shr 8; val y0 = fixedY shr 8
        val row = y0 * size; val right = if (x0 + 1 < size) 1 else 0; val below = if (y0 + 1 < size) size else 0
        val p00 = pixels[row + x0]; val p10 = pixels[row + x0 + right]
        val p01 = pixels[row + below + x0]; val p11 = pixels[row + below + x0 + right]
        if (((p00 and p10 and p01 and p11) ushr 24) != 255) return IconImageProcessor.sampleBilinearPremultiplied(pixels, size, size, x, y)
        if (p00 == p10 && p00 == p01 && p00 == p11) return p00
        val fx = fixedX and 0xFF; val fy = fixedY and 0xFF
        val w11 = fx * fy; val w10 = (fx shl 8) - w11; val w01 = (fy shl 8) - w11; val w00 = 65536 - w10 - w01 - w11
        val red = ((p00 ushr 16) and 0xFF) * w00 + ((p10 ushr 16) and 0xFF) * w10 + ((p01 ushr 16) and 0xFF) * w01 + ((p11 ushr 16) and 0xFF) * w11
        val green = ((p00 ushr 8) and 0xFF) * w00 + ((p10 ushr 8) and 0xFF) * w10 + ((p01 ushr 8) and 0xFF) * w01 + ((p11 ushr 8) and 0xFF) * w11
        val blue = (p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 + (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11
        return 0xFF000000.toInt() or (((red + 32768) shr 16) shl 16) or (((green + 32768) shr 16) shl 8) or ((blue + 32768) shr 16)
    }

    private fun over(top: Int, bottom: Int): Int {
        val alpha = top ushr 24
        fun channel(shift: Int) = (((top ushr shift) and 0xFF) * alpha + ((bottom ushr shift) and 0xFF) * (255 - alpha) + 127) / 255
        return 0xFF000000.toInt() or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun luminance(color: Int): Double =
        (0.299 * ((color ushr 16) and 0xFF) + 0.587 * ((color ushr 8) and 0xFF) + 0.114 * (color and 0xFF)) / 255.0

    /** Anti-aliased share of the pixel centred on ([x], [y]) that lies inside [style], in a square of [side] pixels. */
    private fun coverage(x: Float, y: Float, side: Float, style: IconShapeStyle): Float {
        val half = side / 2f
        val px = x - half; val py = y - half
        val distance = when (style.shape) {
            IconShapeStyle.Shape.PACK -> return 1f
            IconShapeStyle.Shape.CIRCLE -> hypot(px, py) - half
            IconShapeStyle.Shape.ROUNDED -> roundedDistance(px, py, half, half, side * style.roundness.coerceIn(0, IconShapeStyle.MAX_ROUNDNESS) / 100f)
            // A circle with one nearly square corner at the bottom right.
            IconShapeStyle.Shape.TEARDROP -> roundedDistance(px, py, half, half, if (px > 0f && py > 0f) side * 0.1f else half)
            IconShapeStyle.Shape.SQUIRCLE -> {
                val nx = (abs(px) / half).toDouble(); val ny = (abs(py) / half).toDouble()
                val power = SQUIRCLE_POWER
                val sum = nx.pow(power) + ny.pow(power)
                val slope = power / half * hypot(nx.pow(power - 1), ny.pow(power - 1))
                if (slope < 1e-6) -half else ((sum - 1.0) / slope).toFloat()
            }
        }
        return (0.5f - distance).coerceIn(0f, 1f)
    }

    /** Signed distance to a rounded rectangle centred on the origin; negative inside. */
    private fun roundedDistance(x: Float, y: Float, halfW: Float, halfH: Float, corner: Float): Float {
        val qx = abs(x) - (halfW - corner); val qy = abs(y) - (halfH - corner)
        val outX = if (qx > 0f) qx else 0f; val outY = if (qy > 0f) qy else 0f
        return sqrt(outX * outX + outY * outY) + min(max(qx, qy), 0f) - corner
    }

    private const val SOLID_ALPHA = 200
    /** Marks where the tile's rim is transparent. */
    private const val HOLE = 0
    private const val RIM_STEPS = 720
    private const val RIM_REACH = 18
    private const val RIM_TOLERANCE = 24
    /** How far inside the rim a stripe must still show, as a share of the tile's short side. */
    private const val RIM_DEPTH = 0.07f
    /** The widest touching artwork that is removed, in steps: an eighth of the outline. */
    private const val RIM_GAP = 90
    private const val SQUIRCLE_POWER = 5.0
    private val LIGHT_PLATE = 0xFFFFFFFF.toInt()
    private val DARK_PLATE = 0xFF24262B.toInt()
}
