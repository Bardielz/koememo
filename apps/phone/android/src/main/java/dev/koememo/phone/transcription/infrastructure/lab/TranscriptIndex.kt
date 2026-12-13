package dev.koememo.phone.transcription.infrastructure.lab

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.koememo.phone.transcription.domain.TranscriptLine

/** Clip-relative offsets remain directly playable even when the watch omitted silence. */
internal data class TranscriptHit(val line: TranscriptLine, val score: Double)

internal class TranscriptIndex(context: Context) : SQLiteOpenHelper(context, "transcript-search-v1.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE document(session TEXT, engine TEXT, model TEXT, file TEXT, sha TEXT,
            start_ms INTEGER, end_ms INTEGER, text_sha TEXT, vector BLOB NOT NULL,
            PRIMARY KEY(session, engine, model, file, start_ms))""")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = error("不支持的索引版本")
    fun build(session: String, engine: String, model: TranscriptModel, lines: List<TranscriptLine>,
              encode: (String) -> ByteArray, progress: (Int) -> Unit, backend: TranscriptBackend = TranscriptBackend.CPU,
              sourceKey: (TranscriptLine) -> String = { it.clip.file.name }) {
        require(model.embedding)
        val db = writableDatabase
        val modelSpace = space(model, backend)
        val scope = arrayOf(session, engine, modelSpace)
        // A cancelled refresh rolls back, so an existing index is always a complete snapshot.
        db.beginTransaction()
        try {
            db.execSQL("CREATE TEMP TABLE IF NOT EXISTS seen(file TEXT, start_ms INTEGER, PRIMARY KEY(file,start_ms))")
            db.execSQL("DELETE FROM seen")
            db.execSQL("CREATE INDEX IF NOT EXISTS document_text ON document(session,engine,model,text_sha)")
            lines.forEachIndexed { index, line ->
                if (!line.clip.hashMismatch && line.text.isNotBlank()) {
                    val source = sourceKey(line)
                    val key = scope + arrayOf(source, line.start.toString())
                    val digest = stableDigest(line.text)
                    val fresh = db.rawQuery("""SELECT 1 FROM document WHERE session=? AND engine=? AND model=? AND file=?
                        AND start_ms=? AND sha=? AND end_ms=? AND text_sha=?""", key + arrayOf(line.clip.hash, line.end.toString(), digest)).use { it.moveToFirst() }
                    if (!fresh) {
                        // Embedding input has no timestamps. Reuse the vector, never the old playback anchor.
                        val cached = db.rawQuery("""SELECT vector FROM document WHERE session=? AND engine=?
                            AND model=? AND text_sha=? LIMIT 1""", scope + digest).use { rows ->
                            if (rows.moveToFirst()) rows.getBlob(0) else null
                        }
                        val vector = cached?.takeIf { runCatching { embeddingVector(it) }.isSuccess }
                            ?: encode("title: none | text: " + line.text).also { embeddingVector(it) }
                        db.insertOrThrowReplacing(ContentValues().apply {
                            put("session", session); put("engine", engine); put("model", modelSpace)
                            put("file", source); put("sha", line.clip.hash)
                            put("start_ms", line.start); put("end_ms", line.end); put("text_sha", digest); put("vector", vector)
                        })
                    }
                    db.execSQL("INSERT INTO seen VALUES(?,?)", arrayOf(source, line.start))
                }
                progress(index + 1)
            }
            db.execSQL("""DELETE FROM document WHERE session=? AND engine=? AND model=?
                AND NOT EXISTS(SELECT 1 FROM seen WHERE seen.file=document.file AND seen.start_ms=document.start_ms)""", scope)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    private fun space(model: TranscriptModel, backend: TranscriptBackend) =
        if (backend == TranscriptBackend.CPU) model.sha else model.sha + ":" + backend.name

    /** Existing rows carry both audio and text fingerprints. Resolve them against current text. */
    fun search(session: String, engine: String, model: TranscriptModel, backend: TranscriptBackend,
               lines: List<TranscriptLine>, query: String, encode: (String) -> ByteArray, limit: Int = 5,
               sourceKey: (TranscriptLine) -> String = { it.clip.file.name }): List<TranscriptHit> {
        require(model.embedding && limit in 1..50)
        if (query.isBlank() || lines.isEmpty()) return emptyList()
        val current = lines.filterNot { it.clip.hashMismatch }.associateBy { sourceKey(it) to it.start }
        val vector = embeddingVector(encode("task: search result | query: " + query.trim()))
        val rank = compareByDescending<TranscriptHit> { it.score }.thenBy { it.line.clip.file.name }.thenBy { it.line.start }
        val best = java.util.PriorityQueue(rank.reversed())
        readableDatabase.rawQuery("""SELECT file, start_ms, sha, end_ms, text_sha, vector FROM document
            WHERE session=? AND engine=? AND model=?""", arrayOf(session, engine, space(model, backend))).use { rows ->
            while (rows.moveToNext()) {
                val line = current[rows.getString(0) to rows.getInt(1)] ?: continue
                if (rows.getString(2) != line.clip.hash || rows.getInt(3) != line.end ||
                    rows.getString(4) != stableDigest(line.text)) continue
                val document = embeddingVector(rows.getBlob(5))
                val score = vector.indices.sumOf { vector[it].toDouble() * document[it] }
                best.add(TranscriptHit(line, score))
                if (best.size > limit) best.remove()
            }
        }
        return best.sortedWith(rank)
    }

    private fun SQLiteDatabase.insertOrThrowReplacing(values: ContentValues) {
        check(insertWithOnConflict("document", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) { "无法写入索引" }
    }
}
