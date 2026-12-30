package com.example.search.index

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

enum class ContentSearchScope(val label: String) {
    ALL("All"),
    TEXT("Text"),
    OBJECTS("Objects")
}

data class ContentSearchHit(
    val sourceKey: String,
    val cloudInternalId: String?,
    val localUniqueKey: String?,
    val displayName: String,
    val mimeType: String,
    val sourceKind: String,
    val pageNumber: Int, // 1-indexed for PDFs; 0 for single-page items
    val languageTags: String,
    val snippet: SearchSnippet
)

/**
 * Fast repository over Room's Unicode61 FTS4 index for searching inside PDFs, OCR'd images,
 * plain text documents, and on-device ML Kit object labels. Falls back to safe Unicode substring
 * lookup when a query contains Bangla script or partial combining marks so matches are never
 * silently missed.
 */
@Singleton
class ContentSearchRepository @Inject constructor(
    private val searchIndexDao: SearchIndexDao
) {
    fun observeIndexMeta(): Flow<SearchIndexMetaEntity?> = searchIndexDao.observeMeta()

    suspend fun searchInsideFiles(
        rawQuery: String,
        scope: ContentSearchScope = ContentSearchScope.ALL,
        limit: Int = 150
    ): List<ContentSearchHit> = withContext(Dispatchers.IO) {
        val trimmed = rawQuery.trim()
        if (trimmed.length < 2) return@withContext emptyList()

        val entriesById = LinkedHashMap<Long, SearchIndexEntryEntity>()
        val ftsQuery = SearchTextUtils.buildFtsMatchQuery(trimmed)
        if (ftsQuery.isNotEmpty()) {
            val ftsRows = runCatching {
                when (scope) {
                    ContentSearchScope.ALL -> searchIndexDao.searchFts(ftsQuery = ftsQuery, limit = limit)
                    ContentSearchScope.TEXT -> searchIndexDao.searchFtsExcludingKind(
                        ftsQuery = ftsQuery,
                        excludedKind = SearchIndexSourceKind.OBJECT_LABEL,
                        limit = limit
                    )
                    ContentSearchScope.OBJECTS -> searchIndexDao.searchFtsByKind(
                        ftsQuery = ftsQuery,
                        sourceKind = SearchIndexSourceKind.OBJECT_LABEL,
                        limit = limit
                    )
                }
            }.getOrDefault(emptyList())
            for (row in ftsRows) {
                entriesById[row.id] = row
            }
        }

        val baseTerms = SearchTextUtils.extractQueryTerms(trimmed)
        val termGroups: List<List<String>> = if (scope != ContentSearchScope.TEXT) {
            baseTerms.map { term -> ObjectLabelSynonyms.expandQuerySynonyms(term).ifEmpty { listOf(term) } }
        } else {
            emptyList()
        }
        val expandedTerms: List<String> = if (scope != ContentSearchScope.TEXT) {
            ObjectLabelSynonyms.expandQuerySynonyms(trimmed)
        } else {
            emptyList()
        }

        // Supplement with synonym-expanded FTS4 lookup over OBJECT_LABEL entries when searching Objects or All.
        if (scope != ContentSearchScope.TEXT && entriesById.size < limit && expandedTerms.size > baseTerms.size) {
            val orFtsQuery = buildFtsOrQuery(expandedTerms)
            if (orFtsQuery.isNotEmpty()) {
                val synonymRows = runCatching {
                    searchIndexDao.searchFtsByKind(
                        ftsQuery = orFtsQuery,
                        sourceKind = SearchIndexSourceKind.OBJECT_LABEL,
                        limit = limit
                    )
                }.getOrDefault(emptyList())
                for (row in synonymRows) {
                    if (entriesById.size >= limit) break
                    if (row.id !in entriesById &&
                        matchesAllSynonymGroups("${row.displayName} ${row.extractedText}", termGroups)
                    ) {
                        entriesById[row.id] = row
                    }
                }
            }
        }

        // Supplement with Unicode substring lookup for Bangla vowel signs or short infix terms.
        if (entriesById.size < limit && (SearchTextUtils.containsBanglaScript(trimmed) || entriesById.isEmpty())) {
            val longestTerm = baseTerms.maxByOrNull { it.length }
            if (!longestTerm.isNullOrBlank() && longestTerm.length >= 2) {
                val escaped = SearchTextUtils.escapeSqlLikePattern(longestTerm)
                val fallbackRows = runCatching {
                    when (scope) {
                        ContentSearchScope.ALL -> searchIndexDao.searchSubstringFallback(
                            escapedTerm = escaped,
                            limit = limit
                        )
                        ContentSearchScope.TEXT -> searchIndexDao.searchSubstringFallbackExcludingKind(
                            escapedTerm = escaped,
                            excludedKind = SearchIndexSourceKind.OBJECT_LABEL,
                            limit = limit
                        )
                        ContentSearchScope.OBJECTS -> searchIndexDao.searchSubstringFallbackByKind(
                            escapedTerm = escaped,
                            sourceKind = SearchIndexSourceKind.OBJECT_LABEL,
                            limit = limit
                        )
                    }
                }.getOrDefault(emptyList())
                for (row in fallbackRows) {
                    if (entriesById.size >= limit) break
                    if (row.id !in entriesById &&
                        SearchTextUtils.matchesAllTerms("${row.displayName} ${row.extractedText}", trimmed)
                    ) {
                        entriesById[row.id] = row
                    }
                }
            }
        }

        // Final Bangla/synonym substring fallback strictly on OBJECT_LABEL when still empty.
        if (scope != ContentSearchScope.TEXT && entriesById.size < limit && expandedTerms.size > baseTerms.size) {
            val lowerBase = baseTerms.mapTo(HashSet()) { it.lowercase(java.util.Locale.ROOT) }
            val extraTerms = expandedTerms
                .filter { it.length >= 2 && it.lowercase(java.util.Locale.ROOT) !in lowerBase }
                .take(8)
            for (extra in extraTerms) {
                if (entriesById.size >= limit) break
                val escaped = SearchTextUtils.escapeSqlLikePattern(extra)
                val extraRows = runCatching {
                    searchIndexDao.searchSubstringFallbackByKind(
                        escapedTerm = escaped,
                        sourceKind = SearchIndexSourceKind.OBJECT_LABEL,
                        limit = (limit - entriesById.size).coerceAtLeast(1)
                    )
                }.getOrDefault(emptyList())
                for (row in extraRows) {
                    if (entriesById.size >= limit) break
                    if (row.id !in entriesById &&
                        matchesAllSynonymGroups("${row.displayName} ${row.extractedText}", termGroups)
                    ) {
                        entriesById[row.id] = row
                    }
                }
            }
        }

        val hits = ArrayList<ContentSearchHit>(entriesById.size)
        for (entry in entriesById.values) {
            val snippet = buildHitSnippet(
                entry = entry,
                rawQuery = trimmed,
                expandedTerms = if (entry.sourceKind == SearchIndexSourceKind.OBJECT_LABEL) expandedTerms else emptyList()
            ) ?: continue
            hits.add(
                ContentSearchHit(
                    sourceKey = entry.sourceKey,
                    cloudInternalId = entry.cloudInternalId,
                    localUniqueKey = entry.localUniqueKey,
                    displayName = entry.displayName,
                    mimeType = entry.mimeType,
                    sourceKind = entry.sourceKind,
                    pageNumber = entry.pageNumber,
                    languageTags = entry.languageTags,
                    snippet = snippet
                )
            )
        }
        hits
    }

    private fun buildFtsOrQuery(terms: List<String>): String {
        val cleaned = terms
            .map { it.replace("\"", "").replace("*", "").replace("'", "").trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(java.util.Locale.ROOT) }
        if (cleaned.isEmpty()) return ""
        return cleaned.joinToString(" OR ") { "\"$it\"*" }
    }

    private fun matchesAllSynonymGroups(text: String, termGroups: List<List<String>>): Boolean {
        if (termGroups.isEmpty()) return true
        val lowered = text.lowercase(java.util.Locale.ROOT)
        return termGroups.all { group ->
            group.any { candidate -> lowered.contains(candidate.lowercase(java.util.Locale.ROOT)) }
        }
    }

    private fun buildHitSnippet(
        entry: SearchIndexEntryEntity,
        rawQuery: String,
        expandedTerms: List<String>
    ): SearchSnippet? {
        SearchTextUtils.buildSnippet(entry.extractedText, rawQuery)?.let { return it }
        if (expandedTerms.isNotEmpty()) {
            val loweredText = entry.extractedText.lowercase(java.util.Locale.ROOT)
            val matchedTerm = expandedTerms.firstOrNull { term ->
                loweredText.contains(term.lowercase(java.util.Locale.ROOT))
            }
            if (matchedTerm != null) {
                SearchTextUtils.buildSnippet(entry.extractedText, matchedTerm)?.let { return it }
            }
        }
        return SearchTextUtils.buildSnippet(entry.displayName, rawQuery)
    }

    suspend fun findMatchingPagesForCloudFile(
        cloudInternalId: String,
        rawQuery: String
    ): List<Int> = withContext(Dispatchers.IO) {
        if (cloudInternalId.isBlank() || rawQuery.isBlank()) return@withContext emptyList()
        val entries = runCatching {
            searchIndexDao.getEntriesForCloudFile(cloudInternalId)
        }.getOrDefault(emptyList())
        entries
            .filter { it.pageNumber > 0 && SearchTextUtils.matchesAllTerms(it.extractedText, rawQuery) }
            .map { it.pageNumber }
            .distinct()
            .sorted()
    }

    suspend fun clearAllIndexData() = withContext(Dispatchers.IO) {
        searchIndexDao.clearAll()
    }
}
