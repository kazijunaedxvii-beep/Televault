package com.example.search.index

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey

object SearchIndexSourceKind {
    const val OCR_TEXT = "OCR_TEXT"
    const val PDF_TEXT = "PDF_TEXT"
    const val TEXT_FILE = "TEXT_FILE"
    const val OBJECT_LABEL = "OBJECT_LABEL" // Reserved for Phase 2
}

object SearchIndexStatus {
    const val PENDING = "PENDING"
    const val INDEXED = "INDEXED"
    const val SKIPPED_CLOUD_ONLY = "SKIPPED_CLOUD_ONLY"
    const val UNSUPPORTED = "UNSUPPORTED"
    const val LOW_STORAGE = "LOW_STORAGE"
    const val FAILED = "FAILED"
}

/**
 * Stores extracted Unicode text (Latin + Bangla) per file/page so FTS4 search returns exact
 * page numbers and snippets within milliseconds.
 */
@Entity(
    tableName = "search_index_entries",
    indices = [
        Index(value = ["sourceKey"]),
        Index(value = ["cloudInternalId"]),
        Index(value = ["sourceKind", "pageNumber"])
    ]
)
data class SearchIndexEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sourceKey: String,
    val cloudInternalId: String? = null,
    val localUniqueKey: String? = null,
    val displayName: String,
    val mimeType: String,
    val sourceKind: String,
    val pageNumber: Int = 0, // 1-indexed for PDF pages; 0 for single-page images/text files
    val languageTags: String = "",
    val extractedText: String,
    val indexedAt: Long
)

/**
 * Room FTS4 virtual table backed by [SearchIndexEntryEntity] using SQLite's `unicode61` tokenizer
 * so both Latin and Bangla Unicode tokens index and query fast.
 */
@Fts4(
    contentEntity = SearchIndexEntryEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61
)
@Entity(tableName = "search_index_fts")
data class SearchIndexFtsEntity(
    @ColumnInfo(name = "displayName") val displayName: String,
    @ColumnInfo(name = "extractedText") val extractedText: String,
    @ColumnInfo(name = "sourceKind") val sourceKind: String
)

/**
 * Resumable per-file indexing checkpoint. Stores `lastPageDone` so interrupted large PDFs
 * pick up from the next unprocessed page rather than restarting from page 1.
 */
@Entity(
    tableName = "search_index_state",
    indices = [
        Index(value = ["status"])
    ]
)
data class SearchIndexStateEntity(
    @PrimaryKey val sourceKey: String,
    val sourceSignature: String,
    val contentHash: String = "",
    val status: String,
    val pageCount: Int = 0,
    val lastPageDone: Int = 0,
    val hasBangla: Boolean = false,
    val hasLatin: Boolean = false,
    val errorMessage: String? = null,
    val updatedAt: Long = 0L
)

/**
 * Single-row global progress/status summary observed by the Search UI.
 */
@Entity(tableName = "search_index_meta")
data class SearchIndexMetaEntity(
    @PrimaryKey val id: Int = 1,
    val totalCandidates: Int = 0,
    val indexedCount: Int = 0,
    val skippedCloudOnly: Int = 0,
    val failedCount: Int = 0,
    val isIndexing: Boolean = false,
    val currentFileName: String? = null,
    val lastError: String? = null,
    val lastCompletedAt: Long = 0L,
    val lastUpdatedAt: Long = 0L
)
