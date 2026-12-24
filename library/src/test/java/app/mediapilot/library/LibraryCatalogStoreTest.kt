package app.mediapilot.library

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryCatalogStoreTest {
    @Test fun versionOneCatalogMigratesExistingRowsToUnknown() {
        val context = org.robolectric.RuntimeEnvironment.getApplication() as Context
        context.deleteDatabase("mediapilot_library_catalog.db")
        val legacy = context.openOrCreateDatabase("mediapilot_library_catalog.db", Context.MODE_PRIVATE, null)
        legacy.execSQL(
            """CREATE TABLE library_catalog (
                id TEXT NOT NULL PRIMARY KEY, tmdb_id INTEGER, media_type TEXT NOT NULL,
                title TEXT NOT NULL, year INTEGER, relative_path TEXT NOT NULL,
                document_uri TEXT NOT NULL, volume_id TEXT, availability TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )""".trimIndent()
        )
        legacy.execSQL(
            """INSERT INTO library_catalog
                (id, tmdb_id, media_type, title, year, relative_path, document_uri, volume_id, availability, updated_at)
                VALUES ('movie:legacy', 7, 'movie', 'Legacy title', 2020, 'Legacy.mkv',
                'content://media/document/7', 'usb', 'AVAILABLE', 1)""".trimIndent()
        )
        legacy.version = 1
        legacy.close()

        val upgraded = LibraryCatalogStore(context)
        assertEquals(NsfwClassification.UNKNOWN, upgraded.get("movie:legacy")?.nsfwClassification)
        upgraded.close()
        context.deleteDatabase("mediapilot_library_catalog.db")
    }

    @Test fun nsfwClassificationDefaultsToUnknownAndPersistsAcrossReopen() {
        val context = org.robolectric.RuntimeEnvironment.getApplication() as Context
        context.deleteDatabase("mediapilot_library_catalog.db")
        val first = LibraryCatalogStore(context)
        first.upsert(
            LibraryCatalogItem(
                id = "movie:99", tmdbId = 99, mediaType = "movie", title = "Unclassified",
                year = 2024, relativePath = "Unclassified.mkv",
                documentUri = "content://media/document/99", volumeId = "usb"
            )
        )
        assertEquals(NsfwClassification.UNKNOWN, first.get("movie:99")?.nsfwClassification)
        assertTrue(first.updateNsfwClassification("movie:99", NsfwClassification.NSFW))
        first.close()

        val second = LibraryCatalogStore(context)
        assertEquals(NsfwClassification.NSFW, second.get("movie:99")?.nsfwClassification)
        assertTrue(second.updateNsfwClassification("movie:99", NsfwClassification.SAFE))
        assertEquals(NsfwClassification.SAFE, second.get("movie:99")?.nsfwClassification)
        second.close()
        context.deleteDatabase("mediapilot_library_catalog.db")
    }

    @Test fun upsertAndAvailabilitySurviveStoreReopen() {
        val context = org.robolectric.RuntimeEnvironment.getApplication() as Context
        context.deleteDatabase("mediapilot_library_catalog.db")
        val first = LibraryCatalogStore(context)
        first.upsert(
            LibraryCatalogItem(
                id = "movie:42", tmdbId = 42, mediaType = "movie", title = "Dune",
                year = 2021, relativePath = "Dune (2021)/Dune (2021).mkv",
                documentUri = "content://media/document/42", volumeId = "sd-card"
            )
        )
        first.close()

        val second = LibraryCatalogStore(context)
        val item = second.get("movie:42")
        assertNotNull(item)
        assertEquals("Dune", item?.title)
        assertEquals(CatalogAvailability.AVAILABLE, item?.availability)
        assertTrue(second.updateVolumeAvailability("sd-card", CatalogAvailability.STORAGE_OFFLINE) == 1)
        assertEquals(1, second.list(CatalogAvailability.STORAGE_OFFLINE).size)
        second.close()
        context.deleteDatabase("mediapilot_library_catalog.db")
    }
}
