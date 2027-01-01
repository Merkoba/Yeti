package app.yeti.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.serialization.KSerializer
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Small facts live in SQLite; whole threads and articles are gzipped files, since they can be megabytes. */
class Store(context: Context) : SQLiteOpenHelper(context, "yeti.db", null, 2) {
    private val dir = File(context.filesDir, "offline").apply { mkdirs() }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE story(id INTEGER PRIMARY KEY, json TEXT NOT NULL, read_at INTEGER NOT NULL DEFAULT 0,
            saved_at INTEGER NOT NULL DEFAULT 0, hidden INTEGER NOT NULL DEFAULT 0, base_id INTEGER NOT NULL DEFAULT 0,
            max_id INTEGER NOT NULL DEFAULT 0, visited_at INTEGER NOT NULL DEFAULT 0, seen_count INTEGER NOT NULL DEFAULT -1,
            comment_pos INTEGER NOT NULL DEFAULT 0, article_pos INTEGER NOT NULL DEFAULT 0)""",
        )
        db.execSQL("CREATE INDEX story_read ON story(read_at)")
        db.execSQL("CREATE INDEX story_saved ON story(saved_at)")
        db.execSQL("CREATE TABLE voted(id INTEGER PRIMARY KEY)")
        db.execSQL("CREATE TABLE star(id INTEGER PRIMARY KEY)")
        db.execSQL(FOLD)
        db.execSQL("CREATE TABLE draft(key TEXT PRIMARY KEY, text TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { if (old < 2) db.execSQL(FOLD) }

    /** The comments you folded in a story. */
    fun folds(story: Long): Set<Long> = readableDatabase.rawQuery("SELECT ids FROM fold WHERE story=?", arrayOf("$story"))
        .use { c -> if (c.moveToFirst()) c.getString(0).split(',').mapNotNullTo(HashSet()) { it.toLongOrNull() } else emptySet() }

    fun setFolds(story: Long, ids: Collection<Long>) {
        if (ids.isEmpty()) writableDatabase.delete("fold", "story=?", arrayOf("$story"))
        else writableDatabase.execSQL("INSERT OR REPLACE INTO fold VALUES(?,?)", arrayOf<Any>(story, ids.joinToString(",")))
    }

    private companion object { const val FOLD = "CREATE TABLE fold(story INTEGER PRIMARY KEY, ids TEXT NOT NULL)" }

    // --- Story memory ----------------------------------------------------------------------

    private fun Cursor.memory() = Memory(
        story = json.decodeFromString(Story.serializer(), getString(1)),
        readAt = getLong(2), savedAt = getLong(3), hidden = getInt(4) == 1, baseId = getLong(5), maxId = getLong(6),
        visitedAt = getLong(7), seenCount = getInt(8), commentPos = getLong(9), articlePos = getInt(10),
    )

    private fun query(tail: String, vararg args: String): List<Memory> =
        readableDatabase.rawQuery("SELECT * FROM story $tail", args).use { c -> buildList { while (c.moveToNext()) add(c.memory()) } }

    fun memory(id: Long): Memory? = query("WHERE id=?", "$id").firstOrNull()

    fun memories(ids: Collection<Long>): Map<Long, Memory> =
        ids.chunked(500).flatMap { query("WHERE id IN (${it.joinToString(",")})") }.associateBy { it.story.id }

    fun saved(): List<Memory> = query("WHERE saved_at>0 ORDER BY saved_at DESC")
    fun history(): List<Memory> = query("WHERE read_at>0 ORDER BY read_at DESC LIMIT 500")

    @Synchronized
    fun update(story: Story, change: (Memory) -> Memory): Memory {
        val m = change(memory(story.id) ?: Memory(story))
        writableDatabase.insertWithOnConflict("story", null, ContentValues().apply {
            put("id", m.story.id); put("json", json.encodeToString(Story.serializer(), m.story))
            put("read_at", m.readAt); put("saved_at", m.savedAt); put("hidden", if (m.hidden) 1 else 0)
            put("base_id", m.baseId); put("max_id", m.maxId); put("visited_at", m.visitedAt)
            put("seen_count", m.seenCount); put("comment_pos", m.commentPos); put("article_pos", m.articlePos)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        return m
    }

    fun clearHistory() {
        writableDatabase.execSQL("DELETE FROM fold")
        writableDatabase.execSQL("DELETE FROM story WHERE saved_at=0 AND hidden=0")
        writableDatabase.execSQL("UPDATE story SET read_at=0")
    }

    private fun marks(table: String): Set<Long> = readableDatabase.rawQuery("SELECT id FROM $table", null)
        .use { c -> buildSet { while (c.moveToNext()) add(c.getLong(0)) } }

    private fun mark(table: String, id: Long, on: Boolean) =
        writableDatabase.execSQL(if (on) "INSERT OR IGNORE INTO $table VALUES(?)" else "DELETE FROM $table WHERE id=?", arrayOf(id))

    fun voted() = marks("voted")
    fun setVoted(id: Long, on: Boolean) = mark("voted", id, on)

    /** Job posts you've starred. */
    fun starred() = marks("star")
    fun setStarred(id: Long, on: Boolean) = mark("star", id, on)

    fun draft(key: String): String = readableDatabase.rawQuery("SELECT text FROM draft WHERE key=?", arrayOf(key))
        .use { if (it.moveToFirst()) it.getString(0) else "" }

    fun setDraft(key: String, text: String) {
        if (text.isBlank()) writableDatabase.delete("draft", "key=?", arrayOf(key))
        else writableDatabase.execSQL("INSERT OR REPLACE INTO draft VALUES(?,?)", arrayOf(key, text))
    }

    // --- Offline files ---------------------------------------------------------------------

    private fun file(kind: String, key: String): File {
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
        return File(dir, "$kind-$hash.gz")
    }

    fun <T> put(kind: String, key: String, s: KSerializer<T>, value: T) {
        val target = file(kind, key)
        val temp = File.createTempFile("write", null, dir)
        GZIPOutputStream(temp.outputStream()).bufferedWriter().use { it.write(json.encodeToString(s, value)) }
        if (!temp.renameTo(target)) temp.delete()
    }

    fun <T> get(kind: String, key: String, s: KSerializer<T>): T? {
        val f = file(kind, key).takeIf { it.exists() } ?: return null
        return runCatching { json.decodeFromString(s, GZIPInputStream(f.inputStream()).bufferedReader().use { it.readText() }) }.getOrNull()
    }

    fun has(kind: String, key: String) = file(kind, key).exists()
    fun offlineBytes(): Long = dir.listFiles().orEmpty().sumOf { it.length() }

    /** Drops old copies, never anything belonging to a saved story. */
    fun prune(olderThanDays: Int) {
        val keep = saved().flatMapTo(HashSet()) { m ->
            listOfNotNull(file("thread", "${m.story.id}").name, m.story.url?.let { file("article", it).name })
        }
        val cutoff = System.currentTimeMillis() - olderThanDays * 86_400_000L
        dir.listFiles().orEmpty().filter { it.name !in keep && it.lastModified() < cutoff }.forEach { it.delete() }
    }
}
