package dev.magicthemer.theme

import dev.magicthemer.icons.CalendarMapping
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fallback assets for HONOR's launcher to style apps that have no explicit icon.
 *
 * Per HONOR/EMUI's `HwResourcesImpl` and `IconBitmapUtils`:
 * - `icon_mask.png` multiplies each app-icon pixel's alpha by the mask's alpha
 *   (opaque keeps, transparent clips — the inverse of Android's DST_OUT `<iconmask>`).
 * - `icon_background_0.png`, `icon_background_1.png`, ... are drawn behind the masked icon.
 * - `icon_border.png` is drawn on top, AND must be present for `icon_background*.png` to load.
 * - `icon_masks/` ([levelMasks]) holds one mask per stop of HONOR's Icon rounding slider. When the
 *   folder exists, HONOR also clips the theme's own flat icons, which it otherwise never does.
 */
data class ThemeFallbackStyle(
    val maskPng: ByteArray? = null,
    val borderPng: ByteArray? = null,
    val backgroundPngs: List<ByteArray> = emptyList(),
    val levelMasks: Map<String, ByteArray> = emptyMap(),
    /** In an edited theme, drops an existing `icon_masks/` that would clip the new shape again. */
    val replacesLevelMasks: Boolean = false,
) {
    val isEmpty: Boolean get() = maskPng == null && borderPng == null && backgroundPngs.isEmpty() && levelMasks.isEmpty()

    /** Every image in the `icons` archive this style adds, by entry name. */
    fun images(): Map<String, ByteArray> = buildMap {
        maskPng?.let { put("icon_mask.png", it) }
        borderPng?.let { put("icon_border.png", it) }
        backgroundPngs.forEachIndexed { index, png -> put("icon_background_$index.png", png) }
        levelMasks.forEach { (level, png) -> put("$LEVEL_FOLDER$level.png", png) }
    }

    /** [images] plus the folder record, which comes first, and slider configuration that [levelMasks] need. */
    fun entries(): Map<String, ByteArray> = if (levelMasks.isEmpty()) images() else mapOf(LEVEL_FOLDER to ByteArray(0)) + images() +
        ("${LEVEL_FOLDER}icons_config.xml" to IconShaper.HONOR_LEVELS_CONFIG.toByteArray(StandardCharsets.UTF_8))

    companion object {
        const val LEVEL_FOLDER = "icon_masks/"
    }
}

/**
 * Dynamic calendar assets for HONOR's `CalenderDynamicUpdater`:
 * - Preferred per-day sprite mode ([dayPngs], days 1..31): exports
 *   `dynamic_icons/com.android.calendar/calendar<1..31>.png` directly from the pack's
 *   `<calendar prefix="..."/>` drawables so HONOR Launcher displays the pack's exact
 *   artwork for each day of the month via `DynamicIconDrawer.createBitmap` (zero font
 *   collision, zero ghosting, works on frameless line-art packs too).
 * - Legacy background + text fallback ([backgroundPng] + [dateColorHex]): used only
 *   when a pack cannot supply all 31 day drawables.
 */
data class ThemeDynamicCalendar(
    val backgroundPng: ByteArray? = null,
    val dateColorHex: String? = null,
    val dayPngs: Map<Int, ByteArray> = emptyMap(),
) {
    val usesDaySprites: Boolean get() = dayPngs.isNotEmpty()
    val needsLauncherModule: Boolean get() = !usesDaySprites && backgroundPng != null && dateColorHex != null
    val innerEntryCount: Int get() = 2 + if (usesDaySprites) dayPngs.size else if (backgroundPng != null) 2 else 0
}

/** Pure pixel-math helpers for fallback masks, filenames, and dynamic calendar extraction. */
internal object ThemeDynamicAssets {
    const val MAX_BACKGROUNDS = 16
    /** Images an export may add besides app icons: backgrounds, mask, border, 4 slider masks and 31 calendar days. */
    const val RESERVED_IMAGES = MAX_BACKGROUNDS + 37
    /** [RESERVED_IMAGES] plus the calendar and slider folders and the slider configuration. */
    const val RESERVED_ENTRIES = RESERVED_IMAGES + 4
    val CALENDAR_SAMPLE_DAYS = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 12, 15, 18, 21, 24, 27, 30)
    private val HEX_COLOR_PATTERN = Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")
    private val HONOR_DISALLOWED_FILENAME_CHARS = Regex("[^0-9A-Za-z_ ]")
    private val MULTI_SPACE = Regex("\\s+")
    private val ADDED_FILENAME_ENDING = Regex("edited|v\\d+(?:_\\d+)*", RegexOption.IGNORE_CASE)
    private val PREFERRED_CALENDAR_PACKAGES = listOf(
        "com.hihonor.calendar",
        "com.android.calendar",
        "com.huawei.calendar",
    )

    fun isValidHexColor(hex: String): Boolean = HEX_COLOR_PATTERN.matches(hex)

    /** True when every pixel is completely transparent (alpha == 0). */
    fun isBlank(pixels: IntArray): Boolean {
        for (p in pixels) {
            if ((p ushr 24) != 0) return false
        }
        return true
    }

    /**
     * Minimal visually-invisible but non-blank border bitmap (1 corner pixel at 1/255 alpha)
     * so HONOR's `HwResourcesImpl.getAllBgImage()` loads `icon_background_*.png` without
     * shipping an all-transparent blank PNG.
     */
    fun minimalInvisibleBorderPixels(size: Int): IntArray {
        require(size > 0)
        val pixels = IntArray(size * size)
        pixels[0] = 0x01000000
        return pixels
    }

    /**
     * Restricts a theme filename stem to `[0-9A-Za-z_ ]` so HONOR Themes'
     * `ThemeInfo.checkThemeFileName()` keeps the real name instead of replacing
     * internal `packageName` with `<timestamp>.hwt`.
     */
    fun sanitizeHonorFilenameStem(title: String, maxLength: Int = 64): String {
        val cleaned = title
            .replace(HONOR_DISALLOWED_FILENAME_CHARS, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
            .take(maxLength)
            .trim()
        return cleaned.ifBlank { "Magic Theme" }
    }

    /**
     * The file name for a newer [version] of a theme HONOR Themes may already list: `Enix v2` for
     * 12.0.2. Themes removes the old file once it imports a higher version, even when the new one was
     * written to that same path, so an update must never reuse a name. Versions only rise, so this can't.
     */
    fun updateFilenameStem(title: String, version: String): String {
        val number = version.trim().removePrefix("12.0.").replace(Regex("[^0-9]+"), "_").trim('_')
        return sanitizeHonorFilenameStem(title) + " v" + number.ifEmpty { "1" }
    }

    /** True for [title]'s own file name, with or without the endings saves add to it. */
    fun isFilenameStemFor(stem: String, title: String): Boolean {
        val offered = sanitizeHonorFilenameStem(title)
        if (stem.equals(title.trim(), ignoreCase = true) || stem.equals(offered, ignoreCase = true)) return true
        return stem.startsWith("$offered ", ignoreCase = true) && ADDED_FILENAME_ENDING.matches(stem.substring(offered.length + 1))
    }

    /**
     * Converts an Android ADW/Nova `<iconmask>` (DST_OUT: opaque erases, transparent keeps)
     * into HONOR's `icon_mask.png` (DST_IN: opaque black keeps, transparent clips).
     * When [scale] < 1 and a background is present, shrinks the kept silhouette around
     * the center so HONOR scales unthemed icons down inside `icon_background_*.png`.
     */
    fun invertAlphaToBlackMask(sourcePixels: IntArray, width: Int, height: Int, scale: Float = 1f): IntArray {
        require(sourcePixels.size == width * height && width > 0 && height > 0)
        val inverted = IntArray(sourcePixels.size) { i ->
            val keepAlpha = 255 - (sourcePixels[i] ushr 24)
            keepAlpha shl 24
        }
        return scaleCenteredAlphaMask(inverted, width, height, scale)
    }

    /**
     * Derives an HONOR `icon_mask.png` silhouette from an `<iconback>` drawable's alpha
     * channel when the pack does not ship an `<iconmask>`.
     */
    fun alphaSilhouetteToBlackMask(sourcePixels: IntArray, width: Int, height: Int, scale: Float = 1f): IntArray {
        require(sourcePixels.size == width * height && width > 0 && height > 0)
        val silhouette = IntArray(sourcePixels.size) { i -> sourcePixels[i] and (0xff shl 24) }
        return scaleCenteredAlphaMask(silhouette, width, height, scale)
    }

    private fun scaleCenteredAlphaMask(maskPixels: IntArray, width: Int, height: Int, scale: Float): IntArray {
        val clamped = if (scale.isFinite()) scale.coerceIn(0.25f, 1f) else 1f
        if (clamped >= 0.995f || width <= 1 || height <= 1) return maskPixels
        val out = IntArray(width * height)
        val cx = (width - 1) / 2.0f
        val cy = (height - 1) / 2.0f
        for (y in 0 until height) {
            val sy = ((y - cy) / clamped) + cy
            val y0 = sy.toInt()
            if (sy < 0f || sy >= height - 1) continue
            val fy = sy - y0
            val row0 = y0 * width
            val row1 = (y0 + 1) * width
            for (x in 0 until width) {
                val sx = ((x - cx) / clamped) + cx
                if (sx < 0f || sx >= width - 1) continue
                val x0 = sx.toInt()
                val fx = sx - x0
                val a00 = maskPixels[row0 + x0] ushr 24
                val a10 = maskPixels[row0 + x0 + 1] ushr 24
                val a01 = maskPixels[row1 + x0] ushr 24
                val a11 = maskPixels[row1 + x0 + 1] ushr 24
                val top = a00 + (a10 - a00) * fx
                val bottom = a01 + (a11 - a01) * fx
                val alpha = (top + (bottom - top) * fy).roundToInt().coerceIn(0, 255)
                out[y * width + x] = alpha shl 24
            }
        }
        return out
    }

    /** Pick the most relevant `<calendar>` mapping for HONOR's live calendar icon. */
    fun selectCalendarMapping(mappings: List<CalendarMapping>, installedPackages: Set<String>): CalendarMapping? {
        if (mappings.isEmpty()) return null
        for (preferred in PREFERRED_CALENDAR_PACKAGES) {
            mappings.firstOrNull { it.packageName == preferred }?.let { return it }
        }
        mappings.firstOrNull { it.packageName in installedPackages }?.let { return it }
        return mappings.first()
    }

    /**
     * Reconstructs a blank `calendar_background.png` and extracts the pack's digit color
     * by comparing several day-of-month calendar bitmaps.
     *
     * Pixels invariant across ≥75% of days define the true card background; any pixel
     * touched by digit strokes (even bold digits overlapping >50% of days) is resolved
     * by choosing the sample value closest to surrounding invariant background pixels,
     * eliminating ghost-digit artifacts.
     */
    fun extractBackgroundAndDateColor(samples: List<IntArray>, width: Int, height: Int): Pair<IntArray, String> {
        val n = samples.size
        require(n >= 4) { "At least 4 calendar day bitmaps are required." }
        val pixelCount = width * height
        require(pixelCount > 0 && samples.all { it.size == pixelCount }) { "Calendar samples must have matching dimensions." }

        val background = IntArray(pixelCount)
        val invariant = BooleanArray(pixelCount)
        val alphas = IntArray(n)
        val reds = IntArray(n)
        val greens = IntArray(n)
        val blues = IntArray(n)
        // A pixel is true invariant background only when ALL sampled days agree closely;
        // if even one day differs (e.g. day 1 vs day 8), a digit stroke passed over it.
        val strongMajority = n

        fun channelDist(p1: Int, p2: Int): Int =
            abs(((p1 ushr 24) and 0xff) - ((p2 ushr 24) and 0xff)) +
                abs(((p1 ushr 16) and 0xff) - ((p2 ushr 16) and 0xff)) +
                abs(((p1 ushr 8) and 0xff) - ((p2 ushr 8) and 0xff)) +
                abs((p1 and 0xff) - (p2 and 0xff))

        // Pass 1: identify pure invariant background pixels (all n days agree within tolerance).
        for (i in 0 until pixelCount) {
            val first = samples[0][i]
            var allAgree = true
            for (s in 1 until n) {
                val u = samples[s][i]
                if (u != first && channelDist(u, first) > 24) {
                    allAgree = false
                    break
                }
            }
            if (allAgree) {
                background[i] = first
                invariant[i] = true
            }
        }

        // Compute a fallback central invariant background color for isolated regions.
        val centerA = ArrayList<Int>(512)
        val centerR = ArrayList<Int>(512)
        val centerG = ArrayList<Int>(512)
        val centerB = ArrayList<Int>(512)
        for (y in height / 5 until height - height / 5) {
            val row = y * width
            for (x in width / 5 until width - width / 5) {
                val idx = row + x
                if (invariant[idx]) {
                    val p = background[idx]
                    centerA += (p ushr 24) and 0xff
                    centerR += (p ushr 16) and 0xff
                    centerG += (p ushr 8) and 0xff
                    centerB += p and 0xff
                }
            }
        }
        val fallbackBg = if (centerA.isNotEmpty()) {
            centerA.sort(); centerR.sort(); centerG.sort(); centerB.sort()
            val mid = centerA.size / 2
            (centerA[mid] shl 24) or (centerR[mid] shl 16) or (centerG[mid] shl 8) or centerB[mid]
        } else {
            0xFFFFFFFF.toInt()
        }

        fun nearestInvariantColor(x: Int, y: Int): Int {
            var bestColor = fallbackBg
            var found = false
            // Search outward along 4 cardinal rays + diagonals for the nearest invariant background pixel.
            val dirs = arrayOf(
                intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1),
                intArrayOf(-1, -1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(1, 1),
            )
            var sumA = 0; var sumR = 0; var sumG = 0; var sumB = 0; var hits = 0
            val maxRadius = maxOf(width, height) / 2
            for (d in dirs) {
                var r = 1
                while (r <= maxRadius) {
                    val nx = x + d[0] * r
                    val ny = y + d[1] * r
                    if (nx !in 0 until width || ny !in 0 until height) break
                    val nIdx = ny * width + nx
                    if (invariant[nIdx]) {
                        val p = background[nIdx]
                        sumA += (p ushr 24) and 0xff
                        sumR += (p ushr 16) and 0xff
                        sumG += (p ushr 8) and 0xff
                        sumB += p and 0xff
                        hits++
                        break
                    }
                    r++
                }
            }
            if (hits > 0) {
                bestColor = ((sumA / hits) shl 24) or ((sumR / hits) shl 16) or ((sumG / hits) shl 8) or (sumB / hits)
                found = true
            }
            return if (found) bestColor else fallbackBg
        }

        // Pass 2: resolve digit-touched pixels using the sample closest to local invariant background.
        val digitReds = ArrayList<Int>(1024)
        val digitGreens = ArrayList<Int>(1024)
        val digitBlues = ArrayList<Int>(1024)

        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val i = row + x
                val bgPixel = if (invariant[i]) {
                    background[i]
                } else {
                    val refColor = nearestInvariantColor(x, y)
                    var bestSample = refColor
                    var bestDist = Int.MAX_VALUE
                    for (s in 0 until n) {
                        val v = samples[s][i]
                        val dist = channelDist(v, refColor)
                        if (dist < bestDist) {
                            bestDist = dist
                            bestSample = v
                        }
                    }
                    // If even the closest sample is still a digit stroke (every day painted this pixel),
                    // fill seamlessly with the surrounding invariant background color.
                    val chosen = if (bestDist <= 64) bestSample else refColor
                    background[i] = chosen
                    chosen
                }

                // Collect opaque pixels that clearly diverge from the reconstructed background:
                // those belong to the rendered calendar digits.
                val bgA = (bgPixel ushr 24) and 0xff
                val bgR = (bgPixel ushr 16) and 0xff
                val bgG = (bgPixel ushr 8) and 0xff
                val bgB = bgPixel and 0xff
                for (s in 0 until n) {
                    val v = samples[s][i]
                    if (v == bgPixel) continue
                    val a = (v ushr 24) and 0xff
                    if (a < 160) continue
                    val r = (v ushr 16) and 0xff
                    val g = (v ushr 8) and 0xff
                    val b = v and 0xff
                    val diff = abs(a - bgA) + abs(r - bgR) + abs(g - bgG) + abs(b - bgB)
                    if (diff > 96) {
                        digitReds += r
                        digitGreens += g
                        digitBlues += b
                    }
                }
            }
        }

        val dateColorHex = if (digitReds.size >= 20) {
            digitReds.sort(); digitGreens.sort(); digitBlues.sort()
            val mid = digitReds.size / 2
            String.format(Locale.ROOT, "#%02x%02x%02x", digitReds[mid], digitGreens[mid], digitBlues[mid])
        } else {
            contrastingFallbackColor(background, width, height)
        }
        return background to dateColorHex
    }

    private fun contrastingFallbackColor(background: IntArray, width: Int, height: Int): String {
        val xStart = width / 5
        val xEnd = width - xStart
        val yStart = height / 5
        val yEnd = height - yStart
        var lumSum = 0.0
        var count = 0
        for (y in yStart until yEnd) {
            val row = y * width
            for (x in xStart until xEnd) {
                val p = background[row + x]
                val a = (p ushr 24) and 0xff
                if (a < 128) continue
                val r = (p ushr 16) and 0xff
                val g = (p ushr 8) and 0xff
                val b = p and 0xff
                lumSum += 0.299 * r + 0.587 * g + 0.114 * b
                count++
            }
        }
        if (count == 0) return "#ffffff"
        return if (lumSum / count > 150.0) "#1c1b1f" else "#ffffff"
    }

    /** Minimal `theme.xml` for `com.hihonor.android.launcher` setting live calendar text colors. */
    fun launcherThemeXml(dateColorHex: String): ByteArray {
        require(isValidHexColor(dateColorHex)) { "Invalid calendar date color." }
        return """<?xml version="1.0" encoding="UTF-8"?>
<resources>
    <color name="calendar_dynamic_date">$dateColorHex</color>
    <color name="calendar_dynamic">$dateColorHex</color>
    <color name="calendar_dynamic_shadow">#00000000</color>
</resources>
""".toByteArray(StandardCharsets.UTF_8)
    }
}
