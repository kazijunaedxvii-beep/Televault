package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.database.CloudDatabase
import com.example.search.index.ContentSearchRepository
import com.example.search.index.ContentSearchScope
import com.example.search.index.DetectedObjectLabel
import com.example.search.index.ObjectLabelSynonyms
import com.example.search.index.SearchIndexEntryEntity
import com.example.search.index.SearchIndexSourceKind
import com.example.search.index.SearchIndexStateEntity
import com.example.search.index.SearchIndexStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 2 unit tests for On-Device Object Search:
 * - Strict >= 0.70 confidence filtering, case-insensitive dedupe, and descending sort
 * - Multi-word label synonym lookup, English + Bangla synonyms, and reverse lookup
 * - Room FTS4 `unicode61` scope filtering (`ALL` / `TEXT` / `OBJECTS`) and synonym matching
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ObjectSearchPhase2Test {

    @Test
    fun filterConfidentLabels_enforces070ThresholdDeduplicatesAndSorts() {
        val raw = listOf(
            DetectedObjectLabel("Dog", 0.69f),
            DetectedObjectLabel("cat", 0.72f),
            DetectedObjectLabel("Cat", 0.88f),
            DetectedObjectLabel("Car", 0.70f),
            DetectedObjectLabel("   ", 0.99f),
            DetectedObjectLabel("Tree", 0.94f)
        )
        val filtered = ObjectLabelSynonyms.filterConfidentLabels(raw)
        assertEquals(3, filtered.size)
        assertEquals("Tree", filtered[0].text)
        assertEquals(0.94f, filtered[0].confidence, 0.001f)
        assertEquals("Cat", filtered[1].text)
        assertEquals(0.88f, filtered[1].confidence, 0.001f)
        assertEquals("Car", filtered[2].text)
        assertEquals(0.70f, filtered[2].confidence, 0.001f)
    }

    @Test
    fun synonyms_supportMultiWordLabelsEnglishBanglaAndReverseLookup() {
        val sportsCarSyns = ObjectLabelSynonyms.synonymsForLabel("Sports car")
        assertTrue(sportsCarSyns.contains("auto"))
        assertTrue(sportsCarSyns.contains("vehicle"))
        assertTrue(sportsCarSyns.contains("গাড়ি"))

        val indexedText = ObjectLabelSynonyms.buildIndexedLabelText(
            listOf(DetectedObjectLabel("Dog", 0.92f))
        )
        assertTrue(indexedText.startsWith("Dog (92%)"))
        assertTrue(indexedText.contains("puppy"))
        assertTrue(indexedText.contains("কুকুর"))

        val reverseEn = ObjectLabelSynonyms.expandQuerySynonyms("puppy")
        assertTrue(reverseEn.contains("puppy"))
        assertTrue(reverseEn.contains("dog"))

        val reverseBn = ObjectLabelSynonyms.expandQuerySynonyms("বিড়াল")
        assertTrue(reverseBn.contains("বিড়াল"))
        assertTrue(reverseBn.contains("cat"))
    }

    @Test
    fun repository_filtersAllTextAndObjectsScopesWithSynonyms() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.searchIndexDao()
            val repo = ContentSearchRepository(dao)

            // Image with BOTH OCR text and Object label (same sourceKey, pageNumber = 0)
            dao.replaceSourceEntriesAndState(
                sourceKey = "cloud_img_1",
                entries = listOf(
                    SearchIndexEntryEntity(
                        sourceKey = "cloud_img_1",
                        cloudInternalId = "img_1",
                        displayName = "park_photo.jpg",
                        mimeType = "image/jpeg",
                        sourceKind = SearchIndexSourceKind.OCR_TEXT,
                        pageNumber = 0,
                        languageTags = "latn",
                        extractedText = "Welcome to Central Dog Park",
                        indexedAt = 1_000L
                    ),
                    SearchIndexEntryEntity(
                        sourceKey = "cloud_img_1",
                        cloudInternalId = "img_1",
                        displayName = "park_photo.jpg",
                        mimeType = "image/jpeg",
                        sourceKind = SearchIndexSourceKind.OBJECT_LABEL,
                        pageNumber = 0,
                        languageTags = "latn,ben",
                        extractedText = ObjectLabelSynonyms.buildIndexedLabelText(
                            listOf(DetectedObjectLabel("Dog", 0.93f))
                        ),
                        indexedAt = 1_000L
                    )
                ),
                state = SearchIndexStateEntity(
                    sourceKey = "cloud_img_1",
                    sourceSignature = "sig_img_1|obj=1",
                    status = SearchIndexStatus.INDEXED,
                    pageCount = 1,
                    lastPageDone = 1,
                    hasBangla = true,
                    hasLatin = true,
                    updatedAt = 1_000L
                )
            )

            // Another image with only OBJECT_LABEL (stored without pre-expanded synonym to verify query-time expansion)
            dao.replaceSourceEntriesAndState(
                sourceKey = "cloud_img_2",
                entries = listOf(
                    SearchIndexEntryEntity(
                        sourceKey = "cloud_img_2",
                        cloudInternalId = "img_2",
                        displayName = "street.jpg",
                        mimeType = "image/jpeg",
                        sourceKind = SearchIndexSourceKind.OBJECT_LABEL,
                        pageNumber = 0,
                        languageTags = "latn",
                        extractedText = "Car (89%)",
                        indexedAt = 2_000L
                    )
                ),
                state = SearchIndexStateEntity(
                    sourceKey = "cloud_img_2",
                    sourceSignature = "sig_img_2|obj=1",
                    status = SearchIndexStatus.INDEXED,
                    pageCount = 1,
                    lastPageDone = 1,
                    hasLatin = true,
                    updatedAt = 2_000L
                )
            )

            // PDF text entry that mentions "dog"
            dao.replaceSourceEntriesAndState(
                sourceKey = "cloud_pdf_1",
                entries = listOf(
                    SearchIndexEntryEntity(
                        sourceKey = "cloud_pdf_1",
                        cloudInternalId = "pdf_1",
                        displayName = "vet_receipt.pdf",
                        mimeType = "application/pdf",
                        sourceKind = SearchIndexSourceKind.PDF_TEXT,
                        pageNumber = 1,
                        languageTags = "latn",
                        extractedText = "Annual dog vaccination receipt",
                        indexedAt = 3_000L
                    )
                ),
                state = SearchIndexStateEntity(
                    sourceKey = "cloud_pdf_1",
                    sourceSignature = "sig_pdf_1",
                    status = SearchIndexStatus.INDEXED,
                    pageCount = 1,
                    lastPageDone = 1,
                    hasLatin = true,
                    updatedAt = 3_000L
                )
            )

            // ALL returns OCR + OBJECT_LABEL + PDF_TEXT (3 hits)
            val allDog = repo.searchInsideFiles("dog", scope = ContentSearchScope.ALL)
            assertEquals(3, allDog.size)

            // TEXT excludes OBJECT_LABEL (2 hits: OCR_TEXT + PDF_TEXT)
            val textDog = repo.searchInsideFiles("dog", scope = ContentSearchScope.TEXT)
            assertEquals(2, textDog.size)
            assertFalse(textDog.any { it.sourceKind == SearchIndexSourceKind.OBJECT_LABEL })

            // OBJECTS returns strictly OBJECT_LABEL (1 hit)
            val objectDog = repo.searchInsideFiles("dog", scope = ContentSearchScope.OBJECTS)
            assertEquals(1, objectDog.size)
            assertEquals(SearchIndexSourceKind.OBJECT_LABEL, objectDog.first().sourceKind)
            assertEquals("img_1", objectDog.first().cloudInternalId)

            // Query-time synonym expansion matches "auto" -> "Car (89%)" on OBJECT_LABEL even without stored synonym
            val autoHits = repo.searchInsideFiles("auto", scope = ContentSearchScope.OBJECTS)
            assertEquals(1, autoHits.size)
            assertEquals("img_2", autoHits.first().cloudInternalId)
            assertTrue(autoHits.first().snippet.highlightRanges.isNotEmpty())

            // Bangla synonym search finds the indexed Dog photo
            val bnHits = repo.searchInsideFiles("কুকুর", scope = ContentSearchScope.OBJECTS)
            assertEquals(1, bnHits.size)
            assertEquals("img_1", bnHits.first().cloudInternalId)

            // TEXT scope does NOT expand object synonyms into PDF/OCR matches
            val textAuto = repo.searchInsideFiles("auto", scope = ContentSearchScope.TEXT)
            assertTrue(textAuto.isEmpty())

            // Multi-word synonym query requires every word group to match
            val mismatchedMulti = repo.searchInsideFiles("dog car", scope = ContentSearchScope.OBJECTS)
            assertTrue(mismatchedMulti.isEmpty())
        } finally {
            db.close()
        }
    }
}
