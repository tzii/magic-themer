package dev.magicthemer

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle

/** Translucent trampoline that forwards single or multiple incoming shared images to [MainActivity]. */
class ShareIconActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ownAuthority = "$packageName.fileprovider"
        val validUris = runCatching { extractSharedImageUris(intent) }
            .getOrDefault(emptyList())
            .filter { uri -> isAllowedExternalContentUri(uri.scheme, uri.authority, ownAuthority) }
            .distinct()
            .take(MAX_SHARED_IMAGES)
        if (validUris.isNotEmpty()) {
            val first = validUris.first()
            val clip = runCatching { ClipData.newUri(contentResolver, "shared-icon", first) }
                .getOrElse { ClipData.newRawUri("shared-icon", first) }
            for (i in 1 until validUris.size) {
                clip.addItem(ClipData.Item(validUris[i]))
            }
            val forward = Intent(this, MainActivity::class.java).apply {
                if (validUris.size == 1) {
                    action = MainActivity.ACTION_IMPORT_SHARED_ICON
                    data = first
                } else {
                    action = MainActivity.ACTION_IMPORT_SHARED_ICONS
                }
                clipData = clip
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
            }
            runCatching { startActivity(forward) }
        }
        finish()
    }

    private fun extractSharedImageUris(incoming: Intent?): List<Uri> {
        if (incoming == null) return emptyList()
        return when (incoming.action) {
            Intent.ACTION_SEND -> {
                val stream = if (Build.VERSION.SDK_INT >= 33) {
                    incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    incoming.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                }
                val fromClip = incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                listOfNotNull(stream ?: fromClip)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val streams = if (Build.VERSION.SDK_INT >= 33) {
                    incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }.orEmpty()
                if (streams.isNotEmpty()) streams
                else {
                    val clip = incoming.clipData ?: return emptyList()
                    buildList {
                        for (i in 0 until clip.itemCount) {
                            clip.getItemAt(i)?.uri?.let(::add)
                        }
                    }
                }
            }
            else -> emptyList()
        }
    }

    companion object {
        const val MAX_SHARED_IMAGES = 20

        internal fun isAllowedExternalContentUri(scheme: String?, authority: String?, ownAuthority: String): Boolean =
            scheme.equals("content", ignoreCase = true) &&
                !authority.equals(ownAuthority, ignoreCase = true)
    }
}
