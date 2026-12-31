package dev.magicthemer.theme

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SeekableByteChannel
import java.nio.charset.StandardCharsets
import java.util.zip.Inflater

/** What HONOR Themes tells local themes apart by ([title] and [designer]), and the [version] that refreshes one. */
data class ThemeIdentity(val title: String, val designer: String, val version: String) {
    /** Surrounding spaces don't make a different theme worth keeping. */
    fun isSameTheme(otherTitle: String, otherDesigner: String): Boolean =
        title.trim() == otherTitle.trim() && designer.trim() == otherDesigner.trim()

    /**
     * True when writing [update] over this theme's file would make HONOR Themes delete it: the same
     * theme in another version must be written under another file name.
     */
    fun needsNewFileFor(update: ThemeIdentity?): Boolean =
        update != null && isSameTheme(update.title, update.designer) && version != update.version
}

/**
 * Reads only a theme's `description.xml` through the ZIP directory, so every
 * theme in the save folder can be identified without copying 50 MB archives.
 */
object ThemeFileInfo {
    private const val MAX_DIRECTORY_BYTES = 8 * 1024 * 1024
    private const val MAX_PACKED_METADATA_BYTES = 1024 * 1024
    private const val END_RECORD = 22

    fun read(file: File): ThemeIdentity? = FileInputStream(file).use { read(it.channel) }

    /** Null when [channel] is not a readable ordinary theme archive. */
    fun read(channel: SeekableByteChannel): ThemeIdentity? =
        runCatching { description(channel)?.let(ThemeEditor::identity) }.getOrNull()

    private fun description(channel: SeekableByteChannel): ByteArray? {
        val size = channel.size()
        if (size < END_RECORD) return null
        val tail = bytes(channel, maxOf(0L, size - END_RECORD - 0xffff), minOf(size, END_RECORD + 0xffffL).toInt())
        val end = (tail.limit() - END_RECORD downTo 0).firstOrNull { tail.getInt(it) == 0x06054b50 } ?: return null
        val directoryBytes = tail.getInt(end + 12)
        val directoryStart = tail.getInt(end + 16).toLong() and 0xffffffffL
        if (directoryBytes !in 1..MAX_DIRECTORY_BYTES) return null
        val directory = bytes(channel, directoryStart, directoryBytes)
        var at = 0
        while (at + 46 <= directory.limit() && directory.getInt(at) == 0x02014b50) {
            val nameBytes = unsigned(directory, at + 28)
            val name = String(directory.array(), at + 46, nameBytes, StandardCharsets.UTF_8)
            if (name == "description.xml") {
                val method = unsigned(directory, at + 10)
                val packed = directory.getInt(at + 20)
                val expanded = directory.getInt(at + 24)
                val local = directory.getInt(at + 42).toLong() and 0xffffffffL
                if (packed !in 1..MAX_PACKED_METADATA_BYTES || expanded !in 1..ThemeEditor.MAX_METADATA_BYTES) return null
                val header = bytes(channel, local, 30)
                if (header.getInt(0) != 0x04034b50) return null
                val data = bytes(channel, local + 30 + unsigned(header, 26) + unsigned(header, 28), packed).array()
                return when (method) {
                    0 -> data.takeIf { packed == expanded }
                    8 -> inflate(data, expanded)
                    else -> null
                }
            }
            at += 46 + nameBytes + unsigned(directory, at + 30) + unsigned(directory, at + 32)
        }
        return null
    }

    private fun unsigned(buffer: ByteBuffer, at: Int): Int = buffer.getShort(at).toInt() and 0xffff

    private fun bytes(channel: SeekableByteChannel, start: Long, count: Int): ByteBuffer {
        val buffer = ByteBuffer.allocate(count).order(ByteOrder.LITTLE_ENDIAN)
        channel.position(start)
        while (buffer.hasRemaining()) if (channel.read(buffer) < 0) throw EOFException()
        buffer.flip()
        return buffer
    }

    private fun inflate(data: ByteArray, expanded: Int): ByteArray? {
        val inflater = Inflater(true)
        try {
            inflater.setInput(data)
            val output = ByteArrayOutputStream(expanded)
            val chunk = ByteArray(8 * 1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(chunk)
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) return null
                output.write(chunk, 0, count)
                if (output.size() > expanded) return null
            }
            return output.toByteArray().takeIf { it.size == expanded }
        } finally { inflater.end() }
    }
}
