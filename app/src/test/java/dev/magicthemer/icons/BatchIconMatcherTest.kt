package dev.magicthemer.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchIconMatcherTest {
    private val apps = listOf(
        BatchIconMatcher.CandidateApp("com.revolut.revolut", "Revolut", needsIcon = true),
        BatchIconMatcher.CandidateApp("org.mozilla.firefox", "Firefox", needsIcon = false),
        BatchIconMatcher.CandidateApp("com.example.wallet", "Wallet", needsIcon = true),
        BatchIconMatcher.CandidateApp("com.other.wallet", "Wallet", needsIcon = false),
        BatchIconMatcher.CandidateApp("com.google.android.apps.bard", "Gemini", needsIcon = true),
    )

    @Test fun matchesPackagesLabelsAndStripsCommonAffixes() {
        val matches = BatchIconMatcher.matchFilenames(
            listOf(
                "ic_revolut_icon.png",
                "org.mozilla.firefox.webp",
                "wallet_512.png",
                "gemini.png",
            ),
            apps,
        )
        assertEquals("com.revolut.revolut", matches[0])
        assertEquals("org.mozilla.firefox", matches[1])
        // Prefers the uncovered Wallet app first.
        assertEquals("com.example.wallet", matches[2])
        // Standalone "gemini.png" still matches the Gemini app.
        assertEquals("com.google.android.apps.bard", matches[3])
    }

    @Test fun rejectsGenericCameraAndAiGeneratedNames() {
        val matches = BatchIconMatcher.matchFilenames(
            listOf(
                "Gemini_Generated_Image_abc123.png",
                "IMG_20261219_120000.jpg",
                "PXL_20260101_000000.jpg",
                "1000012345.png",
                "ChatGPT_Image_1.png",
                "Screenshot_20261219.png",
                "download.png",
                "a.png",
            ),
            apps,
        )
        matches.forEach(::assertNull)
    }

    @Test fun assignsEachPackageAtMostOnce() {
        val matches = BatchIconMatcher.matchFilenames(
            listOf("wallet.png", "icon_wallet.png", "wallet_app.png"),
            apps,
        )
        assertEquals("com.example.wallet", matches[0])
        assertEquals("com.other.wallet", matches[1])
        assertNull(matches[2])
    }

    @Test fun handlesPhotoEditorGenericTailsAmbiguityAndUnicode() {
        val extraApps = listOf(
            BatchIconMatcher.CandidateApp("com.example.photoeditor", "Photo Editor", needsIcon = true),
            BatchIconMatcher.CandidateApp("com.vendor.app", "Vendor Tool", needsIcon = true),
            BatchIconMatcher.CandidateApp("com.dup.one", "Alpha One", needsIcon = true),
            BatchIconMatcher.CandidateApp("com.dup.two", "Alpha Two", needsIcon = true),
            BatchIconMatcher.CandidateApp("com.example.cafe", "Café Notes", needsIcon = true),
        )
        val matches = BatchIconMatcher.matchFilenames(
            listOf(
                "Photo Editor.png",
                "photo_123.jpg",
                "app.png",
                "alpha.png",
                "cafe_notes.png",
            ),
            extraApps,
        )
        assertEquals("com.example.photoeditor", matches[0])
        assertNull(matches[1])
        assertNull(matches[2])
        assertNull(matches[3])
        assertEquals("com.example.cafe", matches[4])
    }

    @Test fun detectsRedactedNumericPickerNames() {
        assertTrue(BatchIconMatcher.areAllRedactedNames(listOf("125134.png", "125135.jpg", "1000004821.webp")))
        assertTrue(BatchIconMatcher.areAllRedactedNames(listOf("125134", "/storage/125135.png", "image:125136", "msf:1000004821")))
        assertFalse(BatchIconMatcher.areAllRedactedNames(emptyList()))
        assertFalse(BatchIconMatcher.areAllRedactedNames(listOf("1.png", "2.png")))
        assertFalse(BatchIconMatcher.areAllRedactedNames(listOf("125134.png", "Freebuff.png")))
        assertFalse(BatchIconMatcher.areAllRedactedNames(listOf("IMG_20261219.jpg")))
    }
}
