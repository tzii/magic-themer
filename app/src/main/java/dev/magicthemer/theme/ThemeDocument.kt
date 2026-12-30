package dev.magicthemer.theme

import dev.magicthemer.Notice
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile

/** A validated theme plus a private, file-backed working copy of its icons module. */
@ConsistentCopyVisibility
data class ThemeDocument internal constructor(
    val sourceFile: File,
    val title: String,
    val designer: String,
    val briefInfo: String,
    val iconEntries: Map<String, String>,
    val warnings: List<Notice>,
    val compatibilityRepairAvailable: Boolean,
    val hasLauncherModule: Boolean = false,
    /** The theme's `preview/preview_icons_0.jpg`, when present and at most 4 MiB. */
    val iconsPreview: ByteArray? = null,
    /** True when the theme carries `wallpaper/home_wallpaper_0.jpg`. */
    val hasWallpaper: Boolean = false,
    /** Total ZIP entries inside the inner `icons` archive (including adaptive dirs & extras). */
    val innerEntryCount: Int = iconEntries.size,
    /** True when the theme has `icon_masks/`, with which HONOR clips every flat icon to its rounding slider. */
    val hasLevelMasks: Boolean = false,
    internal val iconsFile: File,
    internal val packageEntries: Map<String, List<String>>,
    internal val sourceDigest: ByteArray,
    internal val iconsDigest: ByteArray,
) {
    internal val zipLock = Any()
    @Volatile internal var closed: Boolean = false
    private var cachedIconsZip: ZipFile? = null

    /** Lazily opens and caches the read-only inner `icons` ZIP for repeated thumbnail reads. Caller must hold [zipLock]. */
    internal fun iconsZip(): ZipFile =
        cachedIconsZip ?: ZipFile(iconsFile, StandardCharsets.UTF_8).also { cachedIconsZip = it }

    internal fun closeIconsZip() = synchronized(zipLock) {
        cachedIconsZip?.let { runCatching { it.close() } }
        cachedIconsZip = null
    }

    val sourceSha256: String get() = ThemeExportHistory.hex(sourceDigest)
    val iconsSha256: String get() = ThemeExportHistory.hex(iconsDigest)
    /** True when this version's layout drew the icons preview. */
    val hasCurrentGeneratedPreview: Boolean get() = ThemePreview.hasMarker(iconsPreview)
    /** True when any tagged Magic Themer version drew the icons preview. */
    val hasTaggedGeneratedPreview: Boolean get() = ThemePreview.generatedMarker(iconsPreview) != null
}
