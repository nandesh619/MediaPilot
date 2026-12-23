package app.mediapilot.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafMediaPathValidationTest {
    @Test
    fun acceptsNestedRelativeLibraryPath() {
        assertEquals(
            listOf("Movies", "Example (2024)", "Example (2024).mkv"),
            SafMediaFileMover.validateRelativePath("Movies/Example (2024)/Example (2024).mkv")
        )
    }

    @Test
    fun rejectsAbsoluteAndEmptySegments() {
        assertNull(SafMediaFileMover.validateRelativePath("/Movies/Film.mkv"))
        assertNull(SafMediaFileMover.validateRelativePath("Movies/Film.mkv/"))
        assertNull(SafMediaFileMover.validateRelativePath("Movies//Film.mkv"))
    }

    @Test
    fun rejectsTraversalAndPlatformSeparators() {
        assertNull(SafMediaFileMover.validateRelativePath("../Film.mkv"))
        assertNull(SafMediaFileMover.validateRelativePath("Movies/../Film.mkv"))
        assertNull(SafMediaFileMover.validateRelativePath("Movies\\Film.mkv"))
    }

    @Test
    fun rejectsNullCharacters() {
        assertNull(SafMediaFileMover.validateRelativePath("Movies/Film\u0000.mkv"))
    }
}
