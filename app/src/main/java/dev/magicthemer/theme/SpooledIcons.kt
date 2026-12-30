package dev.magicthemer.theme

import java.io.File
import java.io.RandomAccessFile

/**
 * Replacement icons for an edited theme, kept in one temporary file instead of memory:
 * a new shape redraws every icon, up to 220 MiB of PNGs. Values are read when asked for,
 * so callers should walk [keys] rather than copy the map.
 */
class SpooledIcons(directory: File?) : AbstractMap<String, ByteArray>(), AutoCloseable {
    private class Slot(val offset: Long, val length: Int)

    private val file = File.createTempFile("theme-replacements-", ".bin", directory)
    private val store = RandomAccessFile(file, "rw")
    private val slots = LinkedHashMap<String, Slot>()

    fun add(name: String, png: ByteArray) {
        val offset = store.length()
        store.seek(offset)
        store.write(png)
        slots[name] = Slot(offset, png.size)
    }

    private fun read(slot: Slot): ByteArray = ByteArray(slot.length).also { store.seek(slot.offset); store.readFully(it) }

    override val size: Int get() = slots.size
    override val keys: Set<String> get() = slots.keys
    override fun containsKey(key: String): Boolean = slots.containsKey(key)
    override fun get(key: String): ByteArray? = slots[key]?.let(::read)
    override val entries: Set<Map.Entry<String, ByteArray>> = object : AbstractSet<Map.Entry<String, ByteArray>>() {
        override val size: Int get() = slots.size
        override fun iterator(): Iterator<Map.Entry<String, ByteArray>> = slots.entries.asSequence().map { (name, slot) ->
            object : Map.Entry<String, ByteArray> {
                override val key = name
                override val value: ByteArray get() = read(slot)
            }
        }.iterator()
    }

    override fun close() {
        try { store.close() } finally { file.delete() }
    }
}
