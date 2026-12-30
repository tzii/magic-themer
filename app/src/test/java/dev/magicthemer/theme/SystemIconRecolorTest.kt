package dev.magicthemer.theme

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemIconRecolorTest {
    private val size = 96
    private val white = 0xFFFFFFFF.toInt()
    private val blue = 0xFF2F7BF6.toInt()
    private val black = 0xFF101010.toInt()

    /** A tile with a centred square glyph and transparent corners. */
    private fun icon(tile: Int, glyph: Int, half: Int = 16) = IntArray(size * size) { index ->
        val x = index % size; val y = index / size
        val corner = minOf(x, size - 1 - x) + minOf(y, size - 1 - y)
        when {
            corner < 12 -> 0
            maxOf(kotlin.math.abs(x - 48), kotlin.math.abs(y - 48)) < half -> glyph
            else -> tile
        }
    }
    private fun luminance(color: Int) = (299 * (color shr 16 and 0xFF) + 587 * (color shr 8 and 0xFF) + 114 * (color and 0xFF)) / 1000
    private fun tileOf(pixels: IntArray) = luminance(pixels[48 * size + 8])
    private fun glyphOf(pixels: IntArray) = pixels[48 * size + 48]

    @Test fun whiteTilesTurnDarkAndKeepColouredGlyphs() {
        val dark = SystemIconRecolor.recolor(icon(white, blue), size, dark = true)
        assertTrue(tileOf(dark) < 60)
        assertEquals(blue, glyphOf(dark))
    }

    @Test fun blackStrokesTurnLightOnADarkTile() {
        assertTrue(luminance(glyphOf(SystemIconRecolor.recolor(icon(white, black, half = 8), size, dark = true))) > 200)
    }

    @Test fun largeBlackDrawingsAreNotInverted() {
        assertTrue(luminance(glyphOf(SystemIconRecolor.recolor(icon(white, black, half = 30), size, dark = true))) < 40)
    }

    @Test fun whiteGlyphsOnAColourTakeThatColour() {
        for (dark in listOf(true, false)) {
            val result = SystemIconRecolor.recolor(icon(blue, white), size, dark)
            assertEquals(dark, tileOf(result) < 60)
            assertTrue(IconImageProcessor.rgbDistance(blue, glyphOf(result)) <= 6)
        }
    }

    @Test fun iconsAlreadyInThatStyleAreUntouched() {
        val light = icon(white, blue); val dark = icon(black, blue)
        assertArrayEquals(light, SystemIconRecolor.recolor(light, size, dark = false))
        assertArrayEquals(dark, SystemIconRecolor.recolor(dark, size, dark = true))
        assertTrue(tileOf(SystemIconRecolor.recolor(dark, size, dark = false)) > 230)
    }

    @Test fun iconsWithoutATileGetOneInTheSameStyle() {
        fun cross(color: Int) = IntArray(size * size) { index ->
            val x = kotlin.math.abs(index % size - 48); val y = kotlin.math.abs(index / size - 48)
            if (minOf(x, y) < 8 && maxOf(x, y) < 40) color else 0
        }
        for (color in listOf(blue, white, black)) for (dark in listOf(true, false)) {
            val result = SystemIconRecolor.recolor(cross(color), size, dark)
            assertTrue(IconShaper.isTile(result, size))
            assertEquals(dark, tileOf(result) < 60)
            assertTrue("$color on dark=$dark", kotlin.math.abs(luminance(glyphOf(result)) - tileOf(result)) > 60)
            // A shape applied afterwards continues that tile instead of adding another.
            val shaped = IconShaper.shape(result, size, IconShapeStyle(IconShapeStyle.Shape.CIRCLE))
            assertEquals(dark, luminance(shaped[48 * size + 2]) < 60)
        }
    }

    @Test fun transparencyIsPreserved() {
        val source = icon(blue, white)
        val result = SystemIconRecolor.recolor(source, size, dark = true)
        assertArrayEquals(source.map { it ushr 24 }.toIntArray(), result.map { it ushr 24 }.toIntArray())
        assertTrue(SystemIconRecolor.recolor(IntArray(size * size), size, dark = true).all { it == 0 })
    }

    @Test fun coversOnlyPreinstalledHonorAndAndroidApps() {
        assertTrue(SystemIconStyle.covers("com.hihonor.camera", systemApp = true))
        assertTrue(SystemIconStyle.covers("com.android.settings", systemApp = true))
        assertFalse(SystemIconStyle.covers("com.hihonor.camera", systemApp = false))
        assertFalse(SystemIconStyle.covers("com.android.chrome", systemApp = true))
        assertFalse(SystemIconStyle.covers("com.google.android.gm", systemApp = true))
        assertEquals(SystemIconStyle.PACK, SystemIconStyle.parse("nope"))
        assertEquals(SystemIconStyle.DARK, SystemIconStyle.parse("DARK"))
    }
}
