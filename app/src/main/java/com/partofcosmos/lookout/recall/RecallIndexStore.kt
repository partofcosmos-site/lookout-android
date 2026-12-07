package com.partofcosmos.lookout.recall

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Summary of a ring-buffer retention pruning pass.
 */
data class RecallPruneStats(
    val deletedRows: Int,
    val evictedChunkPaths: List<String>,
    val reclaimedBytes: Long,
    val remainingBytes: Long
)

/**
 * Snapshot of current Recall SQLite index & encrypted chunk storage footprint.
 */
data class RecallStorageStats(
    val frameCount: Long,
    val distinctChunkCount: Long,
    val totalChunkBytes: Long,
    val oldestTimestampMs: Long?,
    val newestTimestampMs: Long?
)

/**
 * Local-first SQLite FTS5 + WAL index store for Lookout Recall v3.1.
 *
 * Schema & runtime guarantees:
 * - WAL mode (`PRAGMA journal_mode=WAL`), `PRAGMA synchronous=NORMAL`, `PRAGMA busy_timeout=5000`,
 *   `PRAGMA temp_store = MEMORY`, `PRAGMA secure_delete = ON`, `PRAGMA trusted_schema = OFF`.
 * - External-content FTS5 virtual table kept in sync via SQLite triggers to avoid doubling OCR disk/RAM use.
 * - Indexes `(timestampMs, appPackage, windowTitle, ocrText, encryptedChunkPath, chunkSizeBytes)`.
 * - All user search queries pass through [sanitizeFtsQuery] (from `RecallModels.kt`) before `MATCH`.
 * - Enforces 24h / 500 MB ring-buffer retention pruning via [RecallRetentionConfig].
 * - `<40 MB` RAM hygiene: bounded 4 MB SQLite page cache (`cache_size=-4000`), `mmap_size=0`,
 *   8 MB WAL cap (`journal_size_limit`), bounded per-frame OCR length, and capped query page sizes.
 */
