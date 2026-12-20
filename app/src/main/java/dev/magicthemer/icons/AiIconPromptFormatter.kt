package dev.magicthemer.icons

import dev.magicthemer.theme.IconImageProcessor
import dev.magicthemer.theme.ThemePreview
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Pure-Kotlin style analyzer and prompt builder for asking an AI image generator for a matching icon. */
object AiIconPromptFormatter {
    enum class PackBackgroundStyle {
        TRANSPARENT_FRAMELESS,
        SHAPED_CIRCLE,
        SHAPED_ROUNDED_SQUARE,
        FULL_BLEED,
    }

    enum class PackPaletteStyle {
        MONOCHROME_LIGHT,
        MONOCHROME_DARK,
        COLORFUL,
    }

    data class PixelBitmap(val pixels: IntArray, val width: Int, val height: Int)

    data class PackStyleProfile(
        val background: PackBackgroundStyle,
        val palette: PackPaletteStyle,
        val coveragePercent: Int,
        val hasSamples: Boolean,
        val opticalFillPercent: Int = coveragePercent,
    )

    /** Recommends shape, fit, background cleanup, and exact scale to match a pack's icons. */
    fun autoMatchOptions(
        sourceAnalysis: IconImageProcessor.SourceAnalysis,
        style: PackStyleProfile,
    ): IconImageProcessor.Options {
        if (!style.hasSamples) {
            return IconImageProcessor.Options(
                shape = IconImageProcessor.IconShape.ORIGINAL,
                fit = if (sourceAnalysis.hasTransparency) IconImageProcessor.FitMode.FIT else IconImageProcessor.FitMode.FILL,
                scalePercent = 100,
                removeBackground = false,
                trimTransparent = false,
            )
        }
        val targetScale = style.coveragePercent.coerceIn(60, 100)
        return when {
            sourceAnalysis.hasTransparency -> IconImageProcessor.Options(
                shape = IconImageProcessor.IconShape.ORIGINAL,
                fit = IconImageProcessor.FitMode.FIT,
                scalePercent = targetScale,
                removeBackground = false,
                trimTransparent = true,
            )
            sourceAnalysis.hasUniformBackground -> {
                if (style.background == PackBackgroundStyle.FULL_BLEED) {
                    IconImageProcessor.Options(
                        shape = IconImageProcessor.IconShape.ORIGINAL,
                        fit = IconImageProcessor.FitMode.FILL,
                        scalePercent = 100,
                        removeBackground = false,
                        trimTransparent = false,
                    )
                } else {
                    IconImageProcessor.Options(
                        shape = IconImageProcessor.IconShape.ORIGINAL,
                        fit = IconImageProcessor.FitMode.FIT,
                        scalePercent = targetScale,
                        removeBackground = true,
                        trimTransparent = true,
                    )
                }
            }
            else -> {
                val shape = when (style.background) {
                    PackBackgroundStyle.SHAPED_CIRCLE -> IconImageProcessor.IconShape.CIRCLE
                    PackBackgroundStyle.SHAPED_ROUNDED_SQUARE -> IconImageProcessor.IconShape.ROUNDED
                    else -> IconImageProcessor.IconShape.ORIGINAL
                }
                val scale = if (style.background == PackBackgroundStyle.FULL_BLEED) 100 else targetScale
                IconImageProcessor.Options(
                    shape = shape,
                    fit = IconImageProcessor.FitMode.FILL,
                    scalePercent = scale,
                    removeBackground = false,
                    trimTransparent = false,
                )
            }
        }
    }

    data class BatchAppItem(
        val packageName: String,
        val label: String,
        val categories: Set<AppCategory> = emptySet(),
    )

    fun gridDimensionsFor(count: Int): Pair<Int, Int> =
        if (count <= 4) 2 to 2 else 3 to 3

