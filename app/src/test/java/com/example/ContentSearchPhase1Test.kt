package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.database.CloudDatabase
import com.example.search.index.ContentSearchRepository
import com.example.search.index.SearchIndexEntryEntity
import com.example.search.index.SearchIndexSourceKind
import com.example.search.index.SearchIndexStateEntity
import com.example.search.index.SearchIndexStatus
import com.example.search.index.SearchTextUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 1 unit tests for Search Inside Files:
 * - Unicode FTS4 query sanitization, Bangla script detection, OCR merge, snippet highlighting
 * - Room FTS4 (`tokenize=unicode61`) insert, Latin + Bangla queries, update/delete sync
 * - Explicit MIGRATION_13_14 verification
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ContentSearchPhase1Test {

    @Test
    fun searchTextUtils_sanitizesFtsQueryAndDetectsScripts() {
        assertEquals("", SearchTextUtils.buildFtsMatchQuery("   \"***\" ---  "))
        assertEquals("\"invoice\"* \"2025\"*", SearchTextUtils.buildFtsMatchQuery("invoice: (2025) \"\""))
        assertEquals("\"ঢাকা\"* \"রিপোর্ট\"*", SearchTextUtils.buildFtsMatchQuery("ঢাকা রিপোর্ট"))

        assertTrue(SearchTextUtils.containsBanglaScript("বাংলাদেশ report"))
        assertFalse(SearchTextUtils.containsBanglaScript("English PDF 2025"))
        assertEquals("latn,ben", SearchTextUtils.detectLanguageTags("English বাংলা"))
        assertEquals("ben", SearchTextUtils.detectLanguageTags("শুধু বাংলা"))
        assertEquals("latn", SearchTextUtils.detectLanguageTags("Only Latin"))
    }

    @Test
    fun searchTextUtils_shouldRunBanglaAndMergeOcr() {
        assertFalse(SearchTextUtils.shouldRunBanglaOcr("", hasBanglaModel = false))
        assertTrue(SearchTextUtils.shouldRunBanglaOcr("abc", hasBanglaModel = true))
        assertFalse(SearchTextUtils.shouldRunBanglaOcr("This is a long enough English paragraph.", hasBanglaModel = true))
        assertTrue(
            SearchTextUtils.shouldRunBanglaOcr(
                "This is a long enough English paragraph.",
                hasBanglaModel = true,
                preferBangla = true
            )
        )

        // Pure Latin page: Tesseract `ben` noise without Bangla characters should not pollute output
        assertEquals(
            "Quarterly Revenue Report",
            SearchTextUtils.mergeOcrOutputs("Quarterly Revenue Report", "qwerty noisy")
        )
        // Mixed page: preserves both Latin and Bangla outputs
        val mixed = SearchTextUtils.mergeOcrOutputs("Invoice Total 5000", "মোট টাকা ৫০০০")
        assertTrue(mixed.contains("Invoice Total 5000"))
        assertTrue(mixed.contains("মোট টাকা ৫০০০"))
    }

    @Test
    fun searchTextUtils_buildsSnippetsWithExactHighlightRangesForLatinAndBangla() {
        val latin = "TeleVault stores your receipts and tax invoice securely in your private Telegram channel."
        val latinSnippet = SearchTextUtils.buildSnippet(latin, "invoice")
        assertNotNull(latinSnippet)
        assertTrue(latinSnippet!!.highlightRanges.isNotEmpty())
        val firstRange = latinSnippet.highlightRanges.first()
        assertEquals("invoice", latinSnippet.text.substring(firstRange))

        val bangla = "আমাদের মাসিক হিসাব বিবরণী এবং বিদ্যুৎ বিল সংরক্ষিত আছে।"
        val banglaSnippet = SearchTextUtils.buildSnippet(bangla, "বিদ্যুৎ")
        assertNotNull(banglaSnippet)
        assertTrue(banglaSnippet!!.highlightRanges.isNotEmpty())
        val bnRange = banglaSnippet.highlightRanges.first()
        assertEquals("বিদ্যুৎ", banglaSnippet.text.substring(bnRange))
    }

    @Test
    fun roomFts4_indexesAndSearchesLatinAndBanglaWithPageNumbers() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.searchIndexDao()
            val repo = ContentSearchRepository(dao)

            dao.replaceEntriesForPage(
                entry = SearchIndexEntryEntity(
                    sourceKey = "cloud_pdf_1",
                    cloudInternalId = "pdf_1",
                    displayName = "annual_report.pdf",
                    mimeType = "application/pdf",
                    sourceKind = SearchIndexSourceKind.PDF_TEXT,
                    pageNumber = 3,
                    languageTags = "latn",
                    extractedText = "Total consolidated revenue reached forty million dollars in Q4.",
                    indexedAt = 1_000L
                ),
                state = SearchIndexStateEntity(
                    sourceKey = "cloud_pdf_1",
                    sourceSignature = "sig1",
                    status = SearchIndexStatus.INDEXED,
                    pageCount = 5,
                    lastPageDone = 3,
                    hasLatin = true,
                    updatedAt = 1_000L
                )
            )
            dao.replaceEntriesForPage(
                entry = SearchIndexEntryEntity(
                    sourceKey = "cloud_pdf_2",
                    cloudInternalId = "pdf_2",
                    displayName = "notice_bn.pdf",
                    mimeType = "application/pdf",
                    sourceKind = SearchIndexSourceKind.PDF_TEXT,
                    pageNumber = 2,
                    languageTags = "ben",
                    extractedText = "আগামীকাল ঢাকা অফিসে জরুরি সভা অনুষ্ঠিত হবে।",
                    indexedAt = 2_000L
                ),
                state = SearchIndexStateEntity(
                    sourceKey = "cloud_pdf_2",
                    sourceSignature = "sig2",
                    status = SearchIndexStatus.INDEXED,
                    pageCount = 2,
                    lastPageDone = 2,
                    hasBangla = true,
                    updatedAt = 2_000L
                )
            )

            // Latin FTS hit returns exact page 3 & highlight
            val latinHits = repo.searchInsideFiles("consolidated")
            assertEquals(1, latinHits.size)
            assertEquals("pdf_1", latinHits.first().cloudInternalId)
            assertEquals(3, latinHits.first().pageNumber)
            assertTrue(latinHits.first().snippet.highlightRanges.isNotEmpty())

            // Bangla Unicode search returns exact page 2 & highlight
            val bnHits = repo.searchInsideFiles("ঢাকা")
            assertEquals(1, bnHits.size)
            assertEquals("pdf_2", bnHits.first().cloudInternalId)
            assertEquals(2, bnHits.first().pageNumber)
            assertTrue(bnHits.first().snippet.highlightRanges.isNotEmpty())

            // Partial/prefix matching works for both
            assertEquals(1, repo.searchInsideFiles("consolid").size)
            assertEquals(listOf(3), repo.findMatchingPagesForCloudFile("pdf_1", "revenue"))

            // Deleting stale source removes it from FTS index too
            dao.deleteStaleSources(listOf("cloud_pdf_1"))
            assertTrue(repo.searchInsideFiles("consolidated").isEmpty())
            assertEquals(1, repo.searchInsideFiles("ঢাকা").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration13To14_createsFtsAndStateTablesCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_13_14_test.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(13) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `audio_metadata_cache` (`fileId` TEXT NOT NULL PRIMARY KEY, `parserVersion` INTEGER NOT NULL DEFAULT 0)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            CloudDatabase.MIGRATION_13_14.migrate(db)

            // Verify insert triggers populate FTS4 table cleanly
            db.execSQL(
                "INSERT INTO `search_index_entries` " +
                    "(`sourceKey`,`cloudInternalId`,`localUniqueKey`,`displayName`,`mimeType`,`sourceKind`,`pageNumber`,`languageTags`,`extractedText`,`indexedAt`) " +
                    "VALUES ('s1','c1',NULL,'doc.pdf','application/pdf','PDF_TEXT',4,'latn,ben','Receipt বাংলা test',12345)"
            )
            db.query("SELECT rowid FROM search_index_fts WHERE search_index_fts MATCH 'Receipt'").use { cursor ->
                assertEquals(1, cursor.count)
            }
            db.query("SELECT rowid FROM search_index_fts WHERE search_index_fts MATCH 'বাংলা'").use { cursor ->
                assertEquals(1, cursor.count)
            }

            // Verify delete trigger removes row from FTS4
            db.execSQL("DELETE FROM `search_index_entries` WHERE `sourceKey` = 's1'")
            db.query("SELECT rowid FROM search_index_fts WHERE search_index_fts MATCH 'Receipt'").use { cursor ->
                assertEquals(0, cursor.count)
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }
}
