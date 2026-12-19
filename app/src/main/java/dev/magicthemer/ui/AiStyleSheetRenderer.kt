package dev.magicthemer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import dev.magicthemer.theme.ThemePreview
import java.io.ByteArrayOutputStream
import java.util.Locale

/** Renders a clean single-image reference sheet pairing an app's original icon with pack samples. */
object AiStyleSheetRenderer {
    fun render(
        appLabel: String,
        packageName: String,
        originalIcon: Bitmap?,
        packLabel: String?,
        sampleIcons: List<Bitmap>,
    ): Bitmap {
        val shownSamples = sampleIcons.take(9)
        val hasGrid = shownSamples.isNotEmpty()
        val width = if (hasGrid) 960 else 840
        val height = if (hasGrid) 1200 else 360

        val toneSamples = if (hasGrid) shownSamples.mapNotNull(::edgeLuminance) else listOfNotNull(originalIcon?.let(::edgeLuminance))
        val dark = ThemePreview.chooseTone(toneSamples) == ThemePreview.Tone.DARK
        val bgColor = if (dark) 0xFF1C1D21.toInt() else 0xFFF2F4F7.toInt()
        val cardColor = if (dark) 0xFF26282E.toInt() else 0xFFFFFFFF.toInt()
        val tileColor = if (dark) 0xFF33363E.toInt() else 0xFFE9ECEF.toInt()
        val primaryText = if (dark) 0xF2FFFFFF.toInt() else 0xDE1B1C1F.toInt()
        val mutedText = if (dark) 0xA8FFFFFF.toInt() else 0x991B1C1F.toInt()
        val accentText = if (dark) 0xB8C7D2FE.toInt() else 0xCC3B4A6B.toInt()

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(bgColor)

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardColor }
        val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tileColor }
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val outerPad = 40f
        val topCard = RectF(outerPad, outerPad, width - outerPad, if (hasGrid) 320f else height - outerPad)
        canvas.drawRoundRect(topCard, 32f, 32f, cardPaint)

        val eyebrowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentText
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
        }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryText
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
        }
        val packagePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedText
            textSize = 20f
        }

        val iconTileSize = 188f
        val tileLeft = topCard.left + 32f
        val tileTop = topCard.centerY() - iconTileSize / 2f
        val iconTile = RectF(tileLeft, tileTop, tileLeft + iconTileSize, tileTop + iconTileSize)
        canvas.drawRoundRect(iconTile, 28f, 28f, tilePaint)
        if (originalIcon != null && !originalIcon.isRecycled) {
            val inset = (iconTileSize - 160f) / 2f
            val dst = Rect(
                (iconTile.left + inset).toInt(),
                (iconTile.top + inset).toInt(),
                (iconTile.right - inset).toInt(),
                (iconTile.bottom - inset).toInt(),
            )
            canvas.drawBitmap(originalIcon, null, dst, iconPaint)
        }

        val textLeft = iconTile.right + 36f
        val textWidth = (topCard.right - 32f - textLeft).toInt().coerceAtLeast(100)
        canvas.drawText("APP TO REDESIGN", textLeft, topCard.top + 88f, eyebrowPaint)

        val labelText = appLabel.trim().ifEmpty { packageName }
        val labelLayout = StaticLayout.Builder.obtain(labelText, 0, labelText.length, titlePaint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()
        val labelY = topCard.top + 114f
        canvas.save()
        canvas.translate(textLeft, labelY)
        labelLayout.draw(canvas)
        canvas.restore()

        val fittedPkg = TextUtils.ellipsize(packageName, packagePaint, textWidth.toFloat(), TextUtils.TruncateAt.END).toString()
        canvas.drawText(fittedPkg, textLeft, labelY + labelLayout.height + 34f, packagePaint)

        if (hasGrid) {
            val bottomCard = RectF(outerPad, 356f, width - outerPad, height - outerPad)
            canvas.drawRoundRect(bottomCard, 32f, 32f, cardPaint)

            val refTitle = "STYLE REFERENCE — ${(packLabel?.trim()?.takeIf { it.isNotEmpty() } ?: "ICON PACK")}".uppercase(Locale.ROOT)
            val fittedHeader = TextUtils.ellipsize(refTitle, eyebrowPaint, bottomCard.width() - 64f, TextUtils.TruncateAt.END).toString()
            canvas.drawText(fittedHeader, bottomCard.left + 32f, bottomCard.top + 56f, eyebrowPaint)

            val gridTop = bottomCard.top + 96f
            val gridHeight = bottomCard.bottom - 36f - gridTop
            val gridWidth = bottomCard.width() - 72f
            val cols = 3
            val rows = 3
            val cellW = gridWidth / cols
            val cellH = gridHeight / rows
            val iconSize = 192
            val gridLeft = bottomCard.left + 36f

            shownSamples.forEachIndexed { index, sample ->
                if (sample.isRecycled) return@forEachIndexed
                val col = index % cols
                val row = index / cols
                val centerX = gridLeft + col * cellW + cellW / 2f
                val centerY = gridTop + row * cellH + cellH / 2f
                val half = iconSize / 2
                val dst = Rect(
                    (centerX - half).toInt(),
                    (centerY - half).toInt(),
                    (centerX + half).toInt(),
                    (centerY + half).toInt(),
                )
                canvas.drawBitmap(sample, null, dst, iconPaint)
            }
        }

        return bitmap
    }

    /** Renders a numbered [gridCols] × [gridRows] batch sheet pairing original app icons with pack samples. */
    fun renderBatch(
        apps: List<Pair<String, Bitmap?>>,
        packLabel: String?,
        sampleIcons: List<Bitmap>,
        gridCols: Int,
        gridRows: Int,
    ): Bitmap {
        val totalSlots = gridCols * gridRows
        val shownApps = apps.take(totalSlots)
        val shownSamples = sampleIcons.take(9)
        val hasGrid = shownSamples.isNotEmpty()
        val width = 960
        val height = if (hasGrid) 1440 else 760

        val toneSamples = if (hasGrid) shownSamples.mapNotNull(::edgeLuminance)
        else shownApps.mapNotNull { (_, bmp) -> bmp?.let(::edgeLuminance) }
        val dark = ThemePreview.chooseTone(toneSamples) == ThemePreview.Tone.DARK
        val bgColor = if (dark) 0xFF1C1D21.toInt() else 0xFFF2F4F7.toInt()
        val cardColor = if (dark) 0xFF26282E.toInt() else 0xFFFFFFFF.toInt()
        val slotColor = if (dark) 0xFF33363E.toInt() else 0xFFE9ECEF.toInt()
        val badgeColor = if (dark) 0xFF4F5D8C.toInt() else 0xFF3B4A6B.toInt()
        val primaryText = if (dark) 0xF2FFFFFF.toInt() else 0xDE1B1C1F.toInt()
        val accentText = if (dark) 0xB8C7D2FE.toInt() else 0xCC3B4A6B.toInt()

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(bgColor)

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardColor }
        val slotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = slotColor }
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = badgeColor }
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val eyebrowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentText
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
        }
        val badgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val cellLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryText
            textSize = if (gridCols >= 3) 20f else 24f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

        val outerPad = 40f
        val topCardBottom = if (hasGrid) 716f else height - outerPad
        val topCard = RectF(outerPad, outerPad, width - outerPad, topCardBottom)
        canvas.drawRoundRect(topCard, 32f, 32f, cardPaint)
        canvas.drawText(
            "APPS TO REDESIGN — ${gridCols}×${gridRows} GRID",
            topCard.left + 32f,
            topCard.top + 52f,
            eyebrowPaint,
        )

        val appGridTop = topCard.top + 78f
        val appGridLeft = topCard.left + 28f
        val appGridW = topCard.width() - 56f
        val appGridH = topCard.bottom - 28f - appGridTop
        val gap = 16f
        val cellW = (appGridW - gap * (gridCols - 1)) / gridCols
        val cellH = (appGridH - gap * (gridRows - 1)) / gridRows
        val iconBox = (minOf(cellW, cellH - 54f) * 0.72f).coerceAtLeast(48f)

        shownApps.forEachIndexed { index, (appLabel, appIcon) ->
            val col = index % gridCols
            val row = index / gridCols
            val left = appGridLeft + col * (cellW + gap)
            val top = appGridTop + row * (cellH + gap)
            val cellRect = RectF(left, top, left + cellW, top + cellH)
            canvas.drawRoundRect(cellRect, 20f, 20f, slotPaint)

            val badgeRadius = 18f
            val bx = cellRect.left + 26f
            val by = cellRect.top + 26f
            canvas.drawCircle(bx, by, badgeRadius, badgePaint)
            canvas.drawText("${index + 1}", bx, by + 7f, badgeTextPaint)

            if (appIcon != null && !appIcon.isRecycled) {
                val iconTop = cellRect.top + (cellH - 36f - iconBox) / 2f + 4f
                val iconLeft = cellRect.centerX() - iconBox / 2f
                canvas.drawBitmap(
                    appIcon,
                    null,
                    Rect(iconLeft.toInt(), iconTop.toInt(), (iconLeft + iconBox).toInt(), (iconTop + iconBox).toInt()),
                    iconPaint,
                )
            }
            val fittedLabel = TextUtils.ellipsize(appLabel.trim(), cellLabelPaint, cellW - 20f, TextUtils.TruncateAt.END).toString()
            canvas.drawText(fittedLabel, cellRect.centerX(), cellRect.bottom - 16f, cellLabelPaint)
        }

        if (hasGrid) {
            val bottomCard = RectF(outerPad, 748f, width - outerPad, height - outerPad)
            canvas.drawRoundRect(bottomCard, 32f, 32f, cardPaint)
            val refTitle = "STYLE REFERENCE — ${(packLabel?.trim()?.takeIf { it.isNotEmpty() } ?: "ICON PACK")}".uppercase(Locale.ROOT)
            val fittedHeader = TextUtils.ellipsize(refTitle, eyebrowPaint, bottomCard.width() - 64f, TextUtils.TruncateAt.END).toString()
            canvas.drawText(fittedHeader, bottomCard.left + 32f, bottomCard.top + 52f, eyebrowPaint)

            val gridTop = bottomCard.top + 82f
            val gridHeight = bottomCard.bottom - 32f - gridTop
            val gridWidth = bottomCard.width() - 72f
            val cols = 3
            val rows = 3
            val sCellW = gridWidth / cols
            val sCellH = gridHeight / rows
            val iconSize = 156
            val gridLeft = bottomCard.left + 36f
            shownSamples.forEachIndexed { index, sample ->
                if (sample.isRecycled) return@forEachIndexed
                val col = index % cols
                val row = index / cols
                val centerX = gridLeft + col * sCellW + sCellW / 2f
                val centerY = gridTop + row * sCellH + sCellH / 2f
                val half = iconSize / 2
                canvas.drawBitmap(
                    sample,
                    null,
                    Rect((centerX - half).toInt(), (centerY - half).toInt(), (centerX + half).toInt(), (centerY + half).toInt()),
                    iconPaint,
                )
            }
        }
        return bitmap
    }

    fun encodePng(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out ->
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Could not encode style reference sheet." }
        out.toByteArray()
    }

    private fun edgeLuminance(bitmap: Bitmap): Double? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return ThemePreview.edgeLuminance(pixels, bitmap.width, bitmap.height)
    }
}
