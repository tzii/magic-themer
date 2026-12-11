package dev.magicthemer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import dev.magicthemer.theme.ThemeArchive
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Decodes chosen wallpapers and encodes the JPEG a theme carries as `wallpaper/home_wallpaper_0.jpg`. */
object WallpaperImage {
    /** Covers the Magic V5's inner display (2156 × 2344) with room to spare, within the 4 MiB entry limit. */
    const val MAX_SIDE = 2560
    /** Sampled decoding keeps memory bounded, so this only rejects absurd or corrupt headers. */
    private const val MAX_SOURCE_PIXELS = 1_000_000_000L

    /** Decode an image so its longer side is at most [maxSide], upright per its EXIF orientation. */
    fun decode(open: () -> InputStream, maxSide: Int = MAX_SIDE): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong() * bounds.outHeight > MAX_SOURCE_PIXELS) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val decoded = open().use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val orientation = runCatching { open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        }
        val scale = (maxSide.toFloat() / maxOf(decoded.width, decoded.height)).coerceAtMost(1f)
        if (scale < 1f) matrix.postScale(scale, scale)
        if (matrix.isIdentity) return decoded
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also { if (it !== decoded) decoded.recycle() }
    }

    /** JPEG bytes no larger than a theme entry may be; lowers quality, then size, until it fits. */
    fun encode(bitmap: Bitmap): ByteArray {
        var image = bitmap
        try {
            while (true) {
                for (quality in intArrayOf(90, 82, 74, 66)) {
                    val bytes = ByteArrayOutputStream().use { out ->
                        check(image.compress(Bitmap.CompressFormat.JPEG, quality, out)) { "Could not encode the wallpaper." }
                        out.toByteArray()
                    }
                    if (bytes.size <= ThemeArchive.MAX_PREVIEW_BYTES) return bytes
                }
                check(maxOf(image.width, image.height) > 640) { "The wallpaper could not be made small enough." }
                val smaller = Bitmap.createScaledBitmap(image, image.width * 3 / 4, image.height * 3 / 4, true)
                if (image !== bitmap) image.recycle()
                image = smaller
            }
        } finally {
            if (image !== bitmap) image.recycle()
        }
    }

    /** Fill a [width] × [height] bitmap with the centre of [source], cropping its longer side. */
    fun centerCrop(source: Bitmap, width: Int, height: Int): Bitmap {
        val target = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val scale = maxOf(width.toFloat() / source.width, height.toFloat() / source.height)
        val cropWidth = (width / scale).toInt().coerceIn(1, source.width)
        val cropHeight = (height / scale).toInt().coerceIn(1, source.height)
        val left = (source.width - cropWidth) / 2
        val top = (source.height - cropHeight) / 2
        Canvas(target).drawBitmap(source, Rect(left, top, left + cropWidth, top + cropHeight), Rect(0, 0, width, height),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        return target
    }
}
