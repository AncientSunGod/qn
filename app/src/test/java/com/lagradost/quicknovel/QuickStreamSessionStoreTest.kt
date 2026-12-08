package com.lagradost.quicknovel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class QuickStreamSessionStoreTest {
    private fun sampleData(name: String) = QuickStreamData(
        meta = QuickStreamMetaData(
            author = "Test Author",
            name = name,
            apiName = "Test Provider",
        ),
        poster = null,
        data = mutableListOf(
            ChapterData(
                name = "Chapter 1",
                url = "https://example.com/chapter-1",
                dateOfRelease = null,
                views = null,
            )
        ),
    )

    @Test
    fun inProcessSessionReturnsTheExactManifestWithoutSerialization() {
        QuickStreamSessionStore.clearForTests()
        val data = sampleData("Session A")
        val id = QuickStreamSessionStore.create(data)

        assertSame(data, QuickStreamSessionStore.get(id))

        QuickStreamSessionStore.release(id)
        assertNull(QuickStreamSessionStore.get(id))
    }

    @Test
    fun sessionsAreIsolatedAndUseDifferentIds() {
        QuickStreamSessionStore.clearForTests()
        val first = sampleData("First")
        val second = sampleData("Second")

        val firstId = QuickStreamSessionStore.create(first)
        val secondId = QuickStreamSessionStore.create(second)

        assertNotEquals(firstId, secondId)
        assertSame(first, QuickStreamSessionStore.get(firstId))
        assertSame(second, QuickStreamSessionStore.get(secondId))

        QuickStreamSessionStore.release(firstId)
        assertNull(QuickStreamSessionStore.get(firstId))
        assertSame(second, QuickStreamSessionStore.get(secondId))
        QuickStreamSessionStore.release(secondId)
    }

    @Test
    fun emptyChapterManifestCannotStartAReaderSession() {
        QuickStreamSessionStore.clearForTests()
        val empty = sampleData("Empty").copy(data = mutableListOf())

        val failure = runCatching { QuickStreamSessionStore.create(empty) }.exceptionOrNull()
        assertEquals("Cannot open a QuickStream with no chapters.", failure?.message)
    }

    @Test
    fun diskBackedSessionRecoversAfterMemoryCacheEvictionAndDeletesOnRelease() {
        QuickStreamSessionStore.clearForTests()
        val dir = Files.createTempDirectory("quickstream-persist-test").toFile()
        try {
            val data = sampleData("Persisted Novel")
            val id = QuickStreamSessionStore.createInDirectory(data, dir)
            val diskFile = File(dir, "$id.json")
            assertTrue(diskFile.isFile)

            // Simulate process death by clearing the in-memory session cache.
            QuickStreamSessionStore.clearForTests()

            val restored = QuickStreamSessionStore.getFromDirectory(id, dir)
            assertNotNull(restored)
            assertEquals("Persisted Novel", restored?.meta?.name)
            assertEquals("Chapter 1", restored?.data?.single()?.name)
            assertEquals("https://example.com/chapter-1", restored?.data?.single()?.url)

            QuickStreamSessionStore.releaseFromDirectory(id, dir)
            assertFalse(diskFile.exists())
            assertNull(QuickStreamSessionStore.getFromDirectory(id, dir))
        } finally {
            QuickStreamSessionStore.clearForTests()
            dir.deleteRecursively()
        }
    }

    @Test
    fun diskSessionDirectoryPrunesEntriesBeyondMaxDiskLimit() {
        QuickStreamSessionStore.clearForTests()
        val dir = Files.createTempDirectory("quickstream-prune-test").toFile()
        try {
            val ids = (1..28).map { index ->
                QuickStreamSessionStore.createInDirectory(sampleData("Novel $index"), dir)
                    .also { id ->
                        // Ensure deterministic monotonic modification timestamps for pruning order.
                        File(dir, "$id.json").setLastModified(1_700_000_000_000L + index * 1000L)
                    }
            }
            val remainingFiles = dir.listFiles { file -> file.isFile && file.name.endsWith(".json") }.orEmpty()
            assertEquals(24, remainingFiles.size)

            // Oldest sessions should have been pruned; newest session remains recoverable.
            QuickStreamSessionStore.clearForTests()
            assertNotNull(QuickStreamSessionStore.getFromDirectory(ids.last(), dir))
        } finally {
            QuickStreamSessionStore.clearForTests()
            dir.deleteRecursively()
        }
    }
}
