package com.lagradost.quicknovel

import kotlin.math.roundToInt

/**
 * Converts a character offset in the current chapter into a continuous 0..1000
 * whole-book progress value. Keeping this independent of RecyclerView positions
 * avoids jumps when the reader replaces its bounded set of adapter rows.
 */
internal fun calculateReaderProgress(
    chapterIndex: Int,
    chapterCount: Int,
    characterPosition: Int,
    chapterLength: Int,
): Int {
    if (chapterCount <= 0) return 0

    val safeChapterIndex = chapterIndex.coerceIn(0, chapterCount - 1)
    val chapterFraction = if (chapterLength <= 0) {
        0f
    } else {
        characterPosition.coerceIn(0, chapterLength).toFloat() / chapterLength.toFloat()
    }
    val bookFraction = (safeChapterIndex + chapterFraction) / chapterCount.toFloat()
    return (bookFraction * 1000f).roundToInt().coerceIn(0, 1000)
}

/**
 * Resolves the whole-book progress value using viewport top position during normal scrolling,
 * and advances to the end of the visible chapter when the reader cannot scroll down further
 * (e.g., short chapters or the bottom of the final chapter).
 */
internal fun resolveEffectiveReaderProgress(
    topChapterIndex: Int,
    topCharacterPosition: Int,
    topChapterLength: Int,
    bottomChapterIndex: Int?,
    bottomChapterLength: Int,
    chapterCount: Int,
    canScrollDown: Boolean,
    hasLaterRenderedChapter: Boolean = false,
): Int {
    if (!canScrollDown && bottomChapterIndex != null && !hasLaterRenderedChapter) {
        return calculateReaderProgress(
            chapterIndex = bottomChapterIndex,
            chapterCount = chapterCount,
            characterPosition = bottomChapterLength,
            chapterLength = bottomChapterLength,
        )
    }
    return calculateReaderProgress(
        chapterIndex = topChapterIndex,
        chapterCount = chapterCount,
        characterPosition = topCharacterPosition,
        chapterLength = topChapterLength,
    )
}

internal fun resolveActiveProgressChapterIndex(
    itemIndices: List<Int>,
    firstVisiblePosition: Int,
    fallbackChapterIndex: Int,
): Int {
    if (firstVisiblePosition !in itemIndices.indices) return fallbackChapterIndex
    return itemIndices[firstVisiblePosition]
}

/**
 * Computes NeoQN-style chapter reading progress in [0f, 1f] for the active chapter.
 * Returns null when the adapter does not currently contain items for the active chapter
 * so callers can preserve the last stable value across chapter-boundary list updates.
 */
internal fun calculateNeoQnChapterProgress(
    itemIndices: List<Int>,
    currentChapterIndex: Int,
    firstVisiblePosition: Int,
    lastVisiblePosition: Int,
    canScrollDown: Boolean,
    firstVisibleScrolledFraction: Float = 0f,
): Float? {
    if (itemIndices.isEmpty()) return 0f

    var firstPos = -1
    var lastPos = -1
    for (i in itemIndices.indices) {
        if (itemIndices[i] == currentChapterIndex) {
            if (firstPos == -1) firstPos = i
            lastPos = i
        } else if (firstPos != -1) {
            break
        }
    }
    if (firstPos == -1) return null

    if (!canScrollDown && lastVisiblePosition >= lastPos) {
        return 1f
    }

    val safeFirstVisible = firstVisiblePosition.coerceAtLeast(0)
    val safeLastVisible = lastVisiblePosition.coerceAtLeast(safeFirstVisible)
    val visibleCount = (safeLastVisible - safeFirstVisible).coerceAtLeast(0)
    val maxFirstVisible = (lastPos - visibleCount).coerceAtLeast(firstPos)
    val range = if (maxFirstVisible > firstPos) {
        (maxFirstVisible - firstPos).toFloat()
    } else {
        (lastPos - firstPos).coerceAtLeast(1).toFloat()
    }
    val subItemOffset = if (safeFirstVisible >= firstPos) {
        firstVisibleScrolledFraction.coerceIn(0f, 1f)
    } else {
        0f
    }
    return (((safeFirstVisible - firstPos) + subItemOffset) / range).coerceIn(0f, 1f)
}

internal fun calculateWholeBookReadingProgress(
    currentChapterIndex: Int,
    chapterCount: Int,
    withinChapterProgress: Float?,
): Float? {
    if (withinChapterProgress == null) return null
    if (chapterCount <= 0) return withinChapterProgress.coerceIn(0f, 1f)
    if (currentChapterIndex < 0) return 0f
    val safeIndex = currentChapterIndex.coerceIn(0, chapterCount - 1)
    val safeWithin = withinChapterProgress.coerceIn(0f, 1f)
    return ((safeIndex.toFloat() + safeWithin) / chapterCount.toFloat()).coerceIn(0f, 1f)
}

internal fun calculateProgressTrackBottomMargin(
    isOverlayVisible: Boolean,
    measuredOverlayHeight: Int,
    minOverlayHeight: Int,
    bottomInset: Int,
    progressGapPx: Int,
): Int {
    val safeBottom = bottomInset.coerceAtLeast(0)
    val safeGap = progressGapPx.coerceAtLeast(0)
    return if (isOverlayVisible) {
        val overlayHeight = maxOf(
            measuredOverlayHeight.coerceAtLeast(0),
            minOverlayHeight.coerceAtLeast(0) + safeBottom,
        )
        overlayHeight + safeGap
    } else {
        safeBottom + safeGap
    }
}

internal fun calculateReaderBottomOverlayHeight(
    isOverlayVisible: Boolean,
    measuredOverlayHeight: Int,
    minOverlayHeight: Int,
    bottomInset: Int,
    isProgressBarVisible: Boolean,
    progressExtraPaddingPx: Int,
    progressOnlyHeightPx: Int,
    topSafetyGapPx: Int = 0,
): Int {
    val safeBottom = bottomInset.coerceAtLeast(0)
    val safeGap = topSafetyGapPx.coerceAtLeast(0)
    val base = when {
        isOverlayVisible && isProgressBarVisible -> {
            val overlayHeight = maxOf(
                measuredOverlayHeight.coerceAtLeast(0),
                minOverlayHeight.coerceAtLeast(0) + safeBottom,
            )
            overlayHeight + progressExtraPaddingPx.coerceAtLeast(0)
        }
        isOverlayVisible -> {
            val minHeight = minOverlayHeight.coerceAtLeast(0) + safeBottom
            maxOf(measuredOverlayHeight.coerceAtLeast(0), minHeight)
        }
        isProgressBarVisible -> progressOnlyHeightPx.coerceAtLeast(0) + safeBottom
        else -> safeBottom
    }
    return if (isOverlayVisible || isProgressBarVisible) base + safeGap else base
}
