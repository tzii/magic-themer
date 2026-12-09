package dev.magicthemer.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackWallpapersTest {
    @Test fun candidatesCoverCommonNamingSchemesWithoutDuplicates() {
        val names = PackWallpapers.candidateNames()
        listOf("wallpaper", "wallpaper1", "wallpaper_1", "wallpaper_01", "wall12", "wall_40", "wp_3", "default_wallpaper").forEach {
            assertTrue(it, it in names)
        }
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.all(PackWallpapers::looksLikeWallpaper))
    }

    @Test fun recognizesWallpaperNamesOnly() {
        listOf("wallpaper", "Wallpaper_03", "wall-7", "wp12", "bg_wallpaper").forEach { assertTrue(it, PackWallpapers.looksLikeWallpaper(it)) }
        listOf("whatsapp", "wallet", "wall_clock", "wallpaper_picker_icon", "wp_admin", "settings").forEach { assertFalse(it, PackWallpapers.looksLikeWallpaper(it)) }
    }

    @Test fun readsDrawableNamesFromStringArrays() {
        assertEquals("wall_1", PackWallpapers.drawableName("@drawable/wall_1"))
        assertEquals("wall_2", PackWallpapers.drawableName("res/drawable-nodpi/wall_2.jpg"))
        assertEquals("wall_3", PackWallpapers.drawableName(" wall_3 "))
        assertNull(PackWallpapers.drawableName("https://example.com/"))
    }

    @Test fun assetPathsStayInsideThePackAndAreImages() {
        assertTrue(PackWallpapers.isAssetPath("wallpapers/Sunset 01.jpg"))
        assertTrue(PackWallpapers.isAssetPath("walls/night.webp"))
        assertFalse(PackWallpapers.isAssetPath("wallpapers/../secret.jpg"))
        assertFalse(PackWallpapers.isAssetPath("/wallpapers/a.jpg"))
        assertFalse(PackWallpapers.isAssetPath("wallpapers/readme.txt"))
    }

    @Test fun sizeRejectsIconsAndBanners() {
        assertTrue(PackWallpapers.isWallpaperSize(1080, 1920))
        assertTrue(PackWallpapers.isWallpaperSize(2560, 1600))
        assertFalse(PackWallpapers.isWallpaperSize(512, 512))
        assertFalse(PackWallpapers.isWallpaperSize(1920, 300))
    }

    @Test fun keysRoundTripAndRejectUnsafeValues() {
        val drawable = PackWallpaper("com.example.pack", PackWallpaper.Kind.DRAWABLE, "wall_1")
        val asset = PackWallpaper("com.example.pack", PackWallpaper.Kind.ASSET, "wallpapers/Sunset: 1.jpg")
        assertEquals(drawable, PackWallpaper.fromKey(drawable.key))
        assertNull(PackWallpaper.fromKey(asset.key))
        val fine = asset.copy(name = "wallpapers/Sunset 1.jpg")
        assertEquals(fine, PackWallpaper.fromKey(fine.key))
        assertEquals("Sunset 1", fine.label)
        assertNull(PackWallpaper.fromKey("wallpaper:com.example.pack:ASSET:../x.jpg"))
        assertNull(PackWallpaper.fromKey("wallpaper:bad pack:DRAWABLE:wall_1"))
        assertNull(PackWallpaper.fromKey("pack:com.example.pack:wall_1"))
    }
}
