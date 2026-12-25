package app.mediapilot.torrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeSnapshotValidationTest {
    @Test fun acceptsValidSnapshotForMatchingInfoHash() {
        assertTrue(resumeSnapshotMatchesTorrent(true, "ABCDEF012345", "abcdef012345"))
    }

    @Test fun rejectsSnapshotForDifferentTorrent() {
        assertFalse(resumeSnapshotMatchesTorrent(true, "111111111111", "abcdef012345"))
    }

    @Test fun rejectsInvalidOrMissingResumeMetadata() {
        assertFalse(resumeSnapshotMatchesTorrent(false, "abcdef012345", "abcdef012345"))
        assertFalse(resumeSnapshotMatchesTorrent(true, null, "abcdef012345"))
        assertFalse(resumeSnapshotMatchesTorrent(true, "", "abcdef012345"))
    }

    @Test fun restoreFailureKeyPrefersCanonicalTorrentIdentity() {
        assertEquals("abcdef012345", restoreFailureKey("old-entry-id", "ABCDEF012345"))
    }

    @Test fun restoreFailureKeyFallsBackToPersistedEntryId() {
        assertEquals("old-entry-id", restoreFailureKey("OLD-ENTRY-ID", null))
        assertEquals("old-entry-id", restoreFailureKey("OLD-ENTRY-ID", ""))
    }
}
