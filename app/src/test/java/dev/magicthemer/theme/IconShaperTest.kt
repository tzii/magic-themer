package dev.magicthemer.theme

import dev.magicthemer.theme.IconShapeStyle.Shape
import kotlin.math.hypot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class IconShaperTest {
    private val size = 192
    private val blue = 0xFF2060E0.toInt()
    private val red = 0xFFE03020.toInt()

    private fun draw(color: (Float, Float) -> Int) = IntArray(size * size) { color(it % size + 0.5f - size / 2f, it / size + 0.5f - size / 2f) }
    private fun circle(radius: Float, color: Int = blue) = draw { x, y -> if (hypot(x, y) <= radius) color else 0 }
    private fun square(half: Float, color: Int = blue) = draw { x, y -> if (maxOf(kotlin.math.abs(x), kotlin.math.abs(y)) <= half) color else 0 }
    private fun alpha(pixels: IntArray, x: Int, y: Int) = pixels[y * size + x] ushr 24
    private fun style(shape: Shape, roundness: Int = 24) = IconShapeStyle(shape, roundness)

    @Test fun clipKeepsOnlyWhatTheMaskCovers() {
        val icon = intArrayOf(0xFF112233.toInt(), 0xFF112233.toInt(), 0x80112233.toInt())
        val mask = intArrayOf(0xFF000000.toInt(), 0, 0xFF000000.toInt())
        assertArrayEquals(intArrayOf(icon[0], 0, icon[2]), IconShaper.clip(icon, mask))
    }

    @Test fun packDefaultLeavesPixelsAlone() {
        val icon = circle(60f)
        assertSame(icon, IconShaper.shape(icon, size, IconShapeStyle()))
    }

    @Test fun roundnessGoesFromSquareToCircle() {
        val full = square(96f)
        val sharp = IconShaper.cut(full, size, style(Shape.ROUNDED, 0))
        assertTrue(sharp.all { it == blue })
        val opaque = listOf(0, 12, 24, 36, 50).map { roundness -> IconShaper.cut(full, size, style(Shape.ROUNDED, roundness)).sumOf { it ushr 24 } }
        assertEquals(opaque.sortedDescending(), opaque)
        assertEquals(opaque.size, opaque.toSet().size)
        assertArrayEquals(IconShaper.cut(full, size, style(Shape.CIRCLE)), IconShaper.cut(full, size, style(Shape.ROUNDED, 50)))
    }

    @Test fun everyShapeReachesTheEdgesAndClipsTheTopLeftCorner() {
        for (shape in listOf(Shape.SQUIRCLE, Shape.ROUNDED, Shape.CIRCLE, Shape.TEARDROP)) {
            val icon = IconShaper.shape(circle(70f), size, style(shape))
            assertEquals("$shape corner", 0, alpha(icon, 0, 0))
            for ((x, y) in listOf(96 to 1, 1 to 96, 190 to 96, 96 to 190)) assertTrue("$shape edge", alpha(icon, x, y) > 200)
        }
        val drop = IconShaper.shape(square(96f), size, style(Shape.TEARDROP))
        assertEquals(255, alpha(drop, 180, 180))
        assertEquals(0, alpha(drop, 11, 180))
        assertEquals(0, alpha(drop, 180, 11))
    }

    @Test fun tilesContinueTheirOwnColourIntoTheCorners() {
        for (tile in listOf(circle(70f), square(60f))) {
            assertTrue(IconShaper.isTile(tile, size))
            assertTrue(IconShaper.fill(tile, size).all { it == blue })
        }
    }

    @Test fun tallTilesWidenInsteadOfGettingAFrame() {
        val tall = draw { x, y -> if (kotlin.math.abs(x) <= 60 && kotlin.math.abs(y) <= 84) (if (y < 0) blue else red) else 0 }
        val filled = IconShaper.fill(tall, size)
        assertEquals(blue, filled[40 * size + 2])
        assertEquals(red, filled[150 * size + 189])
    }

    @Test fun thinArtworkAtTheRimLeavesNoStreakButWideStripesContinue() {
        fun tall(stripe: Float) = draw { x, y -> if (kotlin.math.abs(x) > 60 || kotlin.math.abs(y) > 84) 0 else if (kotlin.math.abs(y - 20) < stripe / 2) red else blue }
        val thin = IconShaper.fill(tall(6f), size)
        for (y in 0 until size) { assertEquals(blue, thin[y * size + 2]); assertEquals(blue, thin[y * size + 189]) }
        val wide = IconShaper.fill(tall(24f), size)
        val row = 96 + (20 * 192 / 168)
        assertEquals(red, wide[row * size + 2]); assertEquals(blue, wide[40 * size + 2])
    }

    @Test fun lettersTouchingTheRimAreNotDrawnOut() {
        // An upright stem at the left rim with a thin arm reaching inwards, like the "h" of a wide wordmark.
        val letter = draw { x, y ->
            when {
                kotlin.math.abs(x) > 60 || kotlin.math.abs(y) > 84 -> 0
                x < -52 && kotlin.math.abs(y) < 14 -> red
                x < -20 && kotlin.math.abs(y) < 2 -> red
                else -> blue
            }
        }
        val filled = IconShaper.fill(letter, size)
        for (y in 0 until size) assertEquals("row $y", blue, filled[y * size + 2])
        assertEquals(red, filled[96 * size + 40])
        // Colours that really meet at the rim keep meeting there, also along a diagonal.
        val split = draw { x, y -> if (kotlin.math.abs(x) > 60 || kotlin.math.abs(y) > 84) 0 else if (y > x + 40) red else blue }
        val halves = IconShaper.fill(split, size)
        assertEquals(blue, halves[60 * size + 2]); assertEquals(red, halves[85 * size + 2])
    }

    @Test fun cutOffCornersTakeTheTilesColour() {
        val page = draw { x, y -> if (kotlin.math.abs(x) > 60 || kotlin.math.abs(y) > 84 || x + y > 124) 0 else blue }
        assertTrue(IconShaper.isTile(page, size))
        assertTrue(IconShaper.fill(page, size).all { it == blue })
    }

    @Test fun rimOutlinesAndShadowsDoNotLeaveASecondEdge() {
        val outlined = draw { x, y ->
            val distance = hypot(x, y)
            when { distance <= 68 -> blue; distance <= 70 -> 0xFFFFFFFF.toInt(); distance <= 78 -> 0x40000000; else -> 0 }
        }
        assertTrue(IconShaper.fill(outlined, size).all { it == blue })
    }

    @Test fun glyphsKeepTheirOutlineOnAContrastingTile() {
        fun cross(color: Int) = draw { x, y -> if (minOf(kotlin.math.abs(x), kotlin.math.abs(y)) < 14 && maxOf(kotlin.math.abs(x), kotlin.math.abs(y)) < 80) color else 0 }
        val coloured = cross(red)
        assertFalse(IconShaper.isTile(coloured, size))
        val onLight = IconShaper.fill(coloured, size)
        assertEquals(0xFFFFFFFF.toInt(), onLight[0])
        assertEquals(red, onLight[96 * size + 96])
        val onDark = IconShaper.fill(cross(0xFFFFFFFF.toInt()), size)
        assertTrue((onDark[0] and 0xFF) < 64)
        assertEquals(0xFFFFFFFF.toInt(), onDark[96 * size + 96])
        assertTrue(onLight.all { it ushr 24 == 255 })
    }

    @Test fun shapingTwiceKeepsTheShape() {
        for (shape in listOf(Shape.SQUIRCLE, Shape.ROUNDED, Shape.CIRCLE)) {
            val once = IconShaper.shape(square(70f), size, style(shape))
            val twice = IconShaper.shape(once, size, style(shape))
            assertArrayEquals("$shape", once.map { it ushr 24 }.toIntArray(), twice.map { it ushr 24 }.toIntArray())
            assertTrue(twice.filter { it ushr 24 == 255 }.all { it == blue })
        }
    }

    @Test fun everyShapeCanBeChangedToAnyOther() {
        for (from in Shape.entries - Shape.PACK) for (to in Shape.entries - Shape.PACK) {
            val first = IconShaper.shape(square(70f), size, style(from))
            assertTrue("$from", IconShaper.isTile(first, size))
            assertTrue("$from to $to", IconShaper.fill(first, size, to).all { it == blue })
        }
    }

    @Test fun emptyArtworkStaysEmpty() {
        assertTrue(IconShaper.shape(IntArray(size * size), size, style(Shape.CIRCLE)).all { it == 0 })
    }

    @Test fun masksAreBlackAndScaleAroundTheCentre() {
        val mask = IconShaper.mask(size, style(Shape.CIRCLE))
        assertTrue(mask.all { it and 0xFFFFFF == 0 })
        assertEquals(255, alpha(mask, 96, 2)); assertEquals(0, alpha(mask, 2, 2))
        val small = IconShaper.mask(size, style(Shape.CIRCLE), 0.5f)
        assertEquals(0, alpha(small, 96, 40)); assertEquals(255, alpha(small, 96, 56))
    }

    @Test fun honorSliderStartsAtTheChosenRoundnessAndOnlyGrows() {
        for (roundness in 0..50) {
            val levels = IconShaper.honorLevels(roundness)
            assertEquals(listOf("round_2", "default", "round_3", "round_4"), levels.map { it.first })
            assertEquals(roundness, levels[1].second)
            assertEquals(levels.map { it.second }.sorted(), levels.map { it.second })
            assertEquals(50, levels.last().second)
            levels.forEach { (name, _) -> assertTrue(">$name<" in IconShaper.HONOR_LEVELS_CONFIG) }
        }
    }

    @Test fun stylesRoundTripAndRejectGarbage() {
        val style = IconShapeStyle(Shape.ROUNDED, 37, adjustable = true)
        assertEquals(style, IconShapeStyle.parse(style.serialize()))
        for (raw in listOf(null, "", "CIRCLE", "BLOB|10|0", "ROUNDED|99|0", "ROUNDED|x|0")) assertEquals(IconShapeStyle(), IconShapeStyle.parse(raw))
        assertFalse(IconShapeStyle(Shape.CIRCLE, adjustable = true).usesHonorSlider)
    }
}
