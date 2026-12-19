package dev.magicthemer.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import dev.magicthemer.theme.IconImageProcessor
import dev.magicthemer.theme.ThemeArchive
import dev.magicthemer.theme.ThemeDynamicAssets
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Android bitmap bridge around [IconImageProcessor] for custom app icon images. */
object CustomIconImage {
    const val PREVIEW_SOURCE_MAX_SIDE = 512
    const val BATCH_SOURCE_MAX_SIDE = 384
    const val BATCH_GRID_MAX_SIDE = 1536
    const val LIVE_PREVIEW_SIZE = 96
    const val EXPORT_ICON_SIZE = 192

    fun decodeSource(open: () -> InputStream, maxSide: Int = PREVIEW_SOURCE_MAX_SIDE): Bitmap? = WallpaperImage.decode(open, maxSide)

    /** Holds a decoded image's pixels once so live slider adjustments stay allocation-light. */
    class PreparedSource(
        val width: Int,
        val height: Int,
        val pixels: IntArray,
        val analysis: IconImageProcessor.SourceAnalysis,
    ) {
        private var cachedBgTolerance: Int = -1
        private var cachedBgRemoved: IntArray? = null

        @Synchronized
        private fun bgRemovedPixels(tolerance: Int): IntArray {
            val cached = cachedBgRemoved
            if (cached != null && cachedBgTolerance == tolerance) return cached
            return IconImageProcessor.removeBorderBackground(pixels, width, height, tolerance).also {
                cachedBgTolerance = tolerance
                cachedBgRemoved = it
            }
        }

        fun renderBitmap(targetSize: Int, options: IconImageProcessor.Options): Bitmap {
            val precomputed = if (options.removeBackground) bgRemovedPixels(options.bgTolerance) else null
            val out = IconImageProcessor.process(pixels, width, height, targetSize, options, precomputed)
            return Bitmap.createBitmap(out, targetSize, targetSize, Bitmap.Config.ARGB_8888)
        }

        fun renderPng(options: IconImageProcessor.Options): ByteArray? {
            val precomputed = if (options.removeBackground) bgRemovedPixels(options.bgTolerance) else null
            val out = IconImageProcessor.process(pixels, width, height, EXPORT_ICON_SIZE, options, precomputed)
            if (ThemeDynamicAssets.isBlank(out)) return null
            val bitmap = Bitmap.createBitmap(out, EXPORT_ICON_SIZE, EXPORT_ICON_SIZE, Bitmap.Config.ARGB_8888)
            return try {
                val bytes = ByteArrayOutputStream().use { stream ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) return null
                    stream.toByteArray()
                }
                bytes.takeIf { it.size <= ThemeArchive.MAX_ICON_BYTES }
            } finally {
                bitmap.recycle()
            }
        }

        fun sliceGrid(cols: Int, rows: Int, count: Int, autoAlignCells: Boolean = true): List<PreparedSource> =
            IconImageProcessor.sliceGrid(pixels, width, height, cols, rows, count, autoAlignCells).map { cell ->
                PreparedSource(cell.width, cell.height, cell.pixels, IconImageProcessor.analyze(cell.pixels, cell.width, cell.height))
            }

        companion object {
            fun fromBitmap(bitmap: Bitmap): PreparedSource {
                val w = bitmap.width
                val h = bitmap.height
                val pixels = IntArray(w * h)
                try {
                    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                } finally {
                    bitmap.recycle()
                }
                return PreparedSource(w, h, pixels, IconImageProcessor.analyze(pixels, w, h))
            }
        }
    }

    /** Light/dark-mode-aware rounded checkerboard backdrop so alpha transparency reads clearly. */
    fun checkerboardDrawable(context: Context, tileDp: Int = 8, cornerDp: Int = 18): Drawable {
        val density = context.resources.displayMetrics.density
        val tile = (tileDp * density).coerceAtLeast(4f)
        val radius = cornerDp * density
        val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val lightColor = if (dark) 0xFF34363B.toInt() else 0xFFFFFFFF.toInt()
        val shadeColor = if (dark) 0xFF26282C.toInt() else 0xFFE3E5E9.toInt()
        val lightPaint = Paint().apply { color = lightColor }
        val shadePaint = Paint().apply { color = shadeColor }
        val clipPath = Path()
        val rectF = RectF()
        return object : Drawable() {
            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                rectF.set(b)
                clipPath.reset()
                clipPath.addRoundRect(rectF, radius, radius, Path.Direction.CW)
                val saved = canvas.save()
                canvas.clipPath(clipPath)
                canvas.drawRect(b, lightPaint)
                var y = b.top.toFloat()
                var row = 0
                while (y < b.bottom) {
                    var x = b.left.toFloat()
                    var col = row % 2
                    while (x < b.right) {
                        if (col % 2 == 1) canvas.drawRect(x, y, x + tile, y + tile, shadePaint)
                        x += tile
                        col++
                    }
                    y += tile
                    row++
                }
                canvas.restoreToCount(saved)
            }

            override fun setAlpha(alpha: Int) {
                lightPaint.alpha = alpha
                shadePaint.alpha = alpha
            }

            override fun setColorFilter(colorFilter: ColorFilter?) {
                lightPaint.colorFilter = colorFilter
                shadePaint.colorFilter = colorFilter
            }

            @Suppress("OVERRIDE_DEPRECATION")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }
}
