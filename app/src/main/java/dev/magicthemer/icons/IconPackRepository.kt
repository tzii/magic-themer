package dev.magicthemer.icons

import dev.magicthemer.Notice
import dev.magicthemer.NoticeException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.util.TypedValue
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

/** Installed, user-owned packs only; no APK downloading or foreign code loading. */
class IconPackRepository(context: Context) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager
    private var resourcePackage: String? = null
    private var resourceCache: Resources? = null

    /** Call on a background thread. Manifest queries must match both discovery lists. */
    fun discover(): List<IconPack> {
        val packs = linkedMapOf<String, IconPack>()
        val intents = DISCOVERY_ACTIONS.map { Intent(it) } +
            DISCOVERY_CATEGORIES.map { Intent(Intent.ACTION_MAIN).addCategory(it) }
        for (intent in intents) {
            val activities = if (Build.VERSION.SDK_INT >= 33) {
                packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(intent, 0)
            }
            for (activity in activities) {
                val info = activity.activityInfo ?: continue
                if (!info.enabled || !info.applicationInfo.enabled || !AppFilterParser.validPackageName(info.packageName)) continue
                packs.putIfAbsent(info.packageName, IconPack(info.packageName, info.applicationInfo.loadLabel(packageManager).toString()))
            }
        }
        return packs.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    /** Read mappings and the full drawable catalogue without allocating images. */
    fun load(pack: IconPack): PackData {
        require(AppFilterParser.validPackageName(pack.packageName)) { "Invalid icon pack package name." }
        val resources = resources(pack.packageName)
        val warnings = ArrayList<Notice>()
        val appfilter = readMetadata(
            resources, pack.packageName, "appfilter", warnings, readAll = false,
            parseCompiled = { res, id ->
                val builder = AppFilterParser.Builder()
                parseCompiledXml(res, id, builder::startElement)
                builder.build()
            },
            parseText = { AppFilterParser.parse(it) },
        ).firstOrNull()
        if (appfilter != null) warnings += appfilter.warnings

        val catalogues = readMetadata(
            resources, pack.packageName, "drawable", warnings, readAll = true,
            parseCompiled = { res, id ->
                val builder = DrawableListParser.Builder()
                parseCompiledXml(res, id, builder::startElement)
                builder.build()
            },
            parseText = { DrawableListParser.parse(it) },
        )
        val mappings = appfilter?.mappings.orEmpty()
        val drawables = linkedSetOf<String>()
        // Display catalogue order first; append mapped icons omitted by the
        // catalogue. Alternatives remain artwork, never fabricated theme entries.
        for (catalogue in catalogues) {
            drawables += catalogue.drawables
            warnings += catalogue.warnings
        }
        drawables += mappings.map { it.drawableName }
        require(drawables.size <= DrawableListParser.MAX_DRAWABLES) { "The combined icon catalogue exceeds the 100,000 icon limit." }
        if (appfilter == null) {
            if (drawables.isEmpty()) throw NoticeException(Notice(Notice.Kind.PACK_NO_METADATA, listOf(pack.label, warnings.joinToString(" ") { it.english })))
            warnings += Notice(Notice.Kind.PACK_NO_APPFILTER)
        }
        // Check names once while loading metadata and retain resolved IDs so
        // scrolling and export skip repeated Resources.getIdentifier() lookups.
        val drawableIds = HashMap<String, Int>(drawables.size)
        val unavailable = linkedSetOf<String>()
        for (name in drawables) {
            val id = drawableId(resources, pack.packageName, name)
            if (id == 0) unavailable += name else drawableIds[name] = id
        }
        if (unavailable.isNotEmpty()) {
            warnings += Notice(Notice.Kind.PACK_MISSING_RESOURCES, listOf(unavailable.size))
        }
        val rawStyle = appfilter?.fallbackStyle ?: PackFallbackStyle()
        val fallbackStyle = PackFallbackStyle(
            backgrounds = rawStyle.backgrounds.filter { drawableId(resources, pack.packageName, it) != 0 },
            masks = rawStyle.masks.filter { drawableId(resources, pack.packageName, it) != 0 },
            upons = rawStyle.upons.filter { drawableId(resources, pack.packageName, it) != 0 },
            scale = rawStyle.scale,
        )
        val calendarMappings = appfilter?.calendarMappings.orEmpty().filter { cal ->
            listOf(1, 8, 15, 22).count { day -> drawableId(resources, pack.packageName, cal.prefix + day) != 0 } >= 4
        }
        return PackData(pack, mappings, warnings.distinct(), drawables.toList(), unavailable, fallbackStyle, calendarMappings, drawableIds)
    }

    /** Draw one icon on demand, flattening bitmap, vector and adaptive resources. */
    fun render(data: PackData, mapping: IconMapping, size: Int): Bitmap? = renderDrawable(data, mapping.drawableName, size)

    /** Render a gallery alternative, including artwork without an app mapping. */
    fun renderDrawable(data: PackData, drawableName: String, size: Int): Bitmap? {
        if (!data.isDrawableAvailable(drawableName)) return null
        return renderPackResource(data.pack.packageName, drawableName, size, data.drawableIds[drawableName])
    }

    /**
     * Render any drawable resource from an installed pack by name, including
     * fallback masks/backgrounds and dynamic calendar days not listed in drawable.xml.
     */
    fun renderPackResource(packPackage: String, drawableName: String, size: Int, knownDrawableId: Int? = null): Bitmap? {
        require(size in 32..1024) { "Icon size must be between 32 and 1024 pixels." }
        if (!AppFilterParser.validPackageName(packPackage) || !AppFilterParser.validDrawableName(drawableName)) return null
        return try {
            val resources = resources(packPackage)
            // Verify cached resource IDs against the current Resources table in case the pack APK updated.
            val id = knownDrawableId?.takeIf {
                it != 0 && runCatching { resources.getResourceEntryName(it) == drawableName }.getOrDefault(false)
            } ?: drawableId(resources, packPackage, drawableName)
            if (id == 0) return null
            val value = TypedValue()
            resources.getValue(id, value, true)
            val path = value.string?.toString()?.lowercase(Locale.ROOT).orEmpty()
            val raster = !path.endsWith(".9.png") && listOf(".png", ".webp", ".jpg", ".jpeg").any(path::endsWith)
            if (raster) {
                // Decode raster source data near the requested size; drawing a
                // full-density BitmapDrawable onto a small canvas is too late
                // to bound its source allocation.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true; inScaled = false }
                BitmapFactory.decodeResource(resources, id, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                val largest = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (sample <= Int.MAX_VALUE / 2 && largest / (sample * 2) >= size) sample *= 2
                val options = BitmapFactory.Options().apply {
                    inScaled = false
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val source = BitmapFactory.decodeResource(resources, id, options) ?: return null
                try {
                    return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
                        Canvas(bitmap).drawBitmap(source, null, Rect(0, 0, size, size), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                    }.takeUnless { bitmap ->
                        isBlankBitmap(bitmap).also { blank -> if (blank) bitmap.recycle() }
                    }
                } finally {
                    source.recycle()
                }
            }
            val drawable = resources.getDrawable(id, null).mutate()
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
                drawable.setBounds(0, 0, size, size)
                drawable.draw(Canvas(bitmap))
            }.takeUnless { bitmap ->
                isBlankBitmap(bitmap).also { blank -> if (blank) bitmap.recycle() }
            }
        } catch (_: Exception) {
            // The caller counts/report these misses rather than exporting a blank icon.
            null
        }
    }

    private fun isBlankBitmap(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return true
        val row = IntArray(w)
        fun rowHasOpaque(y: Int): Boolean {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if ((row[x] ushr 24) != 0) return true
            }
            return false
        }
        // Probe center and quarter rows first so non-blank icons exit on the first row.
        val mid = h / 2
        if (rowHasOpaque(mid)) return false
        val q1 = h / 4
        if (q1 != mid && rowHasOpaque(q1)) return false
        val q3 = (h * 3) / 4
        if (q3 != mid && q3 != q1 && rowHasOpaque(q3)) return false
        for (y in 0 until h) {
            if (y == mid || y == q1 || y == q3) continue
            if (rowHasOpaque(y)) return false
        }
        return true
    }

    /**
     * Wallpapers bundled inside [pack]: listed in a string array, named like
     * `wallpaper_1`, or stored in an assets folder. Call on a background thread;
     * only image headers are read.
     */
    fun wallpapers(pack: IconPack, catalogue: Collection<String> = emptyList()): List<PackWallpaper> {
        if (!AppFilterParser.validPackageName(pack.packageName)) return emptyList()
        val resources = runCatching { resources(pack.packageName) }.getOrNull() ?: return emptyList()
        val found = linkedMapOf<String, PackWallpaper>()
        fun addDrawable(name: String) {
            if (found.size >= PackWallpapers.MAX_WALLPAPERS || name in found) return
            val id = drawableId(resources, pack.packageName, name)
            if (id == 0) return
            val size = runCatching { rasterSize(resources, id) }.getOrNull() ?: return
            if (PackWallpapers.isWallpaperSize(size.first, size.second)) found[name] = PackWallpaper(pack.packageName, PackWallpaper.Kind.DRAWABLE, name)
        }
        for (arrayName in PackWallpapers.ARRAY_NAMES) {
            val id = resources.getIdentifier(arrayName, "array", pack.packageName)
            if (id == 0) continue
            runCatching { resources.getStringArray(id) }.getOrNull()?.forEach { entry -> PackWallpapers.drawableName(entry)?.let(::addDrawable) }
        }
        catalogue.filter(PackWallpapers::looksLikeWallpaper).forEach(::addDrawable)
        PackWallpapers.candidateNames().forEach(::addDrawable)
        for (folder in PackWallpapers.ASSET_FOLDERS) {
            val files = runCatching { resources.assets.list(folder) }.getOrNull() ?: continue
            for (file in files.sorted()) {
                if (found.size >= PackWallpapers.MAX_WALLPAPERS) break
                val path = "$folder/$file"
                if (!PackWallpapers.isAssetPath(path)) continue
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                runCatching { resources.assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) } }
                if (PackWallpapers.isWallpaperSize(bounds.outWidth, bounds.outHeight)) found[path] = PackWallpaper(pack.packageName, PackWallpaper.Kind.ASSET, path)
            }
        }
        return found.values.toList()
    }

    /** Decode a pack wallpaper so its longer side is at most [maxSide], keeping its shape. Null when unreadable. */
    fun renderWallpaper(wallpaper: PackWallpaper, maxSide: Int): Bitmap? {
        require(maxSide in 32..4096) { "Wallpaper size must be between 32 and 4096 pixels." }
        if (!AppFilterParser.validPackageName(wallpaper.packPackage)) return null
        return try {
            val resources = resources(wallpaper.packPackage)
            val open: () -> InputStream = when (wallpaper.kind) {
                PackWallpaper.Kind.ASSET -> {
                    if (!PackWallpapers.isAssetPath(wallpaper.name)) return null
                    { resources.assets.open(wallpaper.name) }
                }
                PackWallpaper.Kind.DRAWABLE -> {
                    if (!AppFilterParser.validDrawableName(wallpaper.name)) return null
                    val id = drawableId(resources, wallpaper.packPackage, wallpaper.name)
                    if (id == 0 || rasterSize(resources, id) == null) return null
                    { resources.openRawResource(id) }
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open().use { BitmapFactory.decodeStream(it, null, bounds) }
            val largest = maxOf(bounds.outWidth, bounds.outHeight)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (largest / (sample * 2) >= maxSide) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val decoded = open().use { BitmapFactory.decodeStream(it, null, options) } ?: return null
            val scale = maxSide.toFloat() / maxOf(decoded.width, decoded.height)
            if (scale >= 1f) decoded else Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1), true).also { decoded.recycle() }
        } catch (_: Exception) {
            null
        }
    }

    /** Pixel size of a raster drawable resource; null for vectors and other XML drawables. */
    private fun rasterSize(resources: Resources, id: Int): Pair<Int, Int>? {
        val value = TypedValue()
        resources.getValue(id, value, true)
        val path = value.string?.toString()?.lowercase(Locale.ROOT).orEmpty()
        if (path.endsWith(".9.png") || listOf(".png", ".webp", ".jpg", ".jpeg").none(path::endsWith)) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true; inScaled = false }
        resources.openRawResource(id).use { BitmapFactory.decodeStream(it, null, bounds) }
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight else null
    }

    private fun drawableId(resources: Resources, packageName: String, name: String): Int {
        val drawable = resources.getIdentifier(name, "drawable", packageName)
        return if (drawable != 0) drawable else resources.getIdentifier(name, "mipmap", packageName)
    }

    /** Refresh must discard resource handles when an installed pack was updated. */
    @Synchronized
    fun clearResourceCache() {
        resourcePackage = null
        resourceCache = null
    }

    @Synchronized
    private fun resources(packageName: String): Resources {
        if (resourcePackage == packageName) resourceCache?.let { return it }
        // getResourcesForApplication provides asset/split APK resolution without
        // CONTEXT_INCLUDE_CODE or CONTEXT_IGNORE_SECURITY.
        return packageManager.getResourcesForApplication(packageName).also {
            resourcePackage = packageName
            resourceCache = it
        }
    }

    private fun <T> readMetadata(
        resources: Resources,
        packageName: String,
        name: String,
        warnings: MutableList<Notice>,
        readAll: Boolean,
        parseCompiled: (Resources, Int) -> T,
        parseText: (InputStream) -> T,
    ): List<T> {
        val parsed = ArrayList<T>()
        for (source in listOf("xml", "raw", "assets")) {
            val id = if (source == "assets") 0 else resources.getIdentifier(name, source, packageName)
            if (source != "assets" && id == 0) continue
            try {
                parsed += when (source) {
                    "xml" -> parseCompiled(resources, id)
                    "raw" -> resources.openRawResource(id).use(parseText)
                    else -> resources.assets.open("$name.xml").use(parseText)
                }
                if (!readAll) break
            } catch (error: FileNotFoundException) {
                if (source != "assets") warnings += Notice(Notice.Kind.PACK_XML_UNREADABLE, listOf(name, source, error.javaClass.simpleName))
            } catch (error: Exception) {
                warnings += Notice(Notice.Kind.PACK_XML_UNREADABLE, listOf(name, source, error.javaClass.simpleName))
            }
        }
        return parsed
    }

    private fun parseCompiledXml(resources: Resources, id: Int, startElement: (String, Map<String, String>) -> Unit) {
        val parser = resources.getXml(id)
        try {
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG) {
                    require(parser.attributeCount <= 128) { "Too many attributes in icon metadata." }
                    val attributes = buildMap {
                        for (index in 0 until parser.attributeCount) put(parser.getAttributeName(index), parser.getAttributeValue(index))
                    }
                    startElement(parser.name, attributes)
                }
                parser.next()
            }
        } finally {
            parser.close()
        }
    }

    companion object {
        val DISCOVERY_ACTIONS = listOf(
            "org.adw.launcher.THEMES",
            "org.adw.ActivityStarter.THEMES",
            "com.novalauncher.THEME",
            "ch.deletescape.lawnchair.ICONPACK",
            "app.lawnchair.icons.THEMED_ICON",
            "com.gau.go.launcherex.theme",
            "com.dlto.atom.launcher.THEME",
            "ginlemon.smartlauncher.THEMES",
            "com.sonymobile.home.ICON_PACK",
        )

        // Packs use both action and MAIN/category conventions; querying only
        // one form misses otherwise valid dashboard implementations.
        val DISCOVERY_CATEGORIES = listOf(
            "com.anddoes.launcher.THEME",
            "com.gau.go.launcherex.theme",
            "com.dlto.atom.launcher.THEME",
            "ginlemon.smartlauncher.THEMES",
            "com.sonymobile.home.ICON_PACK",
            "com.teslacoilsw.launcher.THEME",
            "com.novalauncher.THEME",
            "com.fede.launcher.THEME_ICONPACK",
        )
    }
}