    fun analyzeStyle(samples: List<PixelBitmap>): PackStyleProfile {
        val valid = samples.filter { it.width > 0 && it.height > 0 && it.pixels.size == it.width * it.height }
        if (valid.isEmpty()) {
            return PackStyleProfile(
                background = PackBackgroundStyle.TRANSPARENT_FRAMELESS,
                palette = PackPaletteStyle.COLORFUL,
                coveragePercent = 82,
                hasSamples = false,
            )
        }

        val coverages = ArrayList<Double>(valid.size)
        val opticalFills = ArrayList<Double>(valid.size)
        var fullBleedCount = 0
        var circleCount = 0
        var roundedSquareCount = 0
        var analyzedNonEmpty = 0

        var totalOpaque = 0L
        var lowSatCount = 0L
        var lumSum = 0.0

        for (sample in valid) {
            val w = sample.width
            val h = sample.height
            val px = sample.pixels

            var minX = w
            var minY = h
            var maxX = -1
            var maxY = -1
            var opaqueCount = 0

            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    val p = px[row + x]
                    val a = p ushr 24
                    if (a >= 32) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                        opaqueCount++
                    }
                    if (a >= 128) {
                        val r = (p ushr 16) and 0xFF
                        val g = (p ushr 8) and 0xFF
                        val b = p and 0xFF
                        val sat = max(r, max(g, b)) - min(r, min(g, b))
                        if (sat <= 32) lowSatCount++
                        lumSum += relativeLuminance(r, g, b)
                        totalOpaque++
                    }
                }
            }
            if (opaqueCount == 0 || maxX < minX || maxY < minY) continue
            analyzedNonEmpty++

            val boxW = maxX - minX + 1
            val boxH = maxY - minY + 1
            coverages += max(boxW, boxH).toDouble() / max(w, h).toDouble()
            opticalFills += sqrt(opaqueCount.toDouble() / (w * h).toDouble())

            val cornerSize = max(1, min(w, h) / 24)
            var opaqueCorners = 0
            val cornerCoords = listOf(0 to 0, (w - cornerSize) to 0, 0 to (h - cornerSize), (w - cornerSize) to (h - cornerSize))
            for ((cx, cy) in cornerCoords) {
                var cOpaque = 0
                var cTotal = 0
                for (dy in 0 until cornerSize) {
                    val row = (cy + dy) * w
                    for (dx in 0 until cornerSize) {
                        cTotal++
                        if ((px[row + cx + dx] ushr 24) >= 200) cOpaque++
                    }
                }
                if (cTotal > 0 && cOpaque * 2 >= cTotal) opaqueCorners++
            }
            if (opaqueCorners >= 3) {
                fullBleedCount++
                continue
            }

            val cx = (minX + maxX) / 2.0
            val cy = (minY + maxY) / 2.0
            val half = min(boxW, boxH) / 2.0
            val fillRatio = opaqueCount.toDouble() / (boxW * boxH).toDouble()
            if (looksLikeCircle(px, w, h, cx, cy, half)) {
                circleCount++
            } else if (fillRatio >= 0.72) {
                roundedSquareCount++
            }
        }

        if (analyzedNonEmpty == 0) {
            return PackStyleProfile(
                background = PackBackgroundStyle.TRANSPARENT_FRAMELESS,
                palette = PackPaletteStyle.COLORFUL,
                coveragePercent = 82,
                hasSamples = false,
            )
        }

        coverages.sort()
        opticalFills.sort()
        val medianCoverage = (coverages[coverages.size / 2] * 100.0).roundToInt().coerceIn(55, 98)
        val medianOpticalFill = (opticalFills[opticalFills.size / 2] * 100.0).roundToInt().coerceIn(35, 98)
        val majority = ceil(analyzedNonEmpty * 0.6).toInt()
        val background = when {
            fullBleedCount * 2 > analyzedNonEmpty -> PackBackgroundStyle.FULL_BLEED
            circleCount >= majority -> PackBackgroundStyle.SHAPED_CIRCLE
            roundedSquareCount >= majority -> PackBackgroundStyle.SHAPED_ROUNDED_SQUARE
            else -> PackBackgroundStyle.TRANSPARENT_FRAMELESS
        }

        val palette = if (totalOpaque == 0L) {
            PackPaletteStyle.COLORFUL
        } else {
            val lowSatFraction = lowSatCount.toDouble() / totalOpaque.toDouble()
            val meanLum = lumSum / totalOpaque.toDouble()
            when {
                lowSatFraction >= 0.85 && meanLum >= 0.55 -> PackPaletteStyle.MONOCHROME_LIGHT
                lowSatFraction >= 0.85 -> PackPaletteStyle.MONOCHROME_DARK
                else -> PackPaletteStyle.COLORFUL
            }
        }

        return PackStyleProfile(background, palette, medianCoverage, hasSamples = true, opticalFillPercent = medianOpticalFill)
    }

    private fun looksLikeCircle(pixels: IntArray, w: Int, h: Int, cx: Double, cy: Double, half: Double): Boolean {
        if (half < 4.0) return false
        fun isOpaque(x: Double, y: Double): Boolean {
            val ix = x.roundToInt().coerceIn(0, w - 1)
            val iy = y.roundToInt().coerceIn(0, h - 1)
            return (pixels[iy * w + ix] ushr 24) >= 160
        }
        val innerDiag = 0.68 * half
        val outerDiag = 0.84 * half
        val cardinal = 0.85 * half

        val cardinalHits = listOf(
            isOpaque(cx + cardinal, cy),
            isOpaque(cx - cardinal, cy),
            isOpaque(cx, cy + cardinal),
            isOpaque(cx, cy - cardinal),
        ).count { it }
        val innerDiagHits = listOf(
            isOpaque(cx + innerDiag, cy + innerDiag),
            isOpaque(cx - innerDiag, cy + innerDiag),
            isOpaque(cx + innerDiag, cy - innerDiag),
            isOpaque(cx - innerDiag, cy - innerDiag),
        ).count { it }
        val outerDiagTransparent = listOf(
            !isOpaque(cx + outerDiag, cy + outerDiag),
            !isOpaque(cx - outerDiag, cy + outerDiag),
            !isOpaque(cx + outerDiag, cy - outerDiag),
            !isOpaque(cx - outerDiag, cy - outerDiag),
        ).count { it }

        return cardinalHits >= 3 && innerDiagHits >= 3 && outerDiagTransparent >= 3
    }

    fun selectReferencePackages(
        packPackages: Collection<String>,
        installedPackages: Collection<String>,
        artwork: (String) -> String? = { null },
        excludePackage: String,
        count: Int = 9,
    ): List<String> = ThemePreview.pickPackages(
        available = packPackages.filter { it != excludePackage },
        installed = installedPackages.filter { it != excludePackage },
        artwork = artwork,
        count = count,
    )

    fun buildPrompt(
        appLabel: String,
        packageName: String,
        categories: Set<AppCategory>,
        packLabel: String?,
        style: PackStyleProfile,
        hasReferenceImage: Boolean,
        extraNotes: String = "",
    ): String = buildString {
        val trimmedPack = packLabel?.trim()?.takeIf { it.isNotEmpty() }
        append("Create a single replacement Android app icon for ")
        append(appLabel.trim().ifEmpty { packageName })
        append(" (").append(packageName).append(")")
        if (categories.isNotEmpty()) {
            val categoryNames = categories.map { it.name.lowercase().replace('_', ' ') }.sorted().joinToString(", ")
            append(", a ").append(categoryNames).append(" app")
        }
        if (trimmedPack != null) {
            append(", matching the exact visual style of the \"").append(trimmedPack).append("\" icon pack")
        }
        append(".\n\n")

        if (hasReferenceImage) {
            append("Attached reference sheet:\n")
            append("- Top: the original app icon — keep its recognizable brand symbol and identity.\n")
            append("- Bottom grid: real icons from ")
            append(trimmedPack ?: "this icon pack")
            append(" — match their exact stroke weight, shape, color palette, shading, corner style, and visual density.\n\n")
        }

        append("Style requirements:\n")
        when (style.palette) {
            PackPaletteStyle.MONOCHROME_LIGHT -> append("- Palette: crisp monochrome white/light artwork (matching the reference lines/fills).\n")
            PackPaletteStyle.MONOCHROME_DARK -> append("- Palette: crisp monochrome dark/black artwork (matching the reference lines/fills).\n")
            PackPaletteStyle.COLORFUL -> append("- Palette: rich colors matching the exact saturation, tone, and shading of the reference icons.\n")
        }
        when (style.background) {
            PackBackgroundStyle.SHAPED_CIRCLE -> append("- Container: circular badge matching the reference icons' edge treatment and lighting.\n")
            PackBackgroundStyle.SHAPED_ROUNDED_SQUARE -> append("- Container: rounded-square tile matching the reference icons' corner radius and depth.\n")
            PackBackgroundStyle.FULL_BLEED -> append("- Container: full-bleed square canvas matching the reference icons.\n")
            PackBackgroundStyle.TRANSPARENT_FRAMELESS -> append("- Container: frameless floating glyph with no background card or box.\n")
        }
        append("- Scale & framing: centered inside a 1:1 square canvas, spanning roughly ")
        append(style.coveragePercent)
        append("% of the icon width/height with balanced padding.\n\n")

        append("Output requirements:\n")
        append("- Return ONE standalone 1024×1024 PNG app icon only.\n")
        append("- No reference grid, no comparison sheet, no text labels, no phone frame, no shadows outside the canvas, no watermarks.\n")
        append("- Use a transparent background. If transparency is not supported, use a completely flat solid high-contrast background color not used anywhere in the icon so it can be removed cleanly.")

        val notes = extraNotes.trim()
        if (notes.isNotEmpty()) {
            append("\n\nExtra notes:\n").append(notes)
        }
    }

    fun buildBatchPrompt(
        apps: List<BatchAppItem>,
        gridCols: Int,
        gridRows: Int,
        packLabel: String?,
        style: PackStyleProfile,
        hasReferenceImage: Boolean,
        extraNotes: String = "",
    ): String = buildString {
        val totalSlots = gridCols * gridRows
        require(apps.isNotEmpty() && apps.size <= totalSlots) { "Batch must contain 1..$totalSlots apps." }
        val trimmedPack = packLabel?.trim()?.takeIf { it.isNotEmpty() }
        val outputPx = if (max(gridCols, gridRows) >= 3) 1536 else 1024

        append("Create ONE square image containing a clean ${gridCols}×${gridRows} grid of replacement Android app icons")
        if (trimmedPack != null) {
            append(" matching the exact visual style of the \"").append(trimmedPack).append("\" icon pack")
        }
        append(".\n\n")

        if (hasReferenceImage) {
            append("Attached reference sheet:\n")
            append("- Top: numbered original app icons (#1–#").append(apps.size)
            append(") arranged in the exact ${gridCols}×${gridRows} positions to generate.\n")
            append("- Bottom: real style reference icons from ")
            append(trimmedPack ?: "this icon pack")
            append(" — match their exact stroke weight, shape, color palette, shading, corner style, and visual density.\n\n")
        }

        append("Grid positions (exact row-major order):\n")
        apps.forEachIndexed { index, app ->
            val row = index / gridCols
            val col = index % gridCols
            val positionName = positionLabel(row, col, gridRows, gridCols)
            append(index + 1).append(". Row ").append(row + 1).append(", col ").append(col + 1)
            if (positionName != null) append(" (").append(positionName).append(')')
            append(": ").append(app.label.trim().ifEmpty { app.packageName })
            append(" (").append(app.packageName).append(')')
            if (app.categories.isNotEmpty()) {
                val categoryNames = app.categories.map { it.name.lowercase().replace('_', ' ') }.sorted().joinToString(", ")
                append(" — ").append(categoryNames)
            }
            append('\n')
        }
        if (apps.size < totalSlots) {
            val emptyCount = totalSlots - apps.size
            append("- Leave the remaining ").append(emptyCount)
            append(if (emptyCount == 1) " trailing cell" else " trailing cells")
            append(" completely blank (background only).\n")
        }
        append('\n')

        append("Style requirements:\n")
        when (style.palette) {
            PackPaletteStyle.MONOCHROME_LIGHT -> append("- Palette: crisp monochrome white/light artwork (matching the reference lines/fills).\n")
            PackPaletteStyle.MONOCHROME_DARK -> append("- Palette: crisp monochrome dark/black artwork (matching the reference lines/fills).\n")
            PackPaletteStyle.COLORFUL -> append("- Palette: rich colors matching the exact saturation, tone, and shading of the reference icons.\n")
        }
        when (style.background) {
            PackBackgroundStyle.SHAPED_CIRCLE -> append("- Container: circular badge matching the reference icons' edge treatment and lighting.\n")
            PackBackgroundStyle.SHAPED_ROUNDED_SQUARE -> append("- Container: rounded-square tile matching the reference icons' corner radius and depth.\n")
            PackBackgroundStyle.FULL_BLEED -> append("- Container: full-bleed square tile inside each cell.\n")
            PackBackgroundStyle.TRANSPARENT_FRAMELESS -> append("- Container: frameless floating glyph with no background card or box.\n")
        }
        append("- Scale & framing: each icon centered inside its own equal grid cell, spanning roughly ")
        append(style.coveragePercent)
        append("% of its cell width/height with generous even margins between cells.\n\n")

        append("Output requirements:\n")
        append("- Return ONE standalone ${outputPx}×${outputPx} square PNG divided evenly into an exact ${gridCols}×${gridRows} grid of equal square cells.\n")
        append("- NO grid lines, NO divider bars, NO cell borders, NO numbers, NO text labels, NO watermarks.\n")
        append("- Keep every icon strictly inside its cell without overlapping neighboring cells.\n")
        append("- Use a transparent background. If transparency is not supported, use ONE completely flat solid high-contrast background color not used anywhere in the icons so each cell can be cut out cleanly.")

        val notes = extraNotes.trim()
        if (notes.isNotEmpty()) {
            append("\n\nExtra notes:\n").append(notes)
        }
    }

    private fun positionLabel(row: Int, col: Int, totalRows: Int, totalCols: Int): String? {
        val v = when (row) {
            0 -> "top"
            totalRows - 1 -> "bottom"
            else -> if (totalRows == 3 && row == 1) "middle" else return null
        }
        val h = when (col) {
            0 -> "left"
            totalCols - 1 -> "right"
            else -> if (totalCols == 3 && col == 1) "center" else return null
        }
        return if (v == "middle" && h == "center") "center" else "$v-$h"
    }

    private fun relativeLuminance(r: Int, g: Int, b: Int): Double {
        fun channel(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
    }
}
