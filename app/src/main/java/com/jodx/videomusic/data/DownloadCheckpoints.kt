package com.jodx.videomusic.data

import android.net.Uri
import java.io.File
import java.util.concurrent.atomic.AtomicLongArray

/**
 * Partial media kept in the app cache until its download finishes, so a failed,
 * paused or killed download continues where it stopped. Never stores signed URLs.
 * Each `.part` file has a `.meta` file beside it describing what is on disk.
 */
internal class DownloadCheckpoints(private val directory: File) {
    internal class Entry(val id: String, val role: String, val identity: String, val file: File) {
        @Volatile var totalBytes: Long = -1L
        @Volatile var complete: Boolean = false

        /** Multi-connection state: next byte to fetch for each piece. */
        @Volatile var piecePos: AtomicLongArray? = null
        @Volatile var pieceSize: Long = 0L

        /** A player has opened this file, so it must outlive the download. */
        @Volatile var held: Boolean = false

        /**
         * v1.78: byte the player is reading right now (-1 = no player has this
         * file open). The downloader schedules chunks from here, so the part of
         * the file being watched is fetched first and fastest.
         */
        @Volatile var playPos: Long = -1L

        /** Bytes that can be read without a gap starting at [position]. */
        fun available(position: Long): Long {
            if (complete) return (file.length() - position).coerceAtLeast(0L)
            val pieces = piecePos ?: return (file.length() - position).coerceAtLeast(0L)
            val size = pieceSize
            if (size <= 0L) return 0L
            var end = position
            var i = (position / size).toInt()
            while (i < pieces.length()) {
                val have = pieces.get(i)
                if (have <= end) break
                end = have
                if (have < minOf(totalBytes, (i + 1L) * size)) break
                i++
            }
            return end - position
        }
    }

    private val entries = mutableMapOf<Pair<String, String>, Entry>()

    /** Finished files still open in a player; swept on the next app start. */
    private val retired = mutableMapOf<Pair<String, String>, Entry>()

    init {
        directory.mkdirs()
        directory.listFiles { f -> f.name.endsWith(".meta") }?.forEach { meta -> load(meta) }
        val keep = entries.values.flatMap { listOf(it.file.name, metaOf(it.file).name) }.toSet()
        directory.listFiles()?.forEach { if (it.name !in keep) it.delete() }
        active = this
    }

    private fun metaOf(part: File) = File(directory, part.name + ".meta")

    private fun load(meta: File) {
        runCatching {
            val l = meta.readText().split("\n")
            val part = File(directory, meta.name.removeSuffix(".meta"))
            if (!part.exists()) return
            val entry = Entry(l[0], l[1], l[2], part)
            entry.totalBytes = l[3].toLong()
            entry.pieceSize = l[4].toLong()
            entry.complete = l[5].toBoolean()
            if (l[6].isNotEmpty()) {
                entry.piecePos = AtomicLongArray(l[6].split(",").map { it.toLong() }.toLongArray())
            }
            entries[entry.id to entry.role] = entry
        }
    }

    /** Writes what is on disk so far, so the download survives the app closing. */
    @Synchronized
    fun save(entry: Entry) {
        if (entries[entry.id to entry.role] !== entry) return
        runCatching {
            val pieces = entry.piecePos?.let { p ->
                (0 until p.length()).joinToString(",") { p.get(it).toString() }
            }.orEmpty()
            val meta = metaOf(entry.file)
            val tmp = File(directory, meta.name + ".tmp")
            tmp.writeText(
                listOf(
                    entry.id, entry.role, entry.identity, entry.totalBytes,
                    entry.pieceSize, entry.complete, pieces
                ).joinToString("\n")
            )
            tmp.renameTo(meta)
        }
    }

    @Synchronized
    fun saveAll(id: String) {
        entries.values.filter { it.id == id }.forEach(::save)
    }

    @Synchronized
    fun get(id: String, role: String, identity: String): Entry {
        val key = id to role
        entries[key]?.let {
            if (it.identity == identity && it.file.exists()) return it
            it.file.delete()
            metaOf(it.file).delete()
        }
        return Entry(id, role, identity, File.createTempFile("media_", ".part", directory))
            .also { entries[key] = it }
    }

    @Synchronized
    fun find(id: String, role: String): Entry? = entries[id to role] ?: retired[id to role]

    @Synchronized
    fun isLive(entry: Entry): Boolean = entries[entry.id to entry.role] === entry

    /** Drop partial files that no queued, paused or failed download owns any more. */
    @Synchronized
    fun retainOnly(ids: Set<String>) {
        entries.keys.map { it.first }.distinct().filter { it !in ids }.forEach { remove(it) }
    }

    @Synchronized
    fun remove(id: String) {
        val keys = entries.keys.filter { it.first == id }
        keys.forEach { key ->
            val entry = entries.remove(key) ?: return@forEach
            metaOf(entry.file).delete()
            if (entry.held) {
                retired.put(key, entry)?.file?.delete()
            } else {
                entry.file.delete()
            }
        }
    }

    companion object {
        const val SCHEME = "jodxpart"

        @Volatile
        var active: DownloadCheckpoints? = null
            private set

        fun uri(id: String, role: String): Uri =
            Uri.Builder().scheme(SCHEME).authority("media").appendPath(id).appendPath(role).build()

        /** True once there is a partial file that a player can start on. */
        fun has(id: String, role: String): Boolean = active?.find(id, role) != null
    }
}
