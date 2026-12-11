package dev.magicthemer.icons

import java.util.Locale

/** A wallpaper image bundled inside an installed icon pack, as a drawable or an asset file. */
data class PackWallpaper(val packPackage: String, val kind: Kind, val name: String) {
    enum class Kind { DRAWABLE, ASSET }

    /** Thumbnail and selection key; asset paths may contain '/', so the name comes last. */
    val key: String get() = "wallpaper:$packPackage:${kind.name}:$name"

    /** A readable label: the file or drawable name without folder, extension or separators. */
    val label: String get() = name.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()

    companion object {
        fun fromKey(key: String): PackWallpaper? {
            val parts = key.split(':', limit = 4)
            if (parts.size != 4 || parts[0] != "wallpaper") return null
            val kind = Kind.entries.firstOrNull { it.name == parts[2] } ?: return null
            if (!AppFilterParser.validPackageName(parts[1])) return null
            val valid = when (kind) {
                Kind.DRAWABLE -> AppFilterParser.validDrawableName(parts[3])
                Kind.ASSET -> PackWallpapers.isAssetPath(parts[3])
            }
            return if (valid) PackWallpaper(parts[1], kind, parts[3]) else null
        }
    }
}

/**
 * Icon packs have no standard wallpaper list. Dashboard apps (CandyBar,
 * Blueprint) usually host theirs online, which this offline app never fetches;
 * packs that bundle wallpapers use string arrays, numbered drawables or an
 * assets folder. Every candidate is still checked for a wallpaper-sized image.
 */
object PackWallpapers {
    const val MAX_WALLPAPERS = 60
    const val MAX_INDEX = 40

    /** String-array resources that list wallpaper drawable names. */
    val ARRAY_NAMES = listOf("wallpapers", "wallpaper_list", "wallpapers_list", "wallpaper_names", "wallpaper_drawables")

    /** Asset folders that hold wallpaper image files. */
    val ASSET_FOLDERS = listOf("wallpapers", "wallpaper", "walls")

    private val NUMBERED = listOf("wallpaper", "wallpapers", "wall", "wp")
    private val SINGLE = listOf("default_wallpaper", "wallpaper_default", "bg_wallpaper", "background_wallpaper", "home_wallpaper")
    private val PATTERN = Regex("^(?:(?:wallpaper|wallpapers|wall|wp)[_-]?\\d{0,3}|default_wallpaper|wallpaper_default|bg_wallpaper|background_wallpaper|home_wallpaper)$")
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    private val ASSET_PATH = Regex("^[A-Za-z0-9_][A-Za-z0-9_ .-]{0,95}(?:/[A-Za-z0-9_][A-Za-z0-9_ .-]{0,95}){0,2}$")

    /** Drawable names worth probing, in display order: `wallpaper`, `wallpaper1`, `wallpaper_1`, `wallpaper_01`, … */
    fun candidateNames(maxIndex: Int = MAX_INDEX): List<String> {
        val names = linkedSetOf<String>()
        names += SINGLE
        for (prefix in NUMBERED) {
            names += prefix
            for (index in 0..maxIndex) {
                names += "$prefix$index"
                names += "${prefix}_$index"
                names += "${prefix}_" + index.toString().padStart(2, '0')
            }
        }
        return names.toList()
    }

    /** True for drawable names such as `wallpaper_3` or `wall12`; image size decides the rest. */
    fun looksLikeWallpaper(name: String): Boolean = PATTERN.matches(name.lowercase(Locale.ROOT))

    /** A drawable name from a string array: `@drawable/wall_1`, `res/drawable/wall_1.jpg` or `wall_1`. */
    fun drawableName(entry: String): String? {
        val name = entry.trim().substringAfterLast('/').substringBeforeLast('.')
        return name.takeIf(AppFilterParser::validDrawableName)
    }

    fun isImageFile(name: String): Boolean = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in IMAGE_EXTENSIONS

    fun isAssetPath(path: String): Boolean = ASSET_PATH.matches(path) && ".." !in path && isImageFile(path)

    /** Wallpapers are tall or large; this rejects icons and small banners. */
    fun isWallpaperSize(width: Int, height: Int): Boolean = minOf(width, height) >= 480 && maxOf(width, height) >= 960
}
