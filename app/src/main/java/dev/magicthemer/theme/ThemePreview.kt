package dev.magicthemer.theme

import java.nio.charset.StandardCharsets
import kotlin.math.ceil
import kotlin.math.pow

/**
 * Layout, background and app choice for generated `preview_icons_0.jpg` images.
 *
 * HONOR's Themes app shows a 720×1280 preview in full on a theme's page, but its
 * Downloads and Icons grids show only a centre crop about 1.5 times wider than
 * tall (y ≈ 400–880). Like the built-in icon themes, the two middle rows of
 * three large icons fill that crop; further rows and the title sit outside it.
 */
object ThemePreview {
    const val WIDTH = 720
    const val HEIGHT = 1280
    const val MAX_ICONS = 12
    const val ICON_SIZE = 150
    private const val COLUMN_PITCH = 222
    private const val ROW_PITCH = 196
    /** Outer rows sit fully outside the crop, with a small margin for other card shapes. */
    private const val OUTER_ROW_OFFSET = 324
    private const val CENTER_Y = HEIGHT / 2

    /** Written as a JPEG comment so later edits can tell this app's previews from an author's. */
    const val MARKER = "Magic Themer preview 2"

    /** The background colors used by the legacy (0.3–0.8 rc) generated previews. */
    private const val LEGACY_RED = 239
    private const val LEGACY_GREEN = 244
    private const val LEGACY_BLUE = 240

    enum class Tone { DARK, LIGHT }

    data class Slot(val centerX: Int, val centerY: Int)

    /**
     * Icon centers for [count] icons, most prominent first: the two rows inside
     * the grid crop fill before the rows above and below them.
     */
    fun layout(count: Int): List<Slot> {
        val n = count.coerceIn(0, MAX_ICONS)
        if (n == 0) return emptyList()
        fun row(y: Int, size: Int) = (0 until size).map { index -> Slot((WIDTH / 2 + (index - (size - 1) / 2.0) * COLUMN_PITCH).toInt(), y) }
        return when {
            n <= 3 -> row(CENTER_Y, n)
            n <= 6 -> row(CENTER_Y - ROW_PITCH / 2, ceil(n / 2.0).toInt()).let { top -> top + row(CENTER_Y + ROW_PITCH / 2, n - top.size) }
            else -> {
                val outer = n - 6
                val above = ceil(outer / 2.0).toInt()
                row(CENTER_Y - ROW_PITCH / 2, 3) + row(CENTER_Y + ROW_PITCH / 2, 3) +
                    row(CENTER_Y - OUTER_ROW_OFFSET, above) + row(CENTER_Y + OUTER_ROW_OFFSET, outer - above)
            }
        }
    }

    /** Baseline of the title: above the top icon row and outside the grid crop. */
    const val TITLE_BASELINE = 190

    /**
     * Relative luminance of the icon pixels that touch transparency (its
     * silhouette edge), which is what borders the preview background. Icons
     * without transparency use their outer frame. Null for an empty icon.
     */
    fun edgeLuminance(pixels: IntArray, width: Int, height: Int): Double? {
        require(width > 0 && height > 0 && pixels.size >= width * height) { "Invalid icon pixels." }
        fun opaque(x: Int, y: Int) = x in 0 until width && y in 0 until height && (pixels[y * width + x] ushr 24) >= 128
        var total = 0.0
        var weight = 0.0
        for (y in 0 until height) for (x in 0 until width) {
            if (!opaque(x, y)) continue
            if (opaque(x - 1, y) && opaque(x + 1, y) && opaque(x, y - 1) && opaque(x, y + 1)) continue
            val color = pixels[y * width + x]
            val alpha = (color ushr 24) / 255.0
            total += luminance(color) * alpha
            weight += alpha
        }
        return if (weight > 0) total / weight else null
    }

    /**
     * Dark like HONOR's own icon previews, unless that would hide more icons
     * than a light background would (black line icons, dark tiles).
     */
    fun chooseTone(edgeLuminances: List<Double>): Tone {
        // Each gradient's end closest to mid-grey is the worst case for contrast.
        val dark = luminance(DARK_TOP)
        val light = luminance(LIGHT_BOTTOM)
        val hiddenOnDark = edgeLuminances.count { contrast(it, dark) < MIN_CONTRAST }
        val hiddenOnLight = edgeLuminances.count { contrast(it, light) < MIN_CONTRAST }
        return if (hiddenOnLight < hiddenOnDark) Tone.LIGHT else Tone.DARK
    }

    /** True when sampled preview corners match the pale background of older generated previews. */
    fun isLegacyBackground(colors: List<Int>): Boolean = colors.isNotEmpty() && colors.all { color ->
        kotlin.math.abs((color shr 16 and 0xff) - LEGACY_RED) <= 6 &&
            kotlin.math.abs((color shr 8 and 0xff) - LEGACY_GREEN) <= 6 &&
            kotlin.math.abs((color and 0xff) - LEGACY_BLUE) <= 6
    }