class RecallIndexStore(
    context: Context,
    dbName: String = DEFAULT_DB_NAME,
    private val retentionConfig: RecallRetentionConfig = RecallRetentionConfig()
) : SQLiteOpenHelper(context.applicationContext, dbName, null, DATABASE_VERSION) {

    private val writeLock = Any()

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        applyRuntimePragmas(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) {
            applyRuntimePragmas(db)
            enableFtsSecureDelete(db)
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_FRAMES (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_TIMESTAMP_MS INTEGER NOT NULL,
                $COL_APP_PACKAGE TEXT NOT NULL,
                $COL_APP_LABEL TEXT NOT NULL DEFAULT '',
                $COL_WINDOW_TITLE TEXT NOT NULL DEFAULT '',
                $COL_OCR_TEXT TEXT NOT NULL,
                $COL_ENCRYPTED_CHUNK_PATH TEXT NOT NULL,
                $COL_CHUNK_SIZE_BYTES INTEGER NOT NULL DEFAULT 0,
                $COL_SEGMENT_ID TEXT NOT NULL DEFAULT '',
                $COL_OFFSET_MS INTEGER NOT NULL DEFAULT 0,
                $COL_DHASH INTEGER NOT NULL DEFAULT 0,
                $COL_REDACTED INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_recall_frames_ts ON $TABLE_FRAMES($COL_TIMESTAMP_MS)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_recall_frames_pkg_ts ON $TABLE_FRAMES($COL_APP_PACKAGE, $COL_TIMESTAMP_MS)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_recall_frames_chunk ON $TABLE_FRAMES($COL_ENCRYPTED_CHUNK_PATH)"
        )

        db.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FRAMES_FTS USING fts5(
                $COL_APP_PACKAGE,
                $COL_WINDOW_TITLE,
                $COL_OCR_TEXT,
                content='$TABLE_FRAMES',
                content_rowid='$COL_ID',
                tokenize='unicode61 remove_diacritics 2'
            )
            """.trimIndent()
        )

        enableFtsSecureDelete(db)

        db.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS trg_recall_frames_ai AFTER INSERT ON $TABLE_FRAMES BEGIN
                INSERT INTO $TABLE_FRAMES_FTS(rowid, $COL_APP_PACKAGE, $COL_WINDOW_TITLE, $COL_OCR_TEXT)
                VALUES (new.$COL_ID, new.$COL_APP_PACKAGE, new.$COL_WINDOW_TITLE, new.$COL_OCR_TEXT);
            END
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS trg_recall_frames_ad AFTER DELETE ON $TABLE_FRAMES BEGIN
                INSERT INTO $TABLE_FRAMES_FTS($TABLE_FRAMES_FTS, rowid, $COL_APP_PACKAGE, $COL_WINDOW_TITLE, $COL_OCR_TEXT)
                VALUES ('delete', old.$COL_ID, old.$COL_APP_PACKAGE, old.$COL_WINDOW_TITLE, old.$COL_OCR_TEXT);
            END
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS trg_recall_frames_au AFTER UPDATE ON $TABLE_FRAMES BEGIN
                INSERT INTO $TABLE_FRAMES_FTS($TABLE_FRAMES_FTS, rowid, $COL_APP_PACKAGE, $COL_WINDOW_TITLE, $COL_OCR_TEXT)
                VALUES ('delete', old.$COL_ID, old.$COL_APP_PACKAGE, old.$COL_WINDOW_TITLE, old.$COL_OCR_TEXT);
                INSERT INTO $TABLE_FRAMES_FTS(rowid, $COL_APP_PACKAGE, $COL_WINDOW_TITLE, $COL_OCR_TEXT)
                VALUES (new.$COL_ID, new.$COL_APP_PACKAGE, new.$COL_WINDOW_TITLE, new.$COL_OCR_TEXT);
            END
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial v1 schema; future migrations will preserve existing index data.
    }

    /**
     * Inserts a single already-redacted frame into the SQLite store and FTS5 index.
     *
     * Callers MUST run [RecallPrivacyRedactor.evaluateAndRedact] before calling this method.
     */
    fun insertFrame(
        timestampMs: Long,
        appPackage: String,
        windowTitle: String,
        ocrText: String,
        encryptedChunkPath: String,
        chunkSizeBytes: Long,
        appLabel: String = "",
        segmentId: String = "",
        offsetMs: Long = 0L,
        dhash: Long = 0L,
        redacted: Boolean = false
    ): Long = synchronized(writeLock) {
        require(appPackage.isNotBlank()) { "appPackage must not be blank" }
        require(encryptedChunkPath.isNotBlank()) { "encryptedChunkPath must not be blank" }

        val boundedOcr = if (ocrText.length > MAX_OCR_TEXT_CHARS) {
            ocrText.substring(0, MAX_OCR_TEXT_CHARS)
        } else {
            ocrText
        }
        val boundedTitle = if (windowTitle.length > MAX_WINDOW_TITLE_CHARS) {
            windowTitle.substring(0, MAX_WINDOW_TITLE_CHARS)
        } else {
            windowTitle
        }

        val values = ContentValues(11).apply {
            put(COL_TIMESTAMP_MS, timestampMs)
            put(COL_APP_PACKAGE, appPackage)
            put(COL_APP_LABEL, appLabel)
            put(COL_WINDOW_TITLE, boundedTitle)
            put(COL_OCR_TEXT, boundedOcr)
            put(COL_ENCRYPTED_CHUNK_PATH, encryptedChunkPath)
            put(COL_CHUNK_SIZE_BYTES, chunkSizeBytes.coerceAtLeast(0L))
            put(COL_SEGMENT_ID, segmentId.ifBlank { encryptedChunkPath })
            put(COL_OFFSET_MS, offsetMs.coerceAtLeast(0L))
            put(COL_DHASH, dhash)
            put(COL_REDACTED, if (redacted) 1 else 0)
        }

        writableDatabase.insertOrThrow(TABLE_FRAMES, null, values)
    }

    /**
     * Convenience overload accepting a [RecallFrameRecord] alongside its encrypted vault chunk metadata.
     */
    fun insertFrame(
        record: RecallFrameRecord,
        encryptedChunkPath: String,
        chunkSizeBytes: Long
    ): Long {
        return insertFrame(
            timestampMs = record.timestampMs,
            appPackage = record.packageName,
            windowTitle = record.windowTitle,
            ocrText = record.ocrText,
            encryptedChunkPath = encryptedChunkPath,
            chunkSizeBytes = chunkSizeBytes,
            appLabel = record.appLabel,
            segmentId = record.segmentId,
            offsetMs = record.offsetMs,
            dhash = record.dhash,
            redacted = record.redacted
        )
    }

    /**
     * Executes a sanitized FTS5 `MATCH` query (via [sanitizeFtsQuery]) ranked by BM25 relevance.
     */
    fun search(
        rawQuery: String,
        limit: Int = DEFAULT_SEARCH_LIMIT,
        appPackageFilter: String? = null,
        sinceTimestampMs: Long? = null,
        untilTimestampMs: Long? = null
    ): List<RecallSearchHit> {
        val sanitized = sanitizeFtsQuery(rawQuery)
        if (sanitized.isEmpty()) return emptyList()

        val clampedLimit = limit.coerceIn(1, MAX_SEARCH_LIMIT)
        val args = ArrayList<String>(5)
        args.add(sanitized)

        val whereBuilder = StringBuilder("WHERE $TABLE_FRAMES_FTS MATCH ?")
        if (!appPackageFilter.isNullOrBlank()) {
            whereBuilder.append(" AND f.$COL_APP_PACKAGE = ?")
            args.add(appPackageFilter.trim())
        }
        if (sinceTimestampMs != null) {
            whereBuilder.append(" AND f.$COL_TIMESTAMP_MS >= ?")
            args.add(sinceTimestampMs.toString())
        }
        if (untilTimestampMs != null) {
            whereBuilder.append(" AND f.$COL_TIMESTAMP_MS <= ?")
            args.add(untilTimestampMs.toString())
        }
        args.add(clampedLimit.toString())

        val sql = """
            SELECT
                f.$COL_ID,
                f.$COL_TIMESTAMP_MS,
                f.$COL_APP_PACKAGE,
                f.$COL_APP_LABEL,
                snippet($TABLE_FRAMES_FTS, 2, '[', ']', '...', 16) AS match_snippet,
                f.$COL_SEGMENT_ID,
                f.$COL_OFFSET_MS,
                bm25($TABLE_FRAMES_FTS) AS rank_score
            FROM $TABLE_FRAMES_FTS
            JOIN $TABLE_FRAMES f ON f.$COL_ID = $TABLE_FRAMES_FTS.rowid
            $whereBuilder
            ORDER BY rank_score ASC, f.$COL_TIMESTAMP_MS DESC
            LIMIT ?
        """.trimIndent()

        val results = ArrayList<RecallSearchHit>(minOf(clampedLimit, 32))
        readableDatabase.rawQuery(sql, args.toTypedArray()).use { cursor ->
            while (cursor.moveToNext()) {
                results.add(
                    RecallSearchHit(
                        frameId = cursor.getLong(0),
                        timestampMs = cursor.getLong(1),
                        packageName = cursor.getString(2),
                        appLabel = cursor.getString(3),
                        snippet = cursor.getString(4).orEmpty(),
                        segmentId = cursor.getString(5),
                        offsetMs = cursor.getLong(6),
                        rankScore = cursor.getDouble(7)
                    )
                )
            }
        }
        return results
    }

    /**
     * Resolves the encrypted vault chunk path for a previously returned [frameId].
     */
    fun getEncryptedChunkPath(frameId: Long): String? {
        readableDatabase.rawQuery(
            "SELECT $COL_ENCRYPTED_CHUNK_PATH FROM $TABLE_FRAMES WHERE $COL_ID = ? LIMIT 1",
            arrayOf(frameId.toString())
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    /**
     * Lists recent indexed frames in reverse chronological order with bounded page size.
     */
    fun listRecentFrames(
        limit: Int = DEFAULT_SEARCH_LIMIT,
        beforeTimestampMs: Long? = null
    ): List<RecallFrameRecord> {
        val clampedLimit = limit.coerceIn(1, MAX_SEARCH_LIMIT)
        val sql: String
        val args: Array<String>
        if (beforeTimestampMs != null) {
            sql = """
                SELECT $COL_ID, $COL_TIMESTAMP_MS, $COL_APP_PACKAGE, $COL_APP_LABEL,
                       $COL_WINDOW_TITLE, $COL_OCR_TEXT, $COL_SEGMENT_ID, $COL_OFFSET_MS,
                       $COL_DHASH, $COL_REDACTED
                FROM $TABLE_FRAMES
                WHERE $COL_TIMESTAMP_MS < ?
                ORDER BY $COL_TIMESTAMP_MS DESC
                LIMIT ?
            """.trimIndent()
            args = arrayOf(beforeTimestampMs.toString(), clampedLimit.toString())
        } else {
            sql = """
                SELECT $COL_ID, $COL_TIMESTAMP_MS, $COL_APP_PACKAGE, $COL_APP_LABEL,
                       $COL_WINDOW_TITLE, $COL_OCR_TEXT, $COL_SEGMENT_ID, $COL_OFFSET_MS,
                       $COL_DHASH, $COL_REDACTED
                FROM $TABLE_FRAMES
                ORDER BY $COL_TIMESTAMP_MS DESC
                LIMIT ?
            """.trimIndent()
            args = arrayOf(clampedLimit.toString())
        }

        val records = ArrayList<RecallFrameRecord>(minOf(clampedLimit, 32))
        readableDatabase.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                records.add(cursorToFrameRecord(cursor))
            }
        }
        return records
    }

    /**
     * Enforces the 24h / 500 MB ring-buffer retention policy defined by [retentionConfig].
     *
     * 1. Evicts all frames older than `nowMs - maxAgeMs`.
     * 2. Groups remaining encrypted chunks and uses [RecallRetentionConfig.selectSegmentsToEvict]
     *    to evict oldest chunks until retained bytes + [incomingBytes] <= `maxStorageBytes`.
     * 3. Invokes [onChunkEvicted] outside the SQLite transaction for each orphaned chunk path so
     *    callers can securely shred the underlying encrypted file (e.g. via `RecallVaultCrypto.shredFile`).
     */
    fun pruneRetention(
        nowMs: Long = System.currentTimeMillis(),
        incomingBytes: Long = 0L,
        onChunkEvicted: ((encryptedChunkPath: String) -> Unit)? = null
    ): RecallPruneStats {
        val evictedPaths = LinkedHashSet<String>()
        var deletedRows = 0
        var reclaimedBytes = 0L
        var remainingBytes = 0L

        synchronized(writeLock) {
            val db = writableDatabase
            val cutoffMs = retentionConfig.cutoffTimestampMs(nowMs)

            db.beginTransaction()
            try {
                // Capture all chunks before age pruning to identify any chunks orphaned by age deletion.
                val chunksBefore = loadChunkMetaMap(db)

                deletedRows += db.delete(
                    TABLE_FRAMES,
                    "$COL_TIMESTAMP_MS < ?",
                    arrayOf(cutoffMs.toString())
                )

                val chunksAfterAge = loadChunkMetaMap(db)
                for ((path, meta) in chunksBefore) {
                    if (path !in chunksAfterAge) {
                        evictedPaths.add(path)
                        reclaimedBytes += meta.sizeBytes
                    }
                }

                val toEvictForCap = retentionConfig.selectSegmentsToEvict(
                    segments = chunksAfterAge.values.toList(),
                    nowMs = nowMs,
                    incomingBytes = incomingBytes
                )

                for (victim in toEvictForCap) {
                    val path = victim.fileName
                    deletedRows += db.delete(
                        TABLE_FRAMES,
                        "$COL_ENCRYPTED_CHUNK_PATH = ?",
                        arrayOf(path)
                    )
                    if (evictedPaths.add(path)) {
                        reclaimedBytes += victim.sizeBytes
                    }
                }

                remainingBytes = chunksAfterAge.values
                    .asSequence()
                    .filter { it.fileName !in evictedPaths }
                    .sumOf { it.sizeBytes }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            if (deletedRows > 0) {
                execPragma(db, "PRAGMA wal_checkpoint(PASSIVE)")
            }
        }

        if (onChunkEvicted != null) {
            for (path in evictedPaths) {
                onChunkEvicted(path)
            }
        }

        return RecallPruneStats(
            deletedRows = deletedRows,
            evictedChunkPaths = evictedPaths.toList(),
            reclaimedBytes = reclaimedBytes,
            remainingBytes = remainingBytes
        )
    }

    /**
     * Returns aggregate frame count, distinct encrypted chunk count, and total tracked chunk bytes.
     */
    fun getStorageStats(): RecallStorageStats {
        val db = readableDatabase
        var frameCount = 0L
        var oldestTs: Long? = null
        var newestTs: Long? = null

        db.rawQuery(
            "SELECT COUNT(*), MIN($COL_TIMESTAMP_MS), MAX($COL_TIMESTAMP_MS) FROM $TABLE_FRAMES",
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                frameCount = cursor.getLong(0)
                if (!cursor.isNull(1)) oldestTs = cursor.getLong(1)
                if (!cursor.isNull(2)) newestTs = cursor.getLong(2)
            }
        }

        var distinctChunks = 0L
        var totalChunkBytes = 0L
        db.rawQuery(
            """
            SELECT COUNT(*), COALESCE(SUM(chunk_bytes), 0)
            FROM (
                SELECT $COL_ENCRYPTED_CHUNK_PATH, MAX($COL_CHUNK_SIZE_BYTES) AS chunk_bytes
                FROM $TABLE_FRAMES
                GROUP BY $COL_ENCRYPTED_CHUNK_PATH
            )
            """.trimIndent(),
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                distinctChunks = cursor.getLong(0)
                totalChunkBytes = cursor.getLong(1)
            }
        }

        return RecallStorageStats(
            frameCount = frameCount,
            distinctChunkCount = distinctChunks,
            totalChunkBytes = totalChunkBytes,
            oldestTimestampMs = oldestTs,
            newestTimestampMs = newestTs
        )
    }

    /**
     * Deletes all indexed frames (triggers clear FTS5) and returns every tracked encrypted chunk
     * path so the caller can shred the vault files.
     */
    fun clearAll(onChunkEvicted: ((encryptedChunkPath: String) -> Unit)? = null): List<String> {
        val allPaths = ArrayList<String>()
        synchronized(writeLock) {
            val db = writableDatabase
            db.beginTransaction()
            try {
                db.rawQuery(
                    "SELECT DISTINCT $COL_ENCRYPTED_CHUNK_PATH FROM $TABLE_FRAMES",
                    null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        allPaths.add(cursor.getString(0))
                    }
                }
                db.delete(TABLE_FRAMES, null, null)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            execPragma(db, "PRAGMA wal_checkpoint(TRUNCATE)")
        }

        if (onChunkEvicted != null) {
            for (path in allPaths) {
                onChunkEvicted(path)
            }
        }
        return allPaths
    }

    private fun loadChunkMetaMap(db: SQLiteDatabase): LinkedHashMap<String, RecallSegmentMeta> {
        val map = LinkedHashMap<String, RecallSegmentMeta>()
        val sql = """
            SELECT
                $COL_ENCRYPTED_CHUNK_PATH,
                MIN($COL_SEGMENT_ID),
                MIN($COL_TIMESTAMP_MS),
                MAX($COL_TIMESTAMP_MS),
                MAX($COL_CHUNK_SIZE_BYTES),
                COUNT(*)
            FROM $TABLE_FRAMES
            GROUP BY $COL_ENCRYPTED_CHUNK_PATH
            ORDER BY MIN($COL_TIMESTAMP_MS) ASC
        """.trimIndent()

        db.rawQuery(sql, null).use { cursor ->
            while (cursor.moveToNext()) {
                val chunkPath = cursor.getString(0)
                val segId = cursor.getString(1).ifBlank { chunkPath }
                val startTs = cursor.getLong(2)
                val endTs = cursor.getLong(3)
                val sizeBytes = cursor.getLong(4).coerceAtLeast(0L)
                val frameCount = cursor.getInt(5)
                map[chunkPath] = RecallSegmentMeta(
                    segmentId = segId,
                    fileName = chunkPath,
                    startTimestampMs = startTs,
                    endTimestampMs = endTs,
                    sizeBytes = sizeBytes,
                    frameCount = frameCount
                )
            }
        }
        return map
    }

    private fun cursorToFrameRecord(cursor: Cursor): RecallFrameRecord {
        return RecallFrameRecord(
            id = cursor.getLong(0),
            timestampMs = cursor.getLong(1),
            packageName = cursor.getString(2),
            appLabel = cursor.getString(3),
            windowTitle = cursor.getString(4),
            ocrText = cursor.getString(5),
            segmentId = cursor.getString(6),
            offsetMs = cursor.getLong(7),
            dhash = cursor.getLong(8),
            redacted = cursor.getInt(9) != 0
        )
    }

    private fun applyRuntimePragmas(db: SQLiteDatabase) {
        execPragma(db, "PRAGMA journal_mode=WAL")
        execPragma(db, "PRAGMA synchronous=NORMAL")
        execPragma(db, "PRAGMA busy_timeout=$BUSY_TIMEOUT_MS")
        execPragma(db, "PRAGMA foreign_keys=ON")
        execPragma(db, "PRAGMA temp_store = MEMORY")
        execPragma(db, "PRAGMA secure_delete = ON")
        execPragma(db, "PRAGMA trusted_schema = OFF")
        // <40 MB RAM hygiene: 4 MB SQLite page cache, disable mmap, cap WAL size at 8 MB.
        execPragma(db, "PRAGMA cache_size=$SQLITE_CACHE_SIZE_KIB")
        execPragma(db, "PRAGMA mmap_size=0")
        execPragma(db, "PRAGMA journal_size_limit=$WAL_SIZE_LIMIT_BYTES")
    }

    private fun enableFtsSecureDelete(db: SQLiteDatabase) {
        try {
            db.execSQL("INSERT INTO recall_frames_fts(recall_frames_fts, rank) VALUES('secure-delete', 1)")
        } catch (_: Exception) {
        }
    }

    private fun execPragma(db: SQLiteDatabase, pragmaSql: String) {
        db.rawQuery(pragmaSql, null).use { cursor ->
            cursor.moveToFirst()
        }
    }

    companion object {
        const val DEFAULT_DB_NAME: String = "lookout_recall_v31.db"
        const val DATABASE_VERSION: Int = 1

        const val TABLE_FRAMES: String = "recall_frames"
        const val TABLE_FRAMES_FTS: String = "recall_frames_fts"

        const val COL_ID: String = "id"
        const val COL_TIMESTAMP_MS: String = "timestamp_ms"
        const val COL_APP_PACKAGE: String = "app_package"
        const val COL_APP_LABEL: String = "app_label"
        const val COL_WINDOW_TITLE: String = "window_title"
        const val COL_OCR_TEXT: String = "ocr_text"
        const val COL_ENCRYPTED_CHUNK_PATH: String = "encrypted_chunk_path"
        const val COL_CHUNK_SIZE_BYTES: String = "chunk_size_bytes"
        const val COL_SEGMENT_ID: String = "segment_id"
        const val COL_OFFSET_MS: String = "offset_ms"
        const val COL_DHASH: String = "dhash"
        const val COL_REDACTED: String = "redacted"

        const val BUSY_TIMEOUT_MS: Int = 5_000
        const val DEFAULT_SEARCH_LIMIT: Int = 25
        const val MAX_SEARCH_LIMIT: Int = 100
        const val MAX_OCR_TEXT_CHARS: Int = 32_768
        const val MAX_WINDOW_TITLE_CHARS: Int = 512

        // Negative value instructs SQLite to cap page cache in KiB (~4 MB).
        private const val SQLITE_CACHE_SIZE_KIB: Int = -4_000
        private const val WAL_SIZE_LIMIT_BYTES: Long = 8L * 1024L * 1024L
    }
}
