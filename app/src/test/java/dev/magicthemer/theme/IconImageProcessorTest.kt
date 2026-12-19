package dev.magicthemer.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IconImageProcessorTest {
    @Test fun analyzesTransparentUniformAndMulticolorImages() {
        val w = 32
        val h = 32

        // Transparent border around a solid circle.
        val transparent = IntArray(w * h)
        for (y in 8 until 24) for (x in 8 until 24) transparent[y * w + x] = 0xFFFF0000.toInt()
        val transparentInfo = IconImageProcessor.analyze(transparent, w, h)
        assertTrue(transparentInfo.hasTransparency)
        assertFalse(transparentInfo.hasUniformBackground)

        // Uniform white background.
        val uniform = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        for (y in 10 until 22) for (x in 10 until 22) uniform[y * w + x] = 0xFF0055FF.toInt()
        val uniformInfo = IconImageProcessor.analyze(uniform, w, h)
        assertFalse(uniformInfo.hasTransparency)
        assertTrue(uniformInfo.hasUniformBackground)
        assertEquals(0xFFFFFFFF.toInt(), uniformInfo.cornerColor)

        // Multicolor photo-like border.
        val photo = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val r = (x * 8).coerceIn(0, 255)
            val g = (y * 8).coerceIn(0, 255)
            val b = ((x + y) * 4).coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val photoInfo = IconImageProcessor.analyze(photo, w, h)
        assertFalse(photoInfo.hasTransparency)
        assertFalse(photoInfo.hasUniformBackground)
    }

    @Test fun removesBorderBackgroundPreservingEnclosedInteriorAndGuardingSolid() {
        val w = 40
        val h = 40
        // White background -> dark blue ring -> enclosed white core.
        val ring = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        for (y in 8 until 32) for (x in 8 until 32) ring[y * w + x] = 0xFF102080.toInt()
        for (y in 14 until 26) for (x in 14 until 26) ring[y * w + x] = 0xFFFFFFFF.toInt()

        val cleaned = IconImageProcessor.removeBorderBackground(ring, w, h, tolerance = 38)
        assertEquals(0, cleaned[0] ushr 24) // Outer corner removed.
        assertEquals(0, cleaned[20 * w + 2] ushr 24) // Outer edge removed.
        assertEquals(255, cleaned[10 * w + 20] ushr 24) // Blue frame kept.
        assertEquals(255, cleaned[20 * w + 20] ushr 24) // Enclosed white interior preserved!

        // Solid uniform square must NOT be wiped blank.
        val solid = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val guarded = IconImageProcessor.removeBorderBackground(solid, w, h, tolerance = 38)
        assertTrue(guarded.contentEquals(solid))
    }

    @Test fun processesFitFillShapesScaleAndAutoTrim() {
        // Wide 80x40 image: left/right blue, middle green.
        val w = 80
        val h = 40
        val wide = IntArray(w * h) { i ->
            val x = i % w
            if (x in 20 until 60) 0xFF00AA44.toInt() else 0xFF2244CC.toInt()
        }

        // FIT leaves top/bottom transparent margins.
        val fitted = IconImageProcessor.process(
            wide, w, h, targetSize = 64,
            options = IconImageProcessor.Options(fit = IconImageProcessor.FitMode.FIT),
        )
        assertEquals(0, fitted[2 * 64 + 32] ushr 24)
        assertEquals(255, fitted[32 * 64 + 32] ushr 24)

        // FILL fills top/bottom completely.
        val filled = IconImageProcessor.process(
            wide, w, h, targetSize = 64,
            options = IconImageProcessor.Options(fit = IconImageProcessor.FitMode.FILL),
        )
        assertEquals(255, filled[2 * 64 + 32] ushr 24)
        assertEquals(255, filled[32 * 64 + 32] ushr 24)

        // CIRCLE clips corners while keeping center and cardinal points opaque.
        val circle = IconImageProcessor.process(
            wide, w, h, targetSize = 64,
            options = IconImageProcessor.Options(shape = IconImageProcessor.IconShape.CIRCLE, fit = IconImageProcessor.FitMode.FILL),
        )
        assertEquals(0, circle[0] ushr 24)
        assertEquals(0, circle[63] ushr 24)
        assertEquals(255, circle[32 * 64 + 32] ushr 24)
        assertEquals(255, circle[2 * 64 + 32] ushr 24)

        // ROUNDED clips extreme corners while keeping inner-corner points opaque.
        val rounded = IconImageProcessor.process(
            wide, w, h, targetSize = 64,
            options = IconImageProcessor.Options(shape = IconImageProcessor.IconShape.ROUNDED, fit = IconImageProcessor.FitMode.FILL),
        )
        assertEquals(0, rounded[0] ushr 24)
        assertEquals(255, rounded[10 * 64 + 10] ushr 24)

        // Scale percent shrinks content to create transparent padding.
        val scaled = IconImageProcessor.process(
            wide, w, h, targetSize = 64,
            options = IconImageProcessor.Options(fit = IconImageProcessor.FitMode.FILL, scalePercent = 70),
        )
        assertEquals(0, scaled[2 * 64 + 32] ushr 24)
        assertEquals(255, scaled[32 * 64 + 32] ushr 24)

        // removeBackground trims and centers the foreground object.
        val padded = IntArray(80 * 80) { 0xFFFFFFFF.toInt() }
        for (y in 30 until 50) for (x in 30 until 50) padded[y * 80 + x] = 0xFFEE3322.toInt()
        val trimmed = IconImageProcessor.process(
            padded, 80, 80, targetSize = 64,
            options = IconImageProcessor.Options(fit = IconImageProcessor.FitMode.FILL, removeBackground = true),
        )
        assertEquals(0, trimmed[0] ushr 24)
        assertEquals(255, trimmed[32 * 64 + 32] ushr 24)
        // Object spans most of the center row after trimming.
        assertEquals(255, trimmed[32 * 64 + 10] ushr 24)
    }

    @Test fun serializesAndParsesOptionsSafely() {
        val opts = IconImageProcessor.Options(
            shape = IconImageProcessor.IconShape.ROUNDED,
            fit = IconImageProcessor.FitMode.FIT,
            scalePercent = 85,
            removeBackground = true,
        )
        assertEquals(opts.copy(bgTolerance = 38), IconImageProcessor.Options.parse(opts.serialize()))
        // Legacy 4-field preset still parses with trimTransparent = false.
        assertEquals(
            IconImageProcessor.Options(IconImageProcessor.IconShape.ROUNDED, IconImageProcessor.FitMode.FIT, 85, true, trimTransparent = false),
            IconImageProcessor.Options.parse("ROUNDED|FIT|85|1"),
        )
        assertEquals(
            IconImageProcessor.Options(IconImageProcessor.IconShape.CIRCLE, IconImageProcessor.FitMode.FIT, 78, false, trimTransparent = true),
            IconImageProcessor.Options.parse("CIRCLE|FIT|78|0|1"),
        )
        assertEquals(null, IconImageProcessor.Options.parse(null))
        assertEquals(null, IconImageProcessor.Options.parse(""))
        assertEquals(null, IconImageProcessor.Options.parse("BAD|FIT|100|0"))
        assertEquals(null, IconImageProcessor.Options.parse("ROUNDED|FIT|200|0"))
        assertEquals(null, IconImageProcessor.Options.parse("ROUNDED|FIT|85|2"))
        assertEquals(null, IconImageProcessor.Options.parse("ROUNDED|FIT|85|1|2"))
        assertEquals(null, IconImageProcessor.Options.parse("ROUNDED|FIT|85"))
    }

    @Test fun slicesExactPartialAndShiftedGrids() {
        // Exact 2x2 grid with 4 distinct colors.
        val colors = intArrayOf(
            0xFFFF0000.toInt(), 0xFF00FF00.toInt(),
            0xFF0000FF.toInt(), 0xFFFFFF00.toInt(),
        )
        val size = 80
        val exact = IntArray(size * size) { i ->
            val x = i % size
            val y = i / size
            val col = if (x < 40) 0 else 1
            val row = if (y < 40) 0 else 1
            colors[row * 2 + col]
        }
        val exactCells = IconImageProcessor.sliceGrid(exact, size, size, cols = 2, rows = 2, count = 4, autoAlignCells = false)
        assertEquals(4, exactCells.size)
        for (i in 0 until 4) {
            assertEquals(40, exactCells[i].width)
            assertEquals(40, exactCells[i].height)
            assertEquals(colors[i], exactCells[i].pixels[20 * 40 + 20])
        }

        // Partial 2x2 grid (3 cells only).
        val partialCells = IconImageProcessor.sliceGrid(exact, size, size, cols = 2, rows = 2, count = 3, autoAlignCells = false)
        assertEquals(3, partialCells.size)
        assertEquals(colors[2], partialCells[2].pixels[20 * 40 + 20])

        // Shifted 3x3 grid with transparent outer padding and uneven gutters.
        val gSize = 180
        val shifted = IntArray(gSize * gSize)
        val xRanges = listOf(18..54, 68..108, 122..160)
        val yRanges = listOf(16..52, 66..106, 120..158)
        for (r in 0 until 3) for (c in 0 until 3) {
            val color = (0xFF shl 24) or ((40 + r * 70) shl 16) or ((40 + c * 70) shl 8) or 0xCC
            for (y in yRanges[r]) for (x in xRanges[c]) {
                shifted[y * gSize + x] = color
            }
        }
        val aligned = IconImageProcessor.sliceGrid(shifted, gSize, gSize, cols = 3, rows = 3, count = 9, autoAlignCells = true)
        assertEquals(9, aligned.size)
        for (r in 0 until 3) for (c in 0 until 3) {
            val expected = (0xFF shl 24) or ((40 + r * 70) shl 16) or ((40 + c * 70) shl 8) or 0xCC
            val cell = aligned[r * 3 + c]
            assertEquals(expected, cell.pixels[(cell.height / 2) * cell.width + (cell.width / 2)])
        }

        // Regression test (GLM-5.4 #1): 3x3 partial grids with count=6 and count=4.
        val partialColors = Array(6) { idx ->
            (0xFF shl 24) or ((50 + idx * 35) shl 16) or ((200 - idx * 25) shl 8) or 0xAA
        }
        val grid6 = IntArray(gSize * gSize) // transparent background
        val grid6White = IntArray(gSize * gSize) { 0xFFFFFFFF.toInt() }
        for (idx in 0 until 6) {
            val r = idx / 3
            val c = idx % 3
            for (y in yRanges[r]) for (x in xRanges[c]) {
                grid6[y * gSize + x] = partialColors[idx]
                grid6White[y * gSize + x] = partialColors[idx]
            }
        }
        for (src in listOf(grid6, grid6White)) {
            val sliced6 = IconImageProcessor.sliceGrid(src, gSize, gSize, cols = 3, rows = 3, count = 6, autoAlignCells = true)
            assertEquals(6, sliced6.size)
            for (idx in 0 until 6) {
                val cell = sliced6[idx]
                assertEquals(partialColors[idx], cell.pixels[(cell.height / 2) * cell.width + (cell.width / 2)])
            }
            val sliced4 = IconImageProcessor.sliceGrid(src, gSize, gSize, cols = 3, rows = 3, count = 4, autoAlignCells = true)
            assertEquals(4, sliced4.size)
            for (idx in 0 until 4) {
                val cell = sliced4[idx]
                assertEquals(partialColors[idx], cell.pixels[(cell.height / 2) * cell.width + (cell.width / 2)])
            }
        }
    }

    @Test fun allowsSmallGlyphBgRemovalTrimsPaddingScalesAbove100AndUsesCache() {
        // Tiny glyph (~0.5% of pixels) must still have solid background stripped (GLM-5.4 #10).
        val w = 100
        val h = 100
        val tiny = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        for (y in 46 until 54) for (x in 46 until 54) tiny[y * w + x] = 0xFF112233.toInt()
        val removed = IconImageProcessor.removeBorderBackground(tiny, w, h, tolerance = 38)
        assertEquals(0, removed[0] ushr 24)
        assertEquals(255, removed[50 * w + 50] ushr 24)

        // Precomputed bg-removed pixels produce identical output.
        val optsBg = IconImageProcessor.Options(fit = IconImageProcessor.FitMode.FIT, scalePercent = 80, removeBackground = true, trimTransparent = true)
        val fresh = IconImageProcessor.process(tiny, w, h, targetSize = 64, options = optsBg)
        val cached = IconImageProcessor.process(tiny, w, h, targetSize = 64, options = optsBg, precomputedBgRemoved = removed)
        assertTrue(fresh.contentEquals(cached))

        // trimTransparent normalizes padded transparent icon to exact scalePercent span.
        val padded = IntArray(100 * 100)
        for (y in 25 until 75) for (x in 25 until 75) padded[y * 100 + x] = 0xFF33AA55.toInt()
        val normalized = IconImageProcessor.process(
            padded, 100, 100, targetSize = 100,
            options = IconImageProcessor.Options(fit = IconImageProcessor.FitMode.FIT, scalePercent = 80, trimTransparent = true),
        )
        var minX = 100
        var maxX = -1
        for (x in 0 until 100) {
            if ((normalized[50 * 100 + x] ushr 24) >= 128) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
            }
        }
        val span = maxX - minX + 1
        assertTrue("Expected span ~80 px, got $span", span in 78..82)

        // scalePercent > 100 zooms in cleanly without crashing.
        val zoomed = IconImageProcessor.process(
            padded, 100, 100, targetSize = 64,
            options = IconImageProcessor.Options(fit = IconImageProcessor.FitMode.FILL, scalePercent = 115, trimTransparent = true),
        )
        assertEquals(255, zoomed[32 * 64 + 32] ushr 24)

        // Soft edge feathering attenuates near-border transition pixels between tolerance and tolerance+48.
        val feathered = IntArray(32 * 32) { 0xFFFFFFFF.toInt() }
        for (y in 10 until 22) for (x in 10 until 22) feathered[y * 32 + x] = 0xFF101010.toInt()
        // Transition pixel right outside the dark square: RGB distance = 3 * 20 = 60 (in (38, 86]).
        feathered[10 * 32 + 9] = 0xFFEBEBEB.toInt()
        val out = IconImageProcessor.removeBorderBackground(feathered, 32, 32, tolerance = 38)
        val transitionAlpha = out[10 * 32 + 9] ushr 24
        assertTrue("Expected feathered alpha in 1..254, got $transitionAlpha", transitionAlpha in 1..254)
    }
}