    /** Recognizable apps first, one per role, like the phone, camera and gallery in HONOR's previews. */
    fun pickPackages(
        available: Collection<String>,
        installed: Collection<String>,
        artwork: (String) -> String? = { null },
        count: Int = MAX_ICONS,
    ): List<String> {
        val availableSet = available.toHashSet()
        val installedSet = installed.toHashSet()
        val picked = linkedSetOf<String>()
        val usedArtwork = hashSetOf<String>()
        fun take(pkg: String): Boolean {
            if (picked.size >= count || pkg !in availableSet || pkg in picked) return false
            val art = artwork(pkg)
            if (art != null && !usedArtwork.add(art)) return false
            picked += pkg
            return true
        }
        PREFERRED_ROLES.forEach { role ->
            (role.filter { it in installedSet } + role.filterNot { it in installedSet }).firstOrNull(::take)
        }
        installed.forEach(::take)
        available.sorted().forEach(::take)
        return picked.toList()
    }

    /**
     * Adds [MARKER] as a JPEG comment after the leading APPn segments, so the
     * JFIF/EXIF header still directly follows SOI as strict decoders expect.
     */
    fun withMarker(jpeg: ByteArray): ByteArray {
        require(jpeg.size >= 4 && jpeg[0] == 0xff.toByte() && jpeg[1] == 0xd8.toByte()) { "Preview is not a JPEG." }
        var offset = 2
        while (offset + 4 <= jpeg.size && jpeg[offset] == 0xff.toByte() && (jpeg[offset + 1].toInt() and 0xff) in 0xe0..0xef) {
            val length = segmentLength(jpeg, offset)
            if (length < 2 || offset + 2 + length > jpeg.size) break
            offset += 2 + length
        }
        val text = MARKER.toByteArray(StandardCharsets.US_ASCII)
        val length = text.size + 2
        val comment = byteArrayOf(0xff.toByte(), 0xfe.toByte(), (length shr 8).toByte(), length.toByte()) + text
        return jpeg.copyOfRange(0, offset) + comment + jpeg.copyOfRange(offset, jpeg.size)
    }

    /** The comment of a preview this app generated in any version that tagged it, else null. */
    fun generatedMarker(jpeg: ByteArray?): String? {
        if (jpeg == null || jpeg.size < 4 || jpeg[0] != 0xff.toByte() || jpeg[1] != 0xd8.toByte()) return null
        var offset = 2
        // Only header segments are scanned; image data starts at SOS (FFDA).
        repeat(16) {
            if (offset + 4 > jpeg.size || jpeg[offset] != 0xff.toByte()) return null
            val type = jpeg[offset + 1].toInt() and 0xff
            if (type == 0xda || type == 0xd9) return null
            val length = segmentLength(jpeg, offset)
            if (length < 2 || offset + 2 + length > jpeg.size) return null
            if (type == 0xfe) {
                val text = String(jpeg, offset + 4, length - 2, StandardCharsets.US_ASCII)
                if (text.startsWith(MARKER_PREFIX)) return text
            }
            offset += 2 + length
        }
        return null
    }

    /** True only for previews drawn by this version's layout. */
    fun hasMarker(jpeg: ByteArray?): Boolean = generatedMarker(jpeg) == MARKER

    private fun segmentLength(jpeg: ByteArray, offset: Int): Int =
        ((jpeg[offset + 2].toInt() and 0xff) shl 8) or (jpeg[offset + 3].toInt() and 0xff)

    private const val MARKER_PREFIX = "Magic Themer preview"

    const val DARK_TOP = 0xff1c1d21.toInt()
    const val DARK_BOTTOM = 0xff0a0a0c.toInt()
    const val LIGHT_TOP = 0xfff6f7f9.toInt()
    const val LIGHT_BOTTOM = 0xffe3e6eb.toInt()
    private const val MIN_CONTRAST = 1.9

    private fun contrast(a: Double, b: Double): Double = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)

    private fun luminance(color: Int): Double {
        fun channel(value: Int): Double = (value / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * channel(color shr 16 and 0xff) + 0.7152 * channel(color shr 8 and 0xff) + 0.0722 * channel(color and 0xff)
    }

    /** HONOR, Huawei and common Android packages for the apps shown in stock theme previews. */
    private val PREFERRED_ROLES = listOf(
        listOf("com.hihonor.contacts", "com.android.contacts", "com.google.android.dialer", "com.android.dialer"),
        listOf("com.android.mms", "com.hihonor.mms", "com.google.android.apps.messaging"),
        listOf("com.hihonor.camera", "com.huawei.camera", "com.android.camera", "com.android.camera2", "com.google.android.GoogleCamera"),
        listOf("com.hihonor.photos", "com.huawei.photos", "com.android.gallery3d", "com.google.android.apps.photos"),
        listOf("com.android.settings"),
        listOf("com.hihonor.android.totemweather", "com.huawei.android.totemweather", "com.google.android.apps.weather"),
        listOf("com.hihonor.deskclock", "com.android.deskclock", "com.google.android.deskclock"),
        listOf("com.hihonor.calendar", "com.android.calendar", "com.google.android.calendar"),
        listOf("com.android.chrome", "com.hihonor.browser", "com.huawei.browser", "org.mozilla.firefox"),
        listOf("com.google.android.gm", "com.hihonor.email", "com.android.email"),
        listOf("com.whatsapp", "org.telegram.messenger"),
        listOf("com.google.android.youtube"),
        listOf("com.spotify.music", "com.google.android.apps.youtube.music"),
        listOf("com.google.android.apps.maps"),
        listOf("com.android.vending", "com.hihonor.appmarket"),
        listOf("com.hihonor.filemanager", "com.google.android.apps.nbu.files", "com.android.documentsui"),
    )
}
