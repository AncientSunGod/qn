package com.lagradost.quicknovel

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderProgressTest {
    @Test
    fun progressUsesCharacterPositionWithinEachChapter() {
        assertEquals(0, calculateReaderProgress(0, 4, 0, 100))
        assertEquals(63, calculateReaderProgress(0, 4, 25, 100))
        assertEquals(250, calculateReaderProgress(1, 4, 0, 100))
        assertEquals(313, calculateReaderProgress(1, 4, 25, 100))
    }

    @Test
    fun progressIsContinuousAcrossChapterBoundaries() {
        val endOfFirstChapter = calculateReaderProgress(0, 2, 100, 100)
        val startOfSecondChapter = calculateReaderProgress(1, 2, 0, 100)
        assertEquals(500, endOfFirstChapter)
        assertEquals(endOfFirstChapter, startOfSecondChapter)
    }

    @Test
    fun progressClampsInvalidPositionsAndChapterIndexes() {
        assertEquals(0, calculateReaderProgress(-4, 5, -20, 100))
        assertEquals(1000, calculateReaderProgress(9, 5, 200, 100))
        assertEquals(0, calculateReaderProgress(0, 0, 50, 100))
        assertEquals(250, calculateReaderProgress(1, 4, 50, 0))
    }

    @Test
    fun effectiveProgressReachesBookEndWhenFinalChapterCannotScrollDown() {
        assertEquals(
            1000,
            resolveEffectiveReaderProgress(
                topChapterIndex = 2,
                topCharacterPosition = 400,
                topChapterLength = 1000,
                bottomChapterIndex = 2,
                bottomChapterLength = 1000,
                chapterCount = 3,
                canScrollDown = false,
                hasLaterRenderedChapter = false,
            ),
        )
    }

    @Test
    fun effectiveProgressAdvancesToCurrentChapterEndBeforeNextChapterAppends() {
        assertEquals(
            250,
            resolveEffectiveReaderProgress(
                topChapterIndex = 0,
                topCharacterPosition = 200,
                topChapterLength = 1000,
                bottomChapterIndex = 0,
                bottomChapterLength = 1000,
                chapterCount = 4,
                canScrollDown = false,
                hasLaterRenderedChapter = false,
            ),
        )
    }

    @Test
    fun effectiveProgressUsesTopPositionWhenScrollableOrNextChapterAlreadyRendered() {
        assertEquals(
            700,
            resolveEffectiveReaderProgress(
                topChapterIndex = 2,
                topCharacterPosition = 100,
                topChapterLength = 1000,
                bottomChapterIndex = 2,
                bottomChapterLength = 1000,
                chapterCount = 3,
                canScrollDown = true,
                hasLaterRenderedChapter = false,
            ),
        )
        assertEquals(
            300,
            resolveEffectiveReaderProgress(
                topChapterIndex = 1,
                topCharacterPosition = 200,
                topChapterLength = 1000,
                bottomChapterIndex = 2,
                bottomChapterLength = 1000,
                chapterCount = 4,
                canScrollDown = false,
                hasLaterRenderedChapter = true,
            ),
        )
    }

    @Test
    fun neoQnChapterProgressTracksCurrentChapterSmoothlyAndNeverResetsOnMissingFrame() {
        val items = listOf(0, 0, 1, 1, 1, 1, 1, 1, 2, 2)
        // Chapter 1 spans indices 2..7 (6 items)
        assertEquals(
            0f,
            calculateNeoQnChapterProgress(
                itemIndices = items,
                currentChapterIndex = 1,
                firstVisiblePosition = 2,
                lastVisiblePosition = 4,
                canScrollDown = true,
                firstVisibleScrolledFraction = 0f,
            )!!,
            0.001f,
        )
        val mid = calculateNeoQnChapterProgress(
            itemIndices = items,
            currentChapterIndex = 1,
            firstVisiblePosition = 3,
            lastVisiblePosition = 5,
            canScrollDown = true,
            firstVisibleScrolledFraction = 0.5f,
        )!!
        assertEquals(0.5f, mid, 0.001f)
        // Reaching bottom of chapter when cannot scroll down hits 1f
        assertEquals(
            1f,
            calculateNeoQnChapterProgress(
                itemIndices = items,
                currentChapterIndex = 1,
                firstVisiblePosition = 5,
                lastVisiblePosition = 7,
                canScrollDown = false,
                firstVisibleScrolledFraction = 0f,
            )!!,
            0.001f,
        )
        // Transition frame lacking current chapter returns null so caller preserves previous value
        assertEquals(
            null,
            calculateNeoQnChapterProgress(
                itemIndices = items,
                currentChapterIndex = 5,
                firstVisiblePosition = 0,
                lastVisiblePosition = 2,
                canScrollDown = true,
            ),
        )
    }

    @Test
    fun bottomOverlayInsetReservesProgressBarAndTopSafetyGap() {
        // Overlay (maxOf(110, 75+24)=110) + progress track padding (33) + top safety gap (18) = 161
        assertEquals(
            161,
            calculateReaderBottomOverlayHeight(
                isOverlayVisible = true,
                measuredOverlayHeight = 110,
                minOverlayHeight = 75,
                bottomInset = 24,
                isProgressBarVisible = true,
                progressExtraPaddingPx = 33,
                progressOnlyHeightPx = 42,
                topSafetyGapPx = 18,
            ),
        )

        // When progress bar is shown without clock/battery overlay, reserves progress bar + bottom inset + gap
        assertEquals(
            84,
            calculateReaderBottomOverlayHeight(
                isOverlayVisible = false,
                measuredOverlayHeight = 0,
                minOverlayHeight = 75,
                bottomInset = 24,
                isProgressBarVisible = true,
                progressExtraPaddingPx = 33,
                progressOnlyHeightPx = 42,
                topSafetyGapPx = 18,
            ),
        )

        // When both overlay and progress bar are hidden, reserves only bottom system inset without extra gap
        assertEquals(
            24,
            calculateReaderBottomOverlayHeight(
                isOverlayVisible = false,
                measuredOverlayHeight = 0,
                minOverlayHeight = 75,
                bottomInset = 24,
                isProgressBarVisible = false,
                progressExtraPaddingPx = 6,
                progressOnlyHeightPx = 42,
                topSafetyGapPx = 18,
            ),
        )
    }

    @Test
    fun wholeBookReadingProgressInterpolatesAcrossBookAndPreservesNullTransitions() {
        assertEquals(null, calculateWholeBookReadingProgress(0, 10, null))
        assertEquals(0f, calculateWholeBookReadingProgress(-1, 10, 0.5f)!!, 0.0001f)
        assertEquals(0.25f, calculateWholeBookReadingProgress(0, 4, 1.0f)!!, 0.0001f)
        assertEquals(0.375f, calculateWholeBookReadingProgress(1, 4, 0.5f)!!, 0.0001f)
        assertEquals(1.0f, calculateWholeBookReadingProgress(3, 4, 1.0f)!!, 0.0001f)
        assertEquals(0.6f, calculateWholeBookReadingProgress(0, 0, 0.6f)!!, 0.0001f)
    }

    @Test
    fun progressTrackBottomMarginClearsOverlayAndNavInsets() {
        // Overlay visible: clears maxOf(measured=110, min=75+bottomInset=24) + gap=10 -> 120
        assertEquals(
            120,
            calculateProgressTrackBottomMargin(
                isOverlayVisible = true,
                measuredOverlayHeight = 110,
                minOverlayHeight = 75,
                bottomInset = 24,
                progressGapPx = 10,
            ),
        )
        // Overlay hidden: clears bottomInset=24 + gap=10 -> 34
        assertEquals(
            34,
            calculateProgressTrackBottomMargin(
                isOverlayVisible = false,
                measuredOverlayHeight = 110,
                minOverlayHeight = 75,
                bottomInset = 24,
                progressGapPx = 10,
            ),
        )
    }

    @Test
    fun perChapterProgressResetsImmediatelyAtChapterBoundary() {
        val items = listOf(0, 0, 0, 0, 1, 1, 1, 1)
        val fallbackChapter = 0

        // Still inside chapter 0 -> reaches 1f at end of chapter 0
        val ch0Index = resolveActiveProgressChapterIndex(items, firstVisiblePosition = 1, fallbackChapterIndex = fallbackChapter)
        assertEquals(0, ch0Index)
        assertEquals(
            1f,
            calculateNeoQnChapterProgress(
                itemIndices = items,
                currentChapterIndex = ch0Index,
                firstVisiblePosition = 1,
                lastVisiblePosition = 3,
                canScrollDown = true,
                firstVisibleScrolledFraction = 0f,
            )!!,
            0.001f,
        )

        // First visible row enters chapter 1 (even before scroll-idle updates fallbackChapter) -> resets cleanly to 0f
        val ch1Index = resolveActiveProgressChapterIndex(items, firstVisiblePosition = 4, fallbackChapterIndex = fallbackChapter)
        assertEquals(1, ch1Index)
        assertEquals(
            0f,
            calculateNeoQnChapterProgress(
                itemIndices = items,
                currentChapterIndex = ch1Index,
                firstVisiblePosition = 4,
                lastVisiblePosition = 6,
                canScrollDown = true,
                firstVisibleScrolledFraction = 0f,
            )!!,
            0.001f,
        )

        // Out-of-bounds first visible position falls back safely
        assertEquals(fallbackChapter, resolveActiveProgressChapterIndex(items, firstVisiblePosition = -1, fallbackChapterIndex = fallbackChapter))
    }

    @Test
    fun ttsScrollFollowSkipsOnlyWhenLockDisabledOrFingerDown() {
        assertEquals(false, shouldSkipTtsAutoScroll(ttsLock = true, isUserTouchingReader = false))
        assertEquals(true, shouldSkipTtsAutoScroll(ttsLock = true, isUserTouchingReader = true))
        assertEquals(true, shouldSkipTtsAutoScroll(ttsLock = false, isUserTouchingReader = false))
    }

    @Test
    fun ttsScrollDeltaKeepsActiveLineLockedAndAvoidsTallItemPingPong() {
        val viewportTop = 100
        val viewportBottom = 1900
        val comfortMargin = 60
        val anchorOffset = 360

        // At reading anchor (with subpixel deadband) -> no scroll needed
        assertEquals(
            0,
            computeTtsScrollDelta(
                lineTop = 460,
                lineBottom = 520,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                readingAnchorOffset = anchorOffset,
            ),
        )
        assertEquals(
            0,
            computeTtsScrollDelta(
                lineTop = 462,
                lineBottom = 522,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                readingAnchorOffset = anchorOffset,
            ),
        )

        // Next line down inside viewport -> smoothly scrolls text up by one line so highlight stays anchored
        assertEquals(
            60,
            computeTtsScrollDelta(
                lineTop = 520,
                lineBottom = 580,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                readingAnchorOffset = anchorOffset,
            ),
        )

        // Line below comfort bottom -> advances downward to reading anchor
        assertEquals(
            1390,
            computeTtsScrollDelta(
                lineTop = 1850,
                lineBottom = 1920,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                readingAnchorOffset = anchorOffset,
            ),
        )

        // User scrolled down past the spoken line -> snaps back up to reading anchor
        assertEquals(
            -860,
            computeTtsScrollDelta(
                lineTop = -400,
                lineBottom = -340,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                readingAnchorOffset = anchorOffset,
            ),
        )

        // Extra-tall item -> clamps so top never goes above safeTop, and subsequent idle check returns 0
        val firstClampDelta = computeTtsScrollDelta(
            lineTop = 1800,
            lineBottom = 3800,
            viewportTop = viewportTop,
            viewportBottom = viewportBottom,
            comfortMargin = comfortMargin,
            readingAnchorOffset = anchorOffset,
        )
        assertEquals(1640, firstClampDelta)
        assertEquals(
            0,
            computeTtsScrollDelta(
                lineTop = 1800 - firstClampDelta,
                lineBottom = 3800 - firstClampDelta,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                readingAnchorOffset = anchorOffset,
            ),
        )
    }

    @Test
    fun stickyTtsLockAnchorsAtCurrentLinePositionAndReanchorsAfterDrag() {
        val viewportTop = 100
        val viewportBottom = 1900
        val comfortMargin = 60
        val fallbackAnchorOffset = 360

        // Starting TTS mid-screen sticks at lineTop (920) instead of dragging upward to 460
        val initialLockTop = resolveTtsLockTargetTop(
            currentLockTop = null,
            lineTop = 920,
            lineBottom = 980,
            viewportTop = viewportTop,
            viewportBottom = viewportBottom,
            comfortMargin = comfortMargin,
            fallbackAnchorOffset = fallbackAnchorOffset,
        )
        assertEquals(920, initialLockTop)
        assertEquals(
            0,
            computeTtsScrollDelta(
                lineTop = 920,
                lineBottom = 980,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                readingAnchorOffset = initialLockTop - viewportTop,
            ),
        )

        // Advancing to the next sentence keeps initialLockTop=920 sticky and scrolls text up by 60px
        val nextLockTop = resolveTtsLockTargetTop(
            currentLockTop = initialLockTop,
            lineTop = 980,
            lineBottom = 1040,
            viewportTop = viewportTop,
            viewportBottom = viewportBottom,
            comfortMargin = comfortMargin,
            fallbackAnchorOffset = fallbackAnchorOffset,
        )
        assertEquals(920, nextLockTop)
        assertEquals(
            60,
            computeTtsScrollDelta(
                lineTop = 980,
                lineBottom = 1040,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                readingAnchorOffset = nextLockTop - viewportTop,
            ),
        )

        // When spoken line is offscreen (above or below comfort window), falls back to fallbackAnchorOffset
        assertEquals(
            viewportTop + fallbackAnchorOffset,
            resolveTtsLockTargetTop(
                currentLockTop = null,
                lineTop = -200,
                lineBottom = -140,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                fallbackAnchorOffset = fallbackAnchorOffset,
            ),
        )

        // After user drags (currentLockTop reset to null), new visible line position becomes the new lockTop
        assertEquals(
            1280,
            resolveTtsLockTargetTop(
                currentLockTop = null,
                lineTop = 1280,
                lineBottom = 1340,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                fallbackAnchorOffset = fallbackAnchorOffset,
            ),
        )
    }

    @Test
    fun classicTopTtsScrollAnchorsSmoothlyAndNeverTeleportsAfterUserDrag() {
        assertEquals(TtsScrollMode.CLASSIC_TOP, TtsScrollMode.fromPref(null))
        assertEquals(TtsScrollMode.CLASSIC_TOP, TtsScrollMode.fromPref(0))
        assertEquals(TtsScrollMode.STICKY_LOCK, TtsScrollMode.fromPref(1))
        assertEquals(TtsScrollMode.MANUAL, TtsScrollMode.fromPref(2))

        // Only STICKY_LOCK snaps back to spoken line after a manual drag/fling
        assertEquals(false, shouldSyncTtsAfterUserDrag(TtsScrollMode.CLASSIC_TOP))
        assertEquals(true, shouldSyncTtsAfterUserDrag(TtsScrollMode.STICKY_LOCK))
        assertEquals(false, shouldSyncTtsAfterUserDrag(TtsScrollMode.MANUAL))

        assertEquals(
            false,
            shouldSkipTtsAutoScroll(
                scrollMode = TtsScrollMode.CLASSIC_TOP,
                isUserTouchingReader = false,
                isUserScrollingReader = false,
            ),
        )
        assertEquals(
            true,
            shouldSkipTtsAutoScroll(
                scrollMode = TtsScrollMode.CLASSIC_TOP,
                isUserTouchingReader = false,
                isUserScrollingReader = true,
            ),
        )
        assertEquals(
            true,
            shouldSkipTtsAutoScroll(
                scrollMode = TtsScrollMode.MANUAL,
                isUserTouchingReader = false,
                isUserScrollingReader = false,
            ),
        )

        val viewportTop = 100
        val viewportBottom = 1900 // height = 1800, 14% comfort band -> 252 -> anchor at 352
        val comfortMargin = 60
        val topAnchorOffset = 252
        // Inside top band -> zero deadband jitter
        assertEquals(
            0,
            computeClassicTopTtsScrollDelta(
                lineTop = 354,
                lineBottom = 414,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                topAnchorOffset = topAnchorOffset,
            ),
        )
        // Next line down -> gentle smooth scroll delta bringing line up into top comfort anchor
        val downDelta = computeClassicTopTtsScrollDelta(
            lineTop = 432,
            lineBottom = 492,
            viewportTop = viewportTop,
            viewportBottom = viewportBottom,
            comfortMargin = comfortMargin,
            topAnchorOffset = topAnchorOffset,
        )
        assertEquals(80, downDelta)

        // Line scrolled above top edge -> scrolls back up cleanly to anchor
        val upDelta = computeClassicTopTtsScrollDelta(
            lineTop = -148,
            lineBottom = -88,
            viewportTop = viewportTop,
            viewportBottom = viewportBottom,
            comfortMargin = comfortMargin,
            topAnchorOffset = topAnchorOffset,
        )
        assertEquals(-500, upDelta)
    }
}

