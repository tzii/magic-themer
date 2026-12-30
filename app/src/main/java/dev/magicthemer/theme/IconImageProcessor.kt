package dev.magicthemer.theme

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pure-Kotlin pixel processor for turning an arbitrary image into a crisp icon PNG. */
object IconImageProcessor {
    enum class IconShape { ORIGINAL, ROUNDED, CIRCLE }
    enum class FitMode { FIT, FILL }

    data class Options(
        val shape: IconShape = IconShape.ORIGINAL,
        val fit: FitMode = FitMode.FILL,
        val scalePercent: Int = 100,
        val removeBackground: Boolean = false,
        val bgTolerance: Int = 38,
        val trimTransparent: Boolean = false,
    ) {
        fun serialize(): String =
            "${shape.name}|${fit.name}|${scalePercent.coerceIn(60, 120)}|${if (removeBackground) 1 else 0}|${if (trimTransparent) 1 else 0}"

        companion object {
            fun parse(raw: String?): Options? {
                val parts = raw?.split('|') ?: return null
                if (parts.size != 4 && parts.size != 5) return null
                val shape = IconShape.entries.firstOrNull { it.name == parts[0] } ?: return null
                val fit = FitMode.entries.firstOrNull { it.name == parts[1] } ?: return null
                val scale = parts[2].toIntOrNull()?.takeIf { it in 60..120 } ?: return null
                val removeBg = when (parts[3]) {
                    "1" -> true
                    "0" -> false
                    else -> return null
                }
                val trim = if (parts.size == 5) {
                    when (parts[4]) {
                        "1" -> true
                        "0" -> false
                        else -> return null
                    }
                } else {
                    false
                }
                return Options(shape = shape, fit = fit, scalePercent = scale, removeBackground = removeBg, trimTransparent = trim)
            }
        }
    }

    data class GridCell(val width: Int, val height: Int, val pixels: IntArray)

    data class SourceAnalysis(
        val hasTransparency: Boolean,
        val hasUniformBackground: Boolean,
        val cornerColor: Int,
    )

    private const val SOFT_FEATHER_RANGE = 48

    fun analyze(pixels: IntArray, width: Int, height: Int): SourceAnalysis {
        require(width > 0 && height > 0 && pixels.size == width * height) { "Invalid image dimensions." }
        val border = collectBorderPixels(pixels, width, height)
        val transparentBorder = border.count { (it ushr 24) < 240 }
        val hasTransparency = border.isNotEmpty() && transparentBorder * 10 >= border.size
        val cornerColor = medianArgb(collectCornerSamples(pixels, width, height))
        val opaqueMatchingCorner = border.count { p ->
            (p ushr 24) >= 240 && rgbDistance(p, cornerColor) <= 45
        }
        val hasUniformBackground = !hasTransparency && border.isNotEmpty() && opaqueMatchingCorner * 4 >= border.size * 3
        return SourceAnalysis(hasTransparency, hasUniformBackground, cornerColor)
    }

