package org.jellyfin.androidtv.danmaku

import kotlin.math.ceil

internal data class DanmakuTrackInput(
	val timeMs: Long,
	val mode: Int,
	val widthPx: Float,
)

/**
 * Pre-assigns comments to physical rows counted from the top of the display area.
 *
 * Scrolling comments share one speed, so a row is reusable once the previous tail
 * has entered the viewport. Top and bottom comments are centered and may share a
 * row with scrolling text only when both never cover the same pixels at the same
 * time. Fixed comments are placed first and scrolling comments fit around them,
 * otherwise steady scrolling traffic occupies every row and no fixed comment is
 * ever shown. Comments that cannot be placed without overlap get track -1.
 *
 * With [allowOverlap] scrolling comments ignore fixed ones, which shows more of them.
 *
 * [items] must be sorted by time.
 */
internal fun assignDanmakuTracks(
	items: List<DanmakuTrackInput>,
	trackCount: Int,
	pixelsPerMs: Float,
	fixedDurationMs: Long,
	gapPx: Float,
	viewportWidthPx: Float,
	allowOverlap: Boolean = false,
): IntArray {
	val rows = Array(trackCount.coerceAtLeast(1)) {
		RowState(pixelsPerMs.coerceAtLeast(MIN_PIXELS_PER_MS), viewportWidthPx, fixedDurationMs, gapPx)
	}
	val tracks = IntArray(items.size) { index ->
		val item = items[index]
		when (item.mode) {
			MODE_TOP -> rows.indexOfFirst { row -> row.tryPlaceFixed(item) }
			MODE_BOTTOM -> rows.indexOfLast { row -> row.tryPlaceFixed(item) }
			else -> -1
		}
	}
	items.forEachIndexed { index, item ->
		if (item.mode != MODE_TOP && item.mode != MODE_BOTTOM) {
			tracks[index] = rows.indexOfFirst { row -> row.tryPlaceScrolling(item, allowOverlap) }
		}
	}
	return tracks
}

/** Every mode uses the same row grid, so rows the scheduler treats as distinct never intersect. */
internal fun danmakuBaselineY(track: Int, rowHeight: Float, ascent: Float, verticalPaddingPx: Float): Float =
	verticalPaddingPx - ascent + track * rowHeight

private class RowState(
	private val pixelsPerMs: Float,
	private val viewportWidthPx: Float,
	private val fixedDurationMs: Long,
	private val gapPx: Float,
) {
	private val fixedItems = ArrayDeque<DanmakuTrackInput>()
	private var scrollReleaseMs = Long.MIN_VALUE

	fun tryPlaceFixed(item: DanmakuTrackInput): Boolean {
		val previous = fixedItems.lastOrNull()
		if (previous != null && item.timeMs < previous.timeMs + fixedDurationMs) return false
		fixedItems.addLast(item)
		return true
	}

	fun tryPlaceScrolling(item: DanmakuTrackInput, allowOverlap: Boolean): Boolean {
		if (item.timeMs < scrollReleaseMs) return false
		if (!allowOverlap && hitsFixedItem(item)) return false
		scrollReleaseMs = item.timeMs + ceil((item.widthPx + gapPx) / pixelsPerMs).toLong()
		return true
	}

	private fun hitsFixedItem(item: DanmakuTrackInput): Boolean {
		while (fixedItems.isNotEmpty() && fixedItems.first().timeMs + fixedDurationMs <= item.timeMs) fixedItems.removeFirst()
		val leavesScreenMs = item.timeMs + (viewportWidthPx + item.widthPx) / pixelsPerMs
		for (fixed in fixedItems) {
			if (fixed.timeMs >= leavesScreenMs) break
			if (collides(fixed, item)) return true
		}
		return false
	}

	private fun collides(fixed: DanmakuTrackInput, scroll: DanmakuTrackInput): Boolean {
		val fixedLeftPx = (viewportWidthPx - fixed.widthPx) / 2f
		val fixedRightPx = fixedLeftPx + fixed.widthPx
		val headReachesFixedMs = scroll.timeMs + (viewportWidthPx - fixedRightPx) / pixelsPerMs
		val tailLeavesFixedMs = scroll.timeMs + (viewportWidthPx - fixedLeftPx + scroll.widthPx) / pixelsPerMs
		return headReachesFixedMs < fixed.timeMs + fixedDurationMs && fixed.timeMs < tailLeavesFixedMs
	}
}

internal const val MODE_BOTTOM = 4
internal const val MODE_TOP = 5
private const val MIN_PIXELS_PER_MS = 0.001f
