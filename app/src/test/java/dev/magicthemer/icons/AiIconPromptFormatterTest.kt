package dev.magicthemer.icons

import dev.magicthemer.theme.IconImageProcessor
import kotlin.math.hypot
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiIconPromptFormatterTest {
    private fun makeBitmap(size: Int, pixelAt: (Int, Int) -> Int): AiIconPromptFormatter.PixelBitmap {
        val px = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) px[y * size + x] = pixelAt(x, y)
        return AiIconPromptFormatter.PixelBitmap(px, size, size)
    }

    @Test fun analyzesMonochromeLineArtCirclesRoundedSquaresFullBleedAndEmpty() {
        val empty = AiIconPromptFormatter.analyzeStyle(emptyList())
        assertFalse(empty.hasSamples)
        assertEquals(AiIconPromptFormatter.PackBackgroundStyle.TRANSPARENT_FRAMELESS, empty.background)
        assertEquals(AiIconPromptFormatter.PackPaletteStyle.COLORFUL, empty.palette)

        // White frameless line-art glyph.
        val whiteLine = makeBitmap(64) { x, y ->
            val onCross = (x in 29..34 && y in 12..51) || (y in 29..34 && x in 12..51)
            if (onCross) 0xFFFFFFFF.toInt() else 0
        }
        val whiteProfile = AiIconPromptFormatter.analyzeStyle(listOf(whiteLine, whiteLine))
        assertTrue(whiteProfile.hasSamples)
        assertEquals(AiIconPromptFormatter.PackBackgroundStyle.TRANSPARENT_FRAMELESS, whiteProfile.background)
        assertEquals(AiIconPromptFormatter.PackPaletteStyle.MONOCHROME_LIGHT, whiteProfile.palette)

        // Black frameless line-art glyph.
        val blackLine = makeBitmap(64) { x, y ->
            val onCross = (x in 29..34 && y in 12..51) || (y in 29..34 && x in 12..51)
            if (onCross) 0xFF101010.toInt() else 0
        }
        val blackProfile = AiIconPromptFormatter.analyzeStyle(listOf(blackLine))
        assertEquals(AiIconPromptFormatter.PackBackgroundStyle.TRANSPARENT_FRAMELESS, blackProfile.background)
        assertEquals(AiIconPromptFormatter.PackPaletteStyle.MONOCHROME_DARK, blackProfile.palette)

        // Colorful circular badge.
        val circle = makeBitmap(64) { x, y ->
            val dist = hypot(x - 31.5, y - 31.5)
            if (dist <= 26.0) 0xFF2196F3.toInt() else 0
        }
        val circleProfile = AiIconPromptFormatter.analyzeStyle(listOf(circle, circle))
        assertEquals(AiIconPromptFormatter.PackBackgroundStyle.SHAPED_CIRCLE, circleProfile.background)
        assertEquals(AiIconPromptFormatter.PackPaletteStyle.COLORFUL, circleProfile.palette)

        // Rounded-square tile.
        val roundedSquare = makeBitmap(64) { x, y ->
            val ax = kotlin.math.abs(x - 31.5)
            val ay = kotlin.math.abs(y - 31.5)
            val inside = if (ax <= 14 && ay <= 26 || ay <= 14 && ax <= 26) true else {
                hypot(max(ax - 14, 0.0), max(ay - 14, 0.0)) <= 12.0
            }
            if (inside) 0xFFE91E63.toInt() else 0
        }
        val roundedProfile = AiIconPromptFormatter.analyzeStyle(listOf(roundedSquare, roundedSquare))
        assertEquals(AiIconPromptFormatter.PackBackgroundStyle.SHAPED_ROUNDED_SQUARE, roundedProfile.background)

        // Full-bleed square canvas.
        val fullBleed = makeBitmap(64) { _, _ -> 0xFF4CAF50.toInt() }
        val fullProfile = AiIconPromptFormatter.analyzeStyle(listOf(fullBleed))
        assertEquals(AiIconPromptFormatter.PackBackgroundStyle.FULL_BLEED, fullProfile.background)
    }

    @Test fun selectsDistinctReferencePackagesExcludingTarget() {
        val pack = listOf("com.target.app", "com.android.camera", "com.dup.one", "com.dup.two", "com.android.settings")
        val art = mapOf(
            "com.target.app" to "target",
            "com.android.camera" to "cam",
            "com.dup.one" to "same_art",
            "com.dup.two" to "same_art",
            "com.android.settings" to "gear",
        )
        val picked = AiIconPromptFormatter.selectReferencePackages(
            packPackages = pack,
            installedPackages = listOf("com.target.app", "com.dup.one", "com.android.camera"),
            artwork = { art[it] },
            excludePackage = "com.target.app",
            count = 9,
        )
        assertFalse("com.target.app" in picked)
        assertTrue("com.android.camera" in picked)
        assertTrue("com.android.settings" in picked)
        // Only one of the two packages sharing `same_art` should be included.
        assertEquals(1, picked.count { it == "com.dup.one" || it == "com.dup.two" })
    }

    @Test fun buildsPromptWithAndWithoutPackReferenceAndNotes() {
        val style = AiIconPromptFormatter.PackStyleProfile(
            background = AiIconPromptFormatter.PackBackgroundStyle.SHAPED_CIRCLE,
            palette = AiIconPromptFormatter.PackPaletteStyle.MONOCHROME_LIGHT,
            coveragePercent = 80,
            hasSamples = true,
        )
        val withPack = AiIconPromptFormatter.buildPrompt(
            appLabel = "My Bank",
            packageName = "com.bank.app",
            categories = setOf(AppCategory.MONEY),
            packLabel = "Arcticons",
            style = style,
            hasReferenceImage = true,
            extraNotes = "Keep the shield outline simple.",
        )
        assertTrue(withPack.contains("My Bank (com.bank.app)"))
        assertTrue(withPack.contains("Arcticons"))
        assertTrue(withPack.contains("Attached reference sheet:"))
        assertTrue(withPack.contains("monochrome white/light"))
        assertTrue(withPack.contains("circular badge"))
        assertTrue(withPack.contains("80%"))
        assertTrue(withPack.contains("1024×1024 PNG"))
        assertTrue(withPack.contains("Keep the shield outline simple."))

        val minimal = AiIconPromptFormatter.buildPrompt(
            appLabel = "Demo",
            packageName = "com.demo",
            categories = emptySet(),
            packLabel = null,
            style = style.copy(hasSamples = false, palette = AiIconPromptFormatter.PackPaletteStyle.COLORFUL),
            hasReferenceImage = false,
        )
        assertTrue(minimal.contains("Demo (com.demo)"))
        assertFalse(minimal.contains("Attached reference sheet:"))
        assertFalse(minimal.contains("Extra notes:"))
    }

    @Test fun computesGridDimensionsAndBuildsBatchPrompts() {
        assertEquals(2 to 2, AiIconPromptFormatter.gridDimensionsFor(1))
        assertEquals(2 to 2, AiIconPromptFormatter.gridDimensionsFor(4))
        assertEquals(3 to 3, AiIconPromptFormatter.gridDimensionsFor(5))
        assertEquals(3 to 3, AiIconPromptFormatter.gridDimensionsFor(9))

        val style = AiIconPromptFormatter.PackStyleProfile(
            background = AiIconPromptFormatter.PackBackgroundStyle.SHAPED_ROUNDED_SQUARE,
            palette = AiIconPromptFormatter.PackPaletteStyle.COLORFUL,
            coveragePercent = 82,
            hasSamples = true,
        )
        val apps3 = listOf(
            AiIconPromptFormatter.BatchAppItem("com.one.app", "One", setOf(AppCategory.CHAT)),
            AiIconPromptFormatter.BatchAppItem("com.two.app", "Two"),
            AiIconPromptFormatter.BatchAppItem("com.three.app", "Three"),
        )
        val partial = AiIconPromptFormatter.buildBatchPrompt(apps3, 2, 2, "Enix", style, hasReferenceImage = true)
        assertTrue(partial.contains("2×2 grid"))
        assertTrue(partial.contains("1. Row 1, col 1 (top-left): One (com.one.app)"))
        assertTrue(partial.contains("3. Row 2, col 1 (bottom-left): Three (com.three.app)"))
        assertTrue(partial.contains("Leave the remaining 1 trailing cell completely blank"))
        assertTrue(partial.contains("1024×1024 square PNG"))
        assertTrue(partial.contains("NO grid lines"))

        val apps9 = (1..9).map { AiIconPromptFormatter.BatchAppItem("com.app$it", "App $it") }
        val full3x3 = AiIconPromptFormatter.buildBatchPrompt(apps9, 3, 3, null, style, hasReferenceImage = false)
        assertTrue(full3x3.contains("3×3 grid"))
        assertTrue(full3x3.contains("5. Row 2, col 2 (center): App 5 (com.app5)"))
        assertTrue(full3x3.contains("1536×1536 square PNG"))
        assertFalse(full3x3.contains("trailing cell"))
        assertFalse(full3x3.contains("Attached reference sheet:"))
    }

    @Test fun computesAutoMatchOptionsAndMixedSampleMajority() {
        val transparentSource = IconImageProcessor.SourceAnalysis(hasTransparency = true, hasUniformBackground = false, cornerColor = 0)
        val uniformSource = IconImageProcessor.SourceAnalysis(hasTransparency = false, hasUniformBackground = true, cornerColor = 0xFFFFFFFF.toInt())
        val photoSource = IconImageProcessor.SourceAnalysis(hasTransparency = false, hasUniformBackground = false, cornerColor = 0xFF334455.toInt())

        val circleStyle = AiIconPromptFormatter.PackStyleProfile(
            background = AiIconPromptFormatter.PackBackgroundStyle.SHAPED_CIRCLE,
            palette = AiIconPromptFormatter.PackPaletteStyle.COLORFUL,
            coveragePercent = 86,
            hasSamples = true,
            opticalFillPercent = 76,
        )
        assertEquals(
            IconImageProcessor.Options(IconImageProcessor.IconShape.ORIGINAL, IconImageProcessor.FitMode.FIT, 86, removeBackground = false, trimTransparent = true),
            AiIconPromptFormatter.autoMatchOptions(transparentSource, circleStyle),
        )
        assertEquals(
            IconImageProcessor.Options(IconImageProcessor.IconShape.ORIGINAL, IconImageProcessor.FitMode.FIT, 86, removeBackground = true, trimTransparent = true),
            AiIconPromptFormatter.autoMatchOptions(uniformSource, circleStyle),
        )
        assertEquals(
            IconImageProcessor.Options(IconImageProcessor.IconShape.CIRCLE, IconImageProcessor.FitMode.FILL, 86, removeBackground = false, trimTransparent = false),
            AiIconPromptFormatter.autoMatchOptions(photoSource, circleStyle),
        )

        val roundedStyle = circleStyle.copy(background = AiIconPromptFormatter.PackBackgroundStyle.SHAPED_ROUNDED_SQUARE, coveragePercent = 88)
        assertEquals(IconImageProcessor.IconShape.ROUNDED, AiIconPromptFormatter.autoMatchOptions(photoSource, roundedStyle).shape)
        assertEquals(88, AiIconPromptFormatter.autoMatchOptions(photoSource, roundedStyle).scalePercent)

        val fullBleedStyle = circleStyle.copy(background = AiIconPromptFormatter.PackBackgroundStyle.FULL_BLEED, coveragePercent = 98)
        val fullFromUniform = AiIconPromptFormatter.autoMatchOptions(uniformSource, fullBleedStyle)
        assertEquals(IconImageProcessor.FitMode.FILL, fullFromUniform.fit)
        assertEquals(100, fullFromUniform.scalePercent)
        assertFalse(fullFromUniform.removeBackground)

        val emptyStyle = AiIconPromptFormatter.analyzeStyle(emptyList())
        assertEquals(100, AiIconPromptFormatter.autoMatchOptions(transparentSource, emptyStyle).scalePercent)
        assertFalse(AiIconPromptFormatter.autoMatchOptions(transparentSource, emptyStyle).trimTransparent)

        // Mixed samples: 3 circles + 1 square => majority circle.
        val circle = makeBitmap(64) { x, y -> if (hypot(x - 31.5, y - 31.5) <= 26.0) 0xFF2196F3.toInt() else 0 }
        val square = makeBitmap(64) { _, _ -> 0xFF4CAF50.toInt() }
        val mixed = AiIconPromptFormatter.analyzeStyle(listOf(circle, circle, circle, square))
        assertEquals(AiIconPromptFormatter.PackBackgroundStyle.SHAPED_CIRCLE, mixed.background)
        assertTrue(mixed.opticalFillPercent in 50..90)
    }
}
