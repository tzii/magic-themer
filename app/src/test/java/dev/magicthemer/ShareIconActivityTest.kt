package dev.magicthemer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareIconActivityTest {
    @Test fun allowsOnlyExternalContentUris() {
        val own = "com.tzii.magicthemer.fileprovider"
        assertTrue(ShareIconActivity.isAllowedExternalContentUri("content", "com.android.providers.media.documents", own))
        assertTrue(ShareIconActivity.isAllowedExternalContentUri("CONTENT", "media", own))
        assertFalse(ShareIconActivity.isAllowedExternalContentUri("content", own, own))
        assertFalse(ShareIconActivity.isAllowedExternalContentUri("content", own.uppercase(), own))
        assertFalse(ShareIconActivity.isAllowedExternalContentUri("file", "", own))
        assertFalse(ShareIconActivity.isAllowedExternalContentUri("https", "example.com", own))
        assertFalse(ShareIconActivity.isAllowedExternalContentUri(null, "media", own))
    }
}
