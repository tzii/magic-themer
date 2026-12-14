package dev.magicthemer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import dev.magicthemer.theme.ThemePreview
import java.io.ByteArrayOutputStream

/** Draws [ThemePreview]'s layout into the JPEG HONOR's Themes app shows for a theme. */
object ThemePreviewRenderer {
    /** Side of the icon bitmaps callers collect for [render]. */
    const val SOURCE_ICON_SIZE = 160
    private const val VEIL_ALPHA = 0x80 shl 24

    /**
     * With a [wallpaper], it fills the card under a veil in the chosen tone, so
     * the icons keep the contrast [ThemePreview.chooseTone] picked them for.
     */
    fun render(title: String, icons: List<Bitmap>, wallpaper: Bitmap? = null): ByteArray {
        val shown = icons.take(ThemePreview.MAX_ICONS)
        val tone = ThemePreview.chooseTone(shown.mapNotNull(::edgeLuminance))
        val (top, bottom) = if (tone == ThemePreview.Tone.DARK) ThemePreview.DARK_TOP to ThemePreview.DARK_BOTTOM
            else ThemePreview.LIGHT_TOP to ThemePreview.LIGHT_BOTTOM
        val bitmap = Bitmap.createBitmap(ThemePreview.WIDTH, ThemePreview.HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            if (wallpaper == null) canvas.drawPaint(Paint().apply {
                isDither = true
                shader = LinearGradient(0f, 0f, 0f, ThemePreview.HEIGHT.toFloat(), top, bottom, Shader.TileMode.CLAMP)
            }) else {
                val filled = WallpaperImage.centerCrop(wallpaper, ThemePreview.WIDTH, ThemePreview.HEIGHT)
                canvas.drawBitmap(filled, 0f, 0f, null)
                filled.recycle()
                canvas.drawPaint(Paint().apply {
                    isDither = true
                    shader = LinearGradient(0f, 0f, 0f, ThemePreview.HEIGHT.toFloat(),
                        (top and 0xFFFFFF) or VEIL_ALPHA, (bottom and 0xFFFFFF) or VEIL_ALPHA, Shader.TileMode.CLAMP)
                })
            }
            val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (tone == ThemePreview.Tone.DARK) 0xE6FFFFFF.toInt() else 0xDE1B1C1F.toInt()
                textSize = 40f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
            }
            val fitted = TextUtils.ellipsize(title.trim(), text, ThemePreview.WIDTH - 96f, TextUtils.TruncateAt.END).toString()
            canvas.drawText(fitted, ThemePreview.WIDTH / 2f, ThemePreview.TITLE_BASELINE.toFloat(), text)
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val half = ThemePreview.ICON_SIZE / 2
            ThemePreview.layout(shown.size).zip(shown).forEach { (slot, icon) ->
                canvas.drawBitmap(icon, null, Rect(slot.centerX - half, slot.centerY - half, slot.centerX + half, slot.centerY + half), iconPaint)
            }
            val jpeg = ByteArrayOutputStream().use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)) { "Could not encode the theme preview." }
                stream.toByteArray()
            }
            return ThemePreview.withMarker(jpeg)
        } finally { bitmap.recycle() }
    }

    /** True for the pale generated previews of earlier versions, which a refresh should replace. */
    fun isLegacyGenerated(jpeg: ByteArray?): Boolean {
        if (jpeg == null || ThemePreview.generatedMarker(jpeg) != null) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth != ThemePreview.WIDTH || bounds.outHeight != ThemePreview.HEIGHT) return false
        val small = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = 16 }) ?: return false
        return try {
            val w = small.width; val h = small.height
            // Older previews left the lower half empty below three icon rows.
            val samples = listOf(1 to h - 2, w / 2 to h - 2, w - 2 to h - 2, 1 to h * 3 / 4, w - 2 to h * 3 / 4, w / 2 to h * 3 / 4)
            ThemePreview.isLegacyBackground(samples.map { (x, y) -> small.getPixel(x, y) })
        } finally { small.recycle() }
    }

    private fun edgeLuminance(icon: Bitmap): Double? {
        val pixels = IntArray(icon.width * icon.height)
        icon.getPixels(pixels, 0, icon.width, 0, 0, icon.width, icon.height)
        return ThemePreview.edgeLuminance(pixels, icon.width, icon.height)
    }
}
