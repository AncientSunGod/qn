package com.lagradost.quicknovel.ui.download

import com.lagradost.quicknovel.downloader.BookDownloadStatus
import com.lagradost.quicknovel.ui.common.ImmutableDownloadState
import com.lagradost.quicknovel.ui.common.ImmutableSearchResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryCustomizationTest {
    private fun fakeNovel(
        id: Int,
        name: String,
        apiName: String = "FreeWebNovel",
        chapters: Int = 10,
        lastRead: Int = 0,
        downloadStatus: BookDownloadStatus? = null,
        totalDownloaded: Int = 0,
    ): ImmutableSearchResponse {
        val dlState = downloadStatus?.let {
            ImmutableDownloadState(
                downloadOffset = 0,
                downloadedChapters = java.util.BitSet().apply { if (totalDownloaded > 0) set(0, totalDownloaded) },
                downloadStatus = it,
                downloadedBytes = 0L,
                totalBytes = 0L,
            )
        }
        return ImmutableSearchResponse(
            name = name,
            apiName = apiName,
            url = "https://example.com/$id",
            id = id,
            visualTotalChapters = chapters,
            downloadState = dlState,
            timeOfCached = 1000L,
            lastChaptersRead = lastRead,
            chaptersRead = null,
        )
    }

    @Test
    fun displayModeCyclesListGridCompactInOrder() {
        assertEquals(LibraryDisplayMode.Grid, LibraryDisplayMode.List.next())
        assertEquals(LibraryDisplayMode.CompactGrid, LibraryDisplayMode.Grid.next())
        assertEquals(LibraryDisplayMode.List, LibraryDisplayMode.CompactGrid.next())
        assertEquals(LibraryDisplayMode.Grid, LibraryDisplayMode.from(999))
    }

    @Test
    fun customCategoryCrudAndMoveKeepDownloadsPinnedAtIndexZero() {
        var categories = LibraryCategoryDefaults.allSystemCategories

        categories = LibraryCategoryStoreHelper.addCategory(categories, "  Favorites  ")
        categories = LibraryCategoryStoreHelper.addCategory(categories, "Favorites") // duplicate ignored
        categories = LibraryCategoryStoreHelper.addCategory(categories, "Sci-Fi")

        val custom = categories.filter { !it.isSystem }
        assertEquals(2, custom.size)
        assertEquals("Favorites", custom[0].name)
        assertEquals("Sci-Fi", custom[1].name)

        // Rename custom category only
        val favId = custom[0].id
        categories = LibraryCategoryStoreHelper.renameCategory(categories, favId, "Top Picks")
        assertEquals("Top Picks", categories.first { it.id == favId }.name)
        categories = LibraryCategoryStoreHelper.renameCategory(categories, LibraryCategoryDefaults.DOWNLOADS_CATEGORY_ID, "Hacked")
        assertEquals("Downloads", categories.first().name)

        // Move custom category up and confirm Downloads stays pinned at index 0
        val sciFiId = custom[1].id
        categories = LibraryCategoryStoreHelper.moveCategory(categories, LibraryCategoryDefaults.DOWNLOADS_CATEGORY_ID, 2)
        assertEquals(LibraryCategoryDefaults.DOWNLOADS_CATEGORY_ID, categories.first().id)

        val beforeIndex = categories.indexOfFirst { it.id == sciFiId }
        categories = LibraryCategoryStoreHelper.moveCategory(categories, sciFiId, -1)
        assertEquals(beforeIndex - 1, categories.indexOfFirst { it.id == sciFiId })
        assertEquals(LibraryCategoryDefaults.DOWNLOADS_CATEGORY_ID, categories.first().id)

        // Delete removes category + its assignments
        var assignments = LibraryCategoryStoreHelper.setNovelCategoryMembership(
            assignments = emptyMap(),
            novelIds = listOf(11, 22),
            categoryId = favId,
            assigned = true,
        )
        assertEquals(setOf(11, 22), assignments[favId])

        val (afterDeleteCats, afterDeleteAssign) =
            LibraryCategoryStoreHelper.deleteCategory(categories, assignments, favId)
        assertFalse(afterDeleteCats.any { it.id == favId })
        assertFalse(afterDeleteAssign.containsKey(favId))
    }

    @Test
    fun categorySerializationAndOrderingRoundTripCorrectly() {
        var categories = LibraryCategoryDefaults.allSystemCategories
        categories = LibraryCategoryStoreHelper.addCategory(categories, "Wuxia")
        categories = LibraryCategoryStoreHelper.addCategory(categories, "LitRPG")
        val litId = categories.last().id
        categories = LibraryCategoryStoreHelper.moveCategory(categories, litId, -1)

        val customJson = LibraryCategoryStoreHelper.serializeCustomCategories(categories)
        val orderJson = LibraryCategoryStoreHelper.serializeOrder(categories)
        val restored = LibraryCategoryStoreHelper.mergeAndOrderCategories(customJson, orderJson)

        assertEquals(categories.map { it.id to it.name }, restored.map { it.id to it.name })
        assertEquals(LibraryCategoryDefaults.DOWNLOADS_CATEGORY_ID, restored.first().id)

        var assignments = emptyMap<Int, Set<Int>>()
        assignments = LibraryCategoryStoreHelper.setNovelCategoryMembership(assignments, listOf(1, 3, 5), litId, true)
        assignments = LibraryCategoryStoreHelper.setNovelCategoryMembership(assignments, listOf(3), litId, false)

        val assignJson = LibraryCategoryStoreHelper.serializeAssignments(assignments)
        val restoredAssign = LibraryCategoryStoreHelper.deserializeAssignments(assignJson)
        assertEquals(mapOf(litId to setOf(1, 5)), restoredAssign)
    }

    @Test
    fun quickAndSourceFiltersMatchUnreadDownloadingCompletedAndProvider() {
        val unreadNovel = fakeNovel(1, "Unread", apiName = "WTR-LAB", chapters = 20, lastRead = 5)
        val downloadingNovel = fakeNovel(
            2,
            "Downloading",
            apiName = "FenrirRealm",
            chapters = 20,
            lastRead = 2,
            downloadStatus = BookDownloadStatus.Downloading,
            totalDownloaded = 4,
        )
        val completedNovel = fakeNovel(
            3,
            "Completed",
            apiName = "FreeWebNovel",
            chapters = 10,
            lastRead = 10,
            downloadStatus = BookDownloadStatus.Done,
            totalDownloaded = 10,
        )

        val all = listOf(unreadNovel, downloadingNovel, completedNovel)
        assertEquals(3, LibraryCategoryStoreHelper.applyQuickAndSourceFilters(all, LibraryQuickFilter.All, null).size)
        assertEquals(
            listOf(unreadNovel, downloadingNovel),
            LibraryCategoryStoreHelper.applyQuickAndSourceFilters(all, LibraryQuickFilter.Unread, null),
        )
        assertEquals(listOf(downloadingNovel), LibraryCategoryStoreHelper.applyQuickAndSourceFilters(all, LibraryQuickFilter.Downloading, null))
        assertEquals(listOf(completedNovel), LibraryCategoryStoreHelper.applyQuickAndSourceFilters(all, LibraryQuickFilter.Completed, null))
        assertEquals(
            listOf(downloadingNovel),
            LibraryCategoryStoreHelper.applyQuickAndSourceFilters(all, LibraryQuickFilter.All, "FenrirRealm"),
        )
    }
}
