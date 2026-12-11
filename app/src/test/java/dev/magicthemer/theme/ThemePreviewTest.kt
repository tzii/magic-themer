package dev.magicthemer.theme

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePreviewTest {
    /** HONOR's grids show a centre crop about 1.5:1, observed at y ≈ 400–880 of 1280. */
    private val cropTop = 400
    private val cropBottom = 880

    private fun insideCrop(slot: ThemePreview.Slot) =
        slot.centerY - ThemePreview.ICON_SIZE / 2 >= cropTop && slot.centerY + ThemePreview.ICON_SIZE / 2 <= cropBottom

    private fun insideCanvas(slot: ThemePreview.Slot) =
        slot.centerX - ThemePreview.ICON_SIZE / 2 >= 0 && slot.centerX + ThemePreview.ICON_SIZE / 2 <= ThemePreview.WIDTH &&
            slot.centerY - ThemePreview.ICON_SIZE / 2 >= 0 && slot.centerY + ThemePreview.ICON_SIZE / 2 <= ThemePreview.HEIGHT

    @Test fun firstSixIconsFillTheGridCropAndTheRestSitOutsideIt() {
        val slots = ThemePreview.layout(12)
        assertEquals(12, slots.size)
        assertTrue(slots.take(6).all(::insideCrop))
        // Outer rows stay clear of the crop instead of showing cut-off slivers in the grid.
        assertTrue(slots.drop(6).all { it.centerY + ThemePreview.ICON_SIZE / 2 <= cropTop || it.centerY - ThemePreview.ICON_SIZE / 2 >= cropBottom })
        assertTrue(slots.all(::insideCanvas))
        assertEquals(12, slots.toSet().size)
        assertTrue(ThemePreview.TITLE_BASELINE < slots.minOf { it.centerY } - ThemePreview.ICON_SIZE / 2)
    }

    @Test fun smallSelectionsStayCentredInTheCrop() {
        assertEquals(emptyList<ThemePreview.Slot>(), ThemePreview.layout(0))
        assertEquals(listOf(ThemePreview.Slot(360, 640)), ThemePreview.layout(1))
        (1..6).forEach { count ->
            val slots = ThemePreview.layout(count)
            assertEquals(count, slots.size)
            assertTrue("count $count", slots.all(::insideCrop))
            // Every row is horizontally centred.
            slots.groupBy { it.centerY }.values.forEach { row -> assertEquals(720, row.minOf { it.centerX } + row.maxOf { it.centerX }, 2) }
        }
        assertEquals(12, ThemePreview.layout(40).size)
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("expected $expected ± $tolerance but was $actual", kotlin.math.abs(expected - actual) <= tolerance)

    @Test fun edgeLuminanceReadsTheSilhouetteNotTheInterior() {
        // A white disc-like square with a black interior: only the white border touches transparency.
        val size = 9
        val pixels = IntArray(size * size) { index ->
            val x = index % size; val y = index / size
            when {
                x == 0 || y == 0 || x == size - 1 || y == size - 1 -> 0
                x == 1 || y == 1 || x == size - 2 || y == size - 2 -> 0xffffffff.toInt()
                else -> 0xff000000.toInt()
            }
        }
        assertEquals(1.0, ThemePreview.edgeLuminance(pixels, size, size)!!, 1e-6)
        assertNull(ThemePreview.edgeLuminance(IntArray(4), 2, 2))
        // A full-bleed square uses its outer frame.
        assertEquals(0.0, ThemePreview.edgeLuminance(IntArray(4) { 0xff000000.toInt() }, 2, 2)!!, 1e-6)
    }

    @Test fun darkBackgroundUnlessItWouldHideMoreIcons() {
        val white = 1.0; val black = 0.0; val colourful = 0.3; val navy = 0.02
        assertEquals(ThemePreview.Tone.DARK, ThemePreview.chooseTone(emptyList()))
        assertEquals(ThemePreview.Tone.DARK, ThemePreview.chooseTone(List(12) { white }))
        assertEquals(ThemePreview.Tone.DARK, ThemePreview.chooseTone(List(12) { colourful }))
        assertEquals(ThemePreview.Tone.LIGHT, ThemePreview.chooseTone(List(12) { black }))
        assertEquals(ThemePreview.Tone.LIGHT, ThemePreview.chooseTone(List(8) { navy } + List(4) { colourful }))
        assertEquals(ThemePreview.Tone.DARK, ThemePreview.chooseTone(List(6) { navy } + List(6) { white }))
    }

    @Test fun picksFamiliarAppsOncePerRoleThenInstalledApps() {
        val available = listOf("com.zz.obscure", "com.aa.first", "com.android.contacts", "com.hihonor.contacts", "com.android.settings",
            "com.hihonor.camera", "com.whatsapp", "com.example.installed")
        val installed = listOf("com.example.installed", "com.android.contacts", "com.android.settings", "com.whatsapp", "com.not.in.theme")
        val picked = ThemePreview.pickPackages(available, installed, count = 6)
        // The installed dialer wins its role; the HONOR alias for the same role is skipped.
        assertEquals(listOf("com.android.contacts", "com.hihonor.camera", "com.android.settings", "com.whatsapp", "com.example.installed", "com.aa.first"), picked)
        assertFalse("com.hihonor.contacts" in picked)
    }

    @Test fun skipsRepeatedArtwork() {
        val art = mapOf("a.one" to "phone", "a.two" to "phone", "a.three" to "mail")
        assertEquals(listOf("a.one", "a.three"), ThemePreview.pickPackages(art.keys, emptyList(), art::get))
    }

    @Test fun markerFollowsTheJfifHeaderAndRoundTrips() {
        val app0 = byteArrayOf(0xff.toByte(), 0xe0.toByte(), 0, 4, 1, 2)
        val body = byteArrayOf(0xff.toByte(), 0xdb.toByte(), 0, 3, 5, 0xff.toByte(), 0xda.toByte(), 0, 2, 9, 0xff.toByte(), 0xd9.toByte())
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte()) + app0 + body
        val marked = ThemePreview.withMarker(jpeg)
        // SOI, then the untouched APP0, then the comment, then everything else.
        assertArrayEquals(byteArrayOf(0xff.toByte(), 0xd8.toByte()) + app0, marked.copyOf(2 + app0.size))
        assertArrayEquals(byteArrayOf(0xff.toByte(), 0xfe.toByte()), marked.copyOfRange(2 + app0.size, 4 + app0.size))
        assertArrayEquals(body, marked.copyOfRange(marked.size - body.size, marked.size))
        assertTrue(ThemePreview.hasMarker(marked))
        assertEquals(ThemePreview.MARKER, ThemePreview.generatedMarker(marked))
        assertFalse(ThemePreview.hasMarker(jpeg))
        assertFalse(ThemePreview.hasMarker(null))
        // A truncated or oversized comment is not a marker.
        assertFalse(ThemePreview.hasMarker(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xfe.toByte(), 0x7f, 0x7f, 65)))
    }

    @Test fun markerFollowsEveryLeadingAppSegmentLikeAndroidsIccProfile() {
        val app0 = byteArrayOf(0xff.toByte(), 0xe0.toByte(), 0, 4, 1, 2)
        val app2 = byteArrayOf(0xff.toByte(), 0xe2.toByte(), 0, 6, 7, 7, 7, 7)
        val body = byteArrayOf(0xff.toByte(), 0xda.toByte(), 0, 2, 0xff.toByte(), 0xd9.toByte())
        val header = byteArrayOf(0xff.toByte(), 0xd8.toByte()) + app0 + app2
        val marked = ThemePreview.withMarker(header + body)
        assertArrayEquals(header, marked.copyOf(header.size))
        assertArrayEquals(byteArrayOf(0xff.toByte(), 0xfe.toByte()), marked.copyOfRange(header.size, header.size + 2))
        assertTrue(ThemePreview.hasMarker(marked))
        // Truncated inside the comment: no marker, no exception.
        assertNull(ThemePreview.generatedMarker(marked.copyOf(header.size + 8)))
        assertNull(ThemePreview.generatedMarker(header))
    }

    @Test fun olderTaggedPreviewsAreGeneratedButNotCurrent() {
        val text = "Magic Themer preview 1".toByteArray()
        val comment = byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0, (text.size + 2).toByte()) + text
        val older = byteArrayOf(0xff.toByte(), 0xd8.toByte()) + comment + byteArrayOf(0xff.toByte(), 0xda.toByte(), 0, 2)
        assertEquals("Magic Themer preview 1", ThemePreview.generatedMarker(older))
        assertFalse(ThemePreview.hasMarker(older))
        val foreign = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xfe.toByte(), 0, 5, 65, 66, 67, 0xff.toByte(), 0xda.toByte(), 0, 2)
        assertNull(ThemePreview.generatedMarker(foreign))
    }

    @Test fun recognisesOnlyTheLegacyPaleBackground() {
        val legacy = 0xffeff4f0.toInt()
        assertTrue(ThemePreview.isLegacyBackground(listOf(legacy, 0xffedf2ee.toInt())))
        assertFalse(ThemePreview.isLegacyBackground(listOf(legacy, 0xffffffff.toInt())))
        assertFalse(ThemePreview.isLegacyBackground(listOf(0xff202020.toInt())))
        assertFalse(ThemePreview.isLegacyBackground(emptyList()))
    }
}
