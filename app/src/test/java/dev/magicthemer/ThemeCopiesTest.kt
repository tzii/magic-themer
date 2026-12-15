package dev.magicthemer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeCopiesTest {
    @Test fun knowsTheFolderHonorThemesReads() {
        fun copy(label: String) = ThemeCopies.Copy("content://file", "aa", label)
        assertTrue(copy("HONOR/Themes/Verticons.hnt").isInThemesFolder)
        assertTrue(copy("Honor/Themes/Verticons.hnt").isInThemesFolder)
        assertFalse(copy("Download/Verticons.hnt").isInThemesFolder)
        assertFalse(copy("Verticons.hnt").isInThemesFolder)
    }
}