    /**
     * Flood-fills connected border background pixels to transparent while preserving interior
     * shapes of the same color. Returns an unchanged copy if fewer than 2% of pixels stay opaque.
     */
    fun removeBorderBackground(pixels: IntArray, width: Int, height: Int, tolerance: Int = 38): IntArray {
        require(width > 0 && height > 0 && pixels.size == width * height) { "Invalid image dimensions." }
        val tol = tolerance.coerceIn(0, 255)
        val border = collectBorderPixels(pixels, width, height)
        val opaqueBorder = border.filter { (it ushr 24) >= 128 }
        if (opaqueBorder.isEmpty()) return pixels.copyOf()

        val refColor = findReferenceBackgroundColor(pixels, width, height, opaqueBorder)
        val total = width * height
        val removed = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0

        fun tryEnqueue(idx: Int) {
            if (removed[idx]) return
            val p = pixels[idx]
            val a = p ushr 24
            if (a < 16 || rgbDistance(p, refColor) <= tol) {
                removed[idx] = true
                queue[tail++] = idx
            }
        }

        for (x in 0 until width) {
            tryEnqueue(x)
            if (height > 1) tryEnqueue((height - 1) * width + x)
        }
        for (y in 1 until height - 1) {
            tryEnqueue(y * width)
            if (width > 1) tryEnqueue(y * width + (width - 1))
        }

        while (head < tail) {
            val idx = queue[head++]
            val x = idx % width
            val y = idx / width
            if (x > 0) tryEnqueue(idx - 1)
            if (x + 1 < width) tryEnqueue(idx + 1)
            if (y > 0) tryEnqueue(idx - width)
            if (y + 1 < height) tryEnqueue(idx + width)
        }

        var remainingOpaque = 0
        for (i in 0 until total) {
            if (!removed[i] && (pixels[i] ushr 24) >= 16) remainingOpaque++
        }
        // Guardrail: never blank out a solid-color square image, while allowing small line-art glyphs.
        if (remainingOpaque == 0 || remainingOpaque * 500 < total) return pixels.copyOf()

        val out = pixels.copyOf()
        for (i in 0 until total) {
            if (removed[i]) out[i] = 0
        }

        // Soft edge feathering for pixels within 2 px of removed background.
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                if (removed[idx]) continue
                val p = out[idx]
                val a = p ushr 24
                if (a == 0) continue
                val dist = rgbDistance(p, refColor)
                if (dist <= tol || dist > tol + SOFT_FEATHER_RANGE) continue
                if (nearRemoved(removed, width, height, x, y, radius = 2)) {
                    val factor = (dist - tol).toFloat() / SOFT_FEATHER_RANGE.toFloat()
                    val newA = (a * factor).roundToInt().coerceIn(0, 255)
                    out[idx] = (newA shl 24) or (p and 0x00FFFFFF)
                }
            }
        }
        return out
    }

    fun process(
        source: IntArray,
        srcW: Int,
        srcH: Int,
        targetSize: Int = 192,
        options: Options = Options(),
        precomputedBgRemoved: IntArray? = null,
    ): IntArray {
        require(srcW > 0 && srcH > 0 && source.size == srcW * srcH) { "Invalid source image dimensions." }
        require(targetSize in 32..1024) { "Target icon size must be between 32 and 1024 pixels." }

        val prepared = if (options.removeBackground) {
            if (precomputedBgRemoved != null && precomputedBgRemoved.size == source.size) precomputedBgRemoved
            else removeBorderBackground(source, srcW, srcH, options.bgTolerance)
        } else {
            source
        }

        // Effective source region: tight content box after background removal or when trimming transparency.
        var cropLeft = 0
        var cropTop = 0
        var cropRight = srcW
        var cropBottom = srcH
        if (options.removeBackground || options.trimTransparent) {
            var minX = srcW
            var minY = srcH
            var maxX = -1
            var maxY = -1
            for (y in 0 until srcH) {
                val row = y * srcW
                for (x in 0 until srcW) {
                    if ((prepared[row + x] ushr 24) >= 16) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (maxX >= minX && maxY >= minY) {
                val boxW = maxX - minX + 1
                val boxH = maxY - minY + 1
                val pad = if (options.trimTransparent) 0 else (max(boxW, boxH) * 0.06f).roundToInt()
                cropLeft = (minX - pad).coerceAtLeast(0)
                cropTop = (minY - pad).coerceAtLeast(0)
                cropRight = (maxX + 1 + pad).coerceAtMost(srcW)
                cropBottom = (maxY + 1 + pad).coerceAtMost(srcH)
            }
        }

        val scale = options.scalePercent.coerceIn(60, 120) / 100f
        var effW = (cropRight - cropLeft).toFloat()
        var effH = (cropBottom - cropTop).toFloat()
        var effLeft = cropLeft.toFloat()
        var effTop = cropTop.toFloat()

        val dstW: Float
        val dstH: Float
        if (options.fit == FitMode.FILL) {
            val side = min(effW, effH)
            effLeft += (effW - side) / 2f
            effTop += (effH - side) / 2f
            effW = side
            effH = side
            dstW = targetSize * scale
            dstH = targetSize * scale
        } else {
            val longest = max(effW, effH)
            val fitScale = (targetSize * scale) / longest
            dstW = effW * fitScale
            dstH = effH * fitScale
        }

        val dstLeft = (targetSize - dstW) / 2f
        val dstTop = (targetSize - dstH) / 2f
        val sampleScaleX = effW / dstW
        val sampleScaleY = effH / dstH
        val useBoxAverage = max(sampleScaleX, sampleScaleY) > 1.5f

        val out = IntArray(targetSize * targetSize)
        for (dy in 0 until targetSize) {
            val relY = dy + 0.5f - dstTop
            if (relY < 0f || relY >= dstH) continue
            val sy0 = effTop + (dy - dstTop) * sampleScaleY
            val sy1 = effTop + (dy + 1f - dstTop) * sampleScaleY
            val syCenter = effTop + relY * sampleScaleY
            val rowOffset = dy * targetSize
            for (dx in 0 until targetSize) {
                val relX = dx + 0.5f - dstLeft
                if (relX < 0f || relX >= dstW) continue
                val pixel = if (useBoxAverage) {
                    val sx0 = effLeft + (dx - dstLeft) * sampleScaleX
                    val sx1 = effLeft + (dx + 1f - dstLeft) * sampleScaleX
                    sampleBoxPremultiplied(prepared, srcW, srcH, sx0, sy0, sx1, sy1)
                } else {
                    val sxCenter = effLeft + relX * sampleScaleX
                    sampleBilinearPremultiplied(prepared, srcW, srcH, sxCenter - 0.5f, syCenter - 0.5f)
                }
                out[rowOffset + dx] = pixel
            }
        }

        if (options.shape != IconShape.ORIGINAL) {
            val maskSize = min(targetSize.toFloat(), targetSize * scale)
            val half = maskSize / 2f
            val center = targetSize / 2f
            val cornerRadius = if (options.shape == IconShape.CIRCLE) half else 0.24f * maskSize
            for (dy in 0 until targetSize) {
                val py = abs(dy + 0.5f - center)
                val rowOffset = dy * targetSize
                for (dx in 0 until targetSize) {
                    val p = out[rowOffset + dx]
                    val a = p ushr 24
                    if (a == 0) continue
                    val px = abs(dx + 0.5f - center)
                    val sdf = if (options.shape == IconShape.CIRCLE) {
                        hypot(px, py) - half
                    } else {
                        val qx = px - (half - cornerRadius)
                        val qy = py - (half - cornerRadius)
                        hypot(max(qx, 0f), max(qy, 0f)) + min(max(qx, qy), 0f) - cornerRadius
                    }
                    // Smooth 1px anti-aliased edge coverage.
                    val coverage = (0.5f - sdf).coerceIn(0f, 1f)
                    if (coverage <= 0f) {
                        out[rowOffset + dx] = 0
                    } else if (coverage < 1f) {
                        val newA = (a * coverage).roundToInt().coerceIn(0, 255)
                        out[rowOffset + dx] = (newA shl 24) or (p and 0x00FFFFFF)
                    }
                }
            }
        }
        return out
    }

    /**
     * Slices a generated grid image into [count] row-major cells inside a [cols] × [rows] layout.
     * When [autoAlignCells] is true, snaps internal splits to low-density gutters near each ideal
     * boundary so slightly uneven AI grids still separate cleanly.
     */
    fun sliceGrid(
        pixels: IntArray,
        width: Int,
        height: Int,
        cols: Int,
        rows: Int,
        count: Int = cols * rows,
        autoAlignCells: Boolean = true,
    ): List<GridCell> {
        require(cols >= 1 && rows >= 1) { "Grid dimensions must be at least 1×1." }
        require(count in 1..(cols * rows)) { "Cell count must be between 1 and ${cols * rows}." }
        require(width >= cols * 4 && height >= rows * 4 && pixels.size == width * height) { "Invalid grid image dimensions." }

        val (xSplits, ySplits) = if (autoAlignCells) {
            computeAlignedGridSplits(pixels, width, height, cols, rows, count)
        } else {
            equalSplits(0, width, cols) to equalSplits(0, height, rows)
        }

        val cells = ArrayList<GridCell>(count)
        for (index in 0 until count) {
            val row = index / cols
            val col = index % cols
            val x0 = xSplits[col]
            val x1 = xSplits[col + 1]
            val y0 = ySplits[row]
            val y1 = ySplits[row + 1]
            val cw = x1 - x0
            val ch = y1 - y0
            val cellPixels = IntArray(cw * ch)
            for (dy in 0 until ch) {
                System.arraycopy(pixels, (y0 + dy) * width + x0, cellPixels, dy * cw, cw)
            }
            cells += GridCell(cw, ch, cellPixels)
        }
        return cells
    }

    private fun computeAlignedGridSplits(
        pixels: IntArray,
        width: Int,
        height: Int,
        cols: Int,
        rows: Int,
        count: Int,
    ): Pair<IntArray, IntArray> {
        val info = analyze(pixels, width, height)
        val useColorDiff = !info.hasTransparency && info.hasUniformBackground
        val bgColor = info.cornerColor

        val colDensity = IntArray(width)
        val rowDensity = IntArray(height)
        var minX = width
        var maxX = -1
        var minY = height
        var maxY = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val p = pixels[row + x]
                val isFg = (p ushr 24) >= 24 && (!useColorDiff || rgbDistance(p, bgColor) > 32)
                if (isFg) {
                    colDensity[x]++
                    rowDensity[y]++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        val filledRows = (count + cols - 1) / cols
        val filledCols = min(cols, count)
        val hasDistinctOuterBg = info.hasTransparency || info.hasUniformBackground
        val trimmed = hasDistinctOuterBg && maxX >= minX && maxY >= minY &&
            (maxX - minX + 1) * 100 >= width * 35 &&
            (maxY - minY + 1) * 100 >= height * 25

        if (!trimmed) {
            return findAxisSplits(colDensity, 0, width, cols) to findAxisSplits(rowDensity, 0, height, rows)
        }

        val contentW = maxX - minX + 1
        val contentH = maxY - minY + 1
        val cellSpanX = contentW.toFloat() / filledCols
        val cellSpanY = contentH.toFloat() / filledRows
        val padLeft = min(minX, (cellSpanX * 0.12f).roundToInt())
        val padRight = min(width - 1 - maxX, (cellSpanX * 0.12f).roundToInt())
        val padTop = min(minY, (cellSpanY * 0.12f).roundToInt())
        val padBottom = min(height - 1 - maxY, (cellSpanY * 0.12f).roundToInt())
        val left = (minX - padLeft).coerceAtLeast(0)
        val right = (maxX + 1 + padRight).coerceAtMost(width)
        val top = (minY - padTop).coerceAtLeast(0)
        val bottom = (maxY + 1 + padBottom).coerceAtMost(height)

        val xActive = findAxisSplits(colDensity, left, right, filledCols)
        val yActive = findAxisSplits(rowDensity, top, bottom, filledRows)
        val xSplits = IntArray(cols + 1) { i -> if (i <= filledCols) xActive[i] else right }
        val ySplits = IntArray(rows + 1) { i -> if (i <= filledRows) yActive[i] else bottom }
        val validX = (0 until filledCols).all { xSplits[it + 1] - xSplits[it] >= 4 }
        val validY = (0 until filledRows).all { ySplits[it + 1] - ySplits[it] >= 4 }
        return (if (validX) xSplits else equalSplits(0, width, cols)) to
            (if (validY) ySplits else equalSplits(0, height, rows))
    }

    private fun findAxisSplits(density: IntArray, start: Int, end: Int, segments: Int): IntArray {
        val equal = equalSplits(start, end, segments)
        if (segments <= 1) return equal
        val span = end - start
        val cellSpan = span.toFloat() / segments
        val window = (cellSpan * 0.14f).roundToInt().coerceAtLeast(1)
        val splits = equal.copyOf()

        for (i in 1 until segments) {
            val expected = equal[i]
            val lo = max(splits[i - 1] + 4, expected - window)
            val hi = min(end - (segments - i) * 4, expected + window)
            if (lo > hi) return equalSplits(0, density.size, segments)

            var minVal = Int.MAX_VALUE
            for (pos in lo..hi) {
                if (density[pos] < minVal) minVal = density[pos]
            }
            if (minVal == 0) {
                // Pick the midpoint of the widest contiguous zero-density gutter in range.
                var bestLen = 0
                var bestMid = expected
                var curStart = -1
                for (pos in lo..hi) {
                    if (density[pos] == 0) {
                        if (curStart < 0) curStart = pos
                    } else if (curStart >= 0) {
                        val len = pos - curStart
                        if (len > bestLen) {
                            bestLen = len
                            bestMid = curStart + len / 2
                        }
                        curStart = -1
                    }
                }
                if (curStart >= 0) {
                    val len = (hi + 1) - curStart
                    if (len > bestLen) bestMid = curStart + len / 2
                }
                splits[i] = bestMid
            } else {
                var bestPos = expected
                var bestScore = Int.MAX_VALUE
                for (pos in lo..hi) {
                    val d = density[pos]
                    if (d < bestScore || (d == bestScore && abs(pos - expected) < abs(bestPos - expected))) {
                        bestScore = d
                        bestPos = pos
                    }
                }
                splits[i] = bestPos
            }
        }

        // Validate monotonic ordering with minimum 4 px per segment.
        for (i in 0 until segments) {
            if (splits[i + 1] - splits[i] < 4) return equalSplits(0, density.size, segments)
        }
        return splits
    }

    private fun equalSplits(start: Int, end: Int, segments: Int): IntArray =
        IntArray(segments + 1) { i -> start + ((end - start) * i) / segments }

    private fun sampleBoxPremultiplied(
        pixels: IntArray,
        width: Int,
        height: Int,
        sx0: Float,
        sy0: Float,
        sx1: Float,
        sy1: Float,
    ): Int {
        val xStart = floor(sx0).toInt().coerceIn(0, width - 1)
        val xEnd = (ceil(sx1).toInt() - 1).coerceIn(xStart, width - 1)
        val yStart = floor(sy0).toInt().coerceIn(0, height - 1)
        val yEnd = (ceil(sy1).toInt() - 1).coerceIn(yStart, height - 1)
        var sumA = 0.0
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var sumW = 0.0
        for (y in yStart..yEnd) {
            val wy = (min(y + 1f, sy1) - max(y.toFloat(), sy0)).coerceAtLeast(0f).toDouble()
            if (wy <= 0.0) continue
            val row = y * width
            for (x in xStart..xEnd) {
                val wx = (min(x + 1f, sx1) - max(x.toFloat(), sx0)).coerceAtLeast(0f).toDouble()
                val w = wx * wy
                if (w <= 0.0) continue
                val p = pixels[row + x]
                val a = (p ushr 24) / 255.0
                sumA += a * w
                sumR += ((p ushr 16) and 0xFF) * a * w
                sumG += ((p ushr 8) and 0xFF) * a * w
                sumB += (p and 0xFF) * a * w
                sumW += w
            }
        }
        if (sumW <= 0.0 || sumA <= 0.0) return 0
        val outA = ((sumA / sumW) * 255.0).roundToInt().coerceIn(0, 255)
        if (outA == 0) return 0
        val outR = (sumR / sumA).roundToInt().coerceIn(0, 255)
        val outG = (sumG / sumA).roundToInt().coerceIn(0, 255)
        val outB = (sumB / sumA).roundToInt().coerceIn(0, 255)
        return (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
    }

    internal fun sampleBilinearPremultiplied(
        pixels: IntArray,
        width: Int,
        height: Int,
        sx: Float,
        sy: Float,
    ): Int {
        val cx = sx.coerceIn(0f, (width - 1).toFloat())
        val cy = sy.coerceIn(0f, (height - 1).toFloat())
        val x0 = floor(cx).toInt()
        val y0 = floor(cy).toInt()
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val fx = cx - x0
        val fy = cy - y0
        val w00 = ((1f - fx) * (1f - fy)).toDouble()
        val w10 = (fx * (1f - fy)).toDouble()
        val w01 = ((1f - fx) * fy).toDouble()
        val w11 = (fx * fy).toDouble()
        val p00 = pixels[y0 * width + x0]
        val p10 = pixels[y0 * width + x1]
        val p01 = pixels[y1 * width + x0]
        val p11 = pixels[y1 * width + x1]

        fun premulChannel(p: Int, shift: Int, a: Double): Double = ((p ushr shift) and 0xFF) * a
        val a00 = (p00 ushr 24) / 255.0
        val a10 = (p10 ushr 24) / 255.0
        val a01 = (p01 ushr 24) / 255.0
        val a11 = (p11 ushr 24) / 255.0
        val sumA = a00 * w00 + a10 * w10 + a01 * w01 + a11 * w11
        if (sumA <= 0.0) return 0
        val outA = (sumA * 255.0).roundToInt().coerceIn(0, 255)
        if (outA == 0) return 0
        val outR = ((premulChannel(p00, 16, a00) * w00 + premulChannel(p10, 16, a10) * w10 +
            premulChannel(p01, 16, a01) * w01 + premulChannel(p11, 16, a11) * w11) / sumA).roundToInt().coerceIn(0, 255)
        val outG = ((premulChannel(p00, 8, a00) * w00 + premulChannel(p10, 8, a10) * w10 +
            premulChannel(p01, 8, a01) * w01 + premulChannel(p11, 8, a11) * w11) / sumA).roundToInt().coerceIn(0, 255)
        val outB = ((premulChannel(p00, 0, a00) * w00 + premulChannel(p10, 0, a10) * w10 +
            premulChannel(p01, 0, a01) * w01 + premulChannel(p11, 0, a11) * w11) / sumA).roundToInt().coerceIn(0, 255)
        return (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
    }

    private fun nearRemoved(removed: BooleanArray, width: Int, height: Int, x: Int, y: Int, radius: Int): Boolean {
        val y0 = (y - radius).coerceAtLeast(0)
        val y1 = (y + radius).coerceAtMost(height - 1)
        val x0 = (x - radius).coerceAtLeast(0)
        val x1 = (x + radius).coerceAtMost(width - 1)
        for (ny in y0..y1) {
            val row = ny * width
            for (nx in x0..x1) {
                if (removed[row + nx]) return true
            }
        }
        return false
    }

    private fun collectBorderPixels(pixels: IntArray, width: Int, height: Int): IntArray {
        val list = ArrayList<Int>(2 * width + 2 * height)
        for (x in 0 until width) {
            list += pixels[x]
            if (height > 1) list += pixels[(height - 1) * width + x]
        }
        for (y in 1 until height - 1) {
            list += pixels[y * width]
            if (width > 1) list += pixels[y * width + (width - 1)]
        }
        return list.toIntArray()
    }

    private fun collectCornerSamples(pixels: IntArray, width: Int, height: Int): IntArray {
        val blockW = min(4, width)
        val blockH = min(4, height)
        val list = ArrayList<Int>(blockW * blockH * 4)
        for (by in 0 until blockH) for (bx in 0 until blockW) {
            list += pixels[by * width + bx]
            list += pixels[by * width + (width - 1 - bx)]
            list += pixels[(height - 1 - by) * width + bx]
            list += pixels[(height - 1 - by) * width + (width - 1 - bx)]
        }
        return list.toIntArray()
    }

    private fun findReferenceBackgroundColor(pixels: IntArray, width: Int, height: Int, opaqueBorder: List<Int>): Int {
        val corners = collectCornerSamples(pixels, width, height).filter { (it ushr 24) >= 128 }
        val dominantCorner = if (corners.isNotEmpty()) medianArgb(corners.toIntArray()) else medianArgb(opaqueBorder.toIntArray())
        val close = opaqueBorder.filter { rgbDistance(it, dominantCorner) <= 60 }
        return if (close.isNotEmpty()) medianArgb(close.toIntArray()) else dominantCorner
    }

    private fun medianArgb(samples: IntArray): Int {
        if (samples.isEmpty()) return 0xFFFFFFFF.toInt()
        val n = samples.size
        val a = IntArray(n) { samples[it] ushr 24 }
        val r = IntArray(n) { (samples[it] ushr 16) and 0xFF }
        val g = IntArray(n) { (samples[it] ushr 8) and 0xFF }
        val b = IntArray(n) { samples[it] and 0xFF }
        a.sort(); r.sort(); g.sort(); b.sort()
        val mid = n / 2
        return (a[mid] shl 24) or (r[mid] shl 16) or (g[mid] shl 8) or b[mid]
    }

    internal fun rgbDistance(c1: Int, c2: Int): Int =
        abs(((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF)) +
            abs(((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF)) +
            abs((c1 and 0xFF) - (c2 and 0xFF))
}
