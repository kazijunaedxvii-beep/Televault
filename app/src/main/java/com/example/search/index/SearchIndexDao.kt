package com.example.search.index

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SearchIndexDao {

    @Query("SELECT * FROM search_index_meta WHERE id = 1")
    fun observeMeta(): Flow<SearchIndexMetaEntity?>

    @Query("SELECT * FROM search_index_meta WHERE id = 1")
    suspend fun getMeta(): SearchIndexMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMeta(meta: SearchIndexMetaEntity)

    @Query("SELECT * FROM search_index_state")
    suspend fun getAllStates(): List<SearchIndexStateEntity>

    @Query("SELECT * FROM search_index_state WHERE sourceKey = :sourceKey LIMIT 1")
    suspend fun getState(sourceKey: String): SearchIndexStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStates(states: List<SearchIndexStateEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertState(state: SearchIndexStateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntries(entries: List<SearchIndexEntryEntity>): List<Long>

    @Query("DELETE FROM search_index_entries WHERE sourceKey = :sourceKey")
    suspend fun deleteEntriesForSource(sourceKey: String)

    @Query("DELETE FROM search_index_entries WHERE sourceKey = :sourceKey AND pageNumber = :pageNumber")
    suspend fun deleteEntryForSourcePage(sourceKey: String, pageNumber: Int)

    @Query("DELETE FROM search_index_entries WHERE sourceKey IN (:sourceKeys)")
    suspend fun deleteEntriesForSources(sourceKeys: List<String>)

    @Query("DELETE FROM search_index_state WHERE sourceKey IN (:sourceKeys)")
    suspend fun deleteStatesForSources(sourceKeys: List<String>)

    @Query("SELECT COUNT(DISTINCT sourceKey) FROM search_index_entries")
    suspend fun countIndexedSources(): Int

    @Query("SELECT * FROM search_index_entries WHERE cloudInternalId = :internalId ORDER BY pageNumber ASC")
    suspend fun getEntriesForCloudFile(internalId: String): List<SearchIndexEntryEntity>

    @Query("SELECT * FROM search_index_entries WHERE sourceKey = :sourceKey ORDER BY pageNumber ASC")
    suspend fun getEntriesForSource(sourceKey: String): List<SearchIndexEntryEntity>

    /**
     * Fast Unicode61 FTS4 lookup returning ranked matching entries (capped at [limit]).
     */
    @Query(
        """
        SELECT e.* FROM search_index_entries e
        INNER JOIN search_index_fts f ON e.id = f.rowid
        WHERE search_index_fts MATCH :ftsQuery
        ORDER BY e.indexedAt DESC, e.pageNumber ASC
        LIMIT :limit
        """
    )
    suspend fun searchFts(ftsQuery: String, limit: Int = 200): List<SearchIndexEntryEntity>

    /**
     * Fallback Unicode substring lookup for partial Bangla matra/combining-mark queries
     * that a word-boundary tokenizer may split unexpectedly.
     */
    @Query(
        """
        SELECT * FROM search_index_entries
        WHERE extractedText LIKE '%' || :escapedTerm || '%' ESCAPE '\'
           OR displayName LIKE '%' || :escapedTerm || '%' ESCAPE '\'
        ORDER BY indexedAt DESC, pageNumber ASC
        LIMIT :limit
        """
    )
    suspend fun searchSubstringFallback(escapedTerm: String, limit: Int = 120): List<SearchIndexEntryEntity>

    @Query(
        """
        SELECT e.* FROM search_index_entries e
        INNER JOIN search_index_fts f ON e.id = f.rowid
        WHERE search_index_fts MATCH :ftsQuery
          AND e.sourceKind = :sourceKind
        ORDER BY e.indexedAt DESC, e.pageNumber ASC
        LIMIT :limit
        """
    )
    suspend fun searchFtsByKind(
        ftsQuery: String,
        sourceKind: String,
        limit: Int = 200
    ): List<SearchIndexEntryEntity>

    @Query(
        """
        SELECT e.* FROM search_index_entries e
        INNER JOIN search_index_fts f ON e.id = f.rowid
        WHERE search_index_fts MATCH :ftsQuery
          AND e.sourceKind != :excludedKind
        ORDER BY e.indexedAt DESC, e.pageNumber ASC
        LIMIT :limit
        """
    )
    suspend fun searchFtsExcludingKind(
        ftsQuery: String,
        excludedKind: String,
        limit: Int = 200
    ): List<SearchIndexEntryEntity>

    @Query(
        """
        SELECT * FROM search_index_entries
        WHERE sourceKind = :sourceKind
          AND (extractedText LIKE '%' || :escapedTerm || '%' ESCAPE '\'
            OR displayName LIKE '%' || :escapedTerm || '%' ESCAPE '\')
        ORDER BY indexedAt DESC, pageNumber ASC
        LIMIT :limit
        """
    )
    suspend fun searchSubstringFallbackByKind(
        escapedTerm: String,
        sourceKind: String,
        limit: Int = 120
    ): List<SearchIndexEntryEntity>

    @Query(
        """
        SELECT * FROM search_index_entries
        WHERE sourceKind != :excludedKind
          AND (extractedText LIKE '%' || :escapedTerm || '%' ESCAPE '\'
            OR displayName LIKE '%' || :escapedTerm || '%' ESCAPE '\')
        ORDER BY indexedAt DESC, pageNumber ASC
        LIMIT :limit
        """
    )
    suspend fun searchSubstringFallbackExcludingKind(
        escapedTerm: String,
        excludedKind: String,
        limit: Int = 120
    ): List<SearchIndexEntryEntity>

    @Query("SELECT * FROM search_index_entries ORDER BY indexedAt DESC LIMIT :limit")
    suspend fun getRecentEntries(limit: Int = 50): List<SearchIndexEntryEntity>

    @Transaction
    suspend fun replaceEntriesForPage(
        entry: SearchIndexEntryEntity,
        state: SearchIndexStateEntity
    ) {
        deleteEntryForSourcePage(entry.sourceKey, entry.pageNumber)
        insertEntries(listOf(entry))
        upsertState(state)
    }

    @Transaction
    suspend fun replaceSourceEntriesAndState(
        sourceKey: String,
        entries: List<SearchIndexEntryEntity>,
        state: SearchIndexStateEntity
    ) {
        deleteEntriesForSource(sourceKey)
        if (entries.isNotEmpty()) {
            insertEntries(entries)
        }
        upsertState(state)
    }

    @Transaction
    suspend fun deleteStaleSources(sourceKeys: List<String>) {
        if (sourceKeys.isEmpty()) return
        sourceKeys.chunked(200).forEach { chunk ->
            deleteEntriesForSources(chunk)
            deleteStatesForSources(chunk)
        }
    }

    @Transaction
    suspend fun clearAll() {
        deleteAllEntries()
        deleteAllStates()
        upsertMeta(SearchIndexMetaEntity())
    }

    @Query("DELETE FROM search_index_entries")
    suspend fun deleteAllEntries()

    @Query("DELETE FROM search_index_state")
    suspend fun deleteAllStates()
}
