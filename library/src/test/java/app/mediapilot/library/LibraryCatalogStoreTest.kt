package app.mediapilot.library

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryCatalogStoreTest {
    @Test fun upsertAndAvailabilitySurviveStoreReopen() {
        val context = ApplicationProvider.getApplicationContext<Context>()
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
