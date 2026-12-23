package org.jellyfin.androidtv.danmaku

internal data class DanmakuTrackInput(
	val timeMs: Long,
	val mode: Int,
	val widthPx: Float,
)

/**
 * Pre-assigns comments to physical rows counted from the top of the display area.
 *
 * Scrolling comments reuse a row as soon as the previous tail has entered the
 * viewport, because every scrolling comment shares the same speed and therefore
 * cannot catch up. Top and bottom comments stay centered, so they may only use a
 * row when no scrolling comment on that row will cross the screen center during
 * the fixed display window. When a burst cannot be placed without overlap the
 * comment is dropped instead of being forced onto an occupied row.
 */
internal fun assignDanmakuTracks(
	items: List<DanmakuTrackInput>,
	trackCount: Int,
	pixelsPerMs: Float,
	fixedDurationMs: Long,
	gapPx: Float,
	viewportWidthPx: Float = DEFAULT_VIEWPORT_WIDTH_PX,
): IntArray {
	if (items.isEmpty()) return IntArray(0)
	val safeTrackCount = trackCount.coerceAtLeast(1)
	val safePixelsPerMs = pixelsPerMs.coerceAtLeast(0.001f)
	val safeViewportWidthPx = viewportWidthPx.coerceAtLeast(1f)
	val rows = Array(safeTrackCount) { RowState() }
	return IntArray(items.size) { index ->
		val item = items[index]
		rows.forEach { row -> row.prune(item.timeMs, safePixelsPerMs, safeViewportWidthPx) }
		val track = when (item.mode) {
			MODE_TOP -> firstAvailableFixedTrack(rows, item, safePixelsPerMs, safeViewportWidthPx, fixedDurationMs, fromTop = true)
			MODE_BOTTOM -> firstAvailableFixedTrack(rows, item, safePixelsPerMs, safeViewportWidthPx, fixedDurationMs, fromTop = false)
			else -> bestScrollingTrack(rows, item.timeMs)
		}
		if (track < 0) return@IntArray -1
		val row = rows[track]
		when (item.mode) {
			MODE_TOP, MODE_BOTTOM -> {
				row.fixedStartMs = item.timeMs
				row.fixedUntilMs = item.timeMs + fixedDurationMs
			}
			else -> {
				row.scrolls.addLast(ActiveScroll(item.timeMs, item.widthPx))
				row.scrollEnterReleaseMs = item.timeMs + ((item.widthPx + gapPx) / safePixelsPerMs).toLong()
			}
		}
		track
	}
}

internal fun danmakuBaselineY(
	mode: Int,
	track: Int,
	rowHeight: Float,
	areaHeight: Float,
	ascent: Float,
	descent: Float,
	verticalPaddingPx: Float,
): Float = if (mode == MODE_BOTTOM) {
	areaHeight - verticalPaddingPx - descent - track * rowHeight
} else {
	verticalPaddingPx - ascent + track * rowHeight
}

private fun bestScrollingTrack(rows: Array<RowState>, timeMs: Long): Int {
	var bestTrack = -1
	var bestReleaseMs = Long.MAX_VALUE
	for (track in rows.indices) {
		val row = rows[track]
		if (timeMs < row.scrollEnterReleaseMs) continue
		if (row.fixedBlocksScrolling(timeMs)) continue
		if (row.scrollEnterReleaseMs < bestReleaseMs) {
			bestReleaseMs = row.scrollEnterReleaseMs
			bestTrack = track
		}
	}
	return bestTrack
}

private fun firstAvailableFixedTrack(
	rows: Array<RowState>,
	item: DanmakuTrackInput,
	pixelsPerMs: Float,
	viewportWidthPx: Float,
	fixedDurationMs: Long,
	fromTop: Boolean,
): Int {
	val start = if (fromTop) 0 else rows.lastIndex
	val step = if (fromTop) 1 else -1
	var track = start
	while (track in rows.indices) {
		if (rows[track].canPlaceFixed(item.timeMs, fixedDurationMs, pixelsPerMs, viewportWidthPx)) return track
		track += step
	}
	return -1
}

private class RowState {
	val scrolls = ArrayDeque<ActiveScroll>()
	var scrollEnterReleaseMs = Long.MIN_VALUE / 4
	var fixedStartMs = Long.MIN_VALUE / 4
	var fixedUntilMs = Long.MIN_VALUE / 4

	fun prune(timeMs: Long, pixelsPerMs: Float, viewportWidthPx: Float) {
		while (scrolls.isNotEmpty()) {
			val scroll = scrolls.first()
			val leaveAtMs = scroll.timeMs + ((viewportWidthPx + scroll.widthPx) / pixelsPerMs).toLong()
			if (leaveAtMs > timeMs) break
			scrolls.removeFirst()
		}
		if (fixedUntilMs <= timeMs) {
			fixedStartMs = Long.MIN_VALUE / 4
			fixedUntilMs = Long.MIN_VALUE / 4
		}
	}

	fun canPlaceFixed(
		timeMs: Long,
		fixedDurationMs: Long,
		pixelsPerMs: Float,
		viewportWidthPx: Float,
	): Boolean {
		if (timeMs < fixedUntilMs) return false
		val fixedEndMs = timeMs + fixedDurationMs
		return scrolls.none { scroll ->
			intervalsOverlap(
				timeMs,
				fixedEndMs,
				scroll.centerEnterMs(pixelsPerMs, viewportWidthPx),
				scroll.centerExitMs(pixelsPerMs, viewportWidthPx),
			)
		}
	}

	fun fixedBlocksScrolling(timeMs: Long): Boolean = timeMs < fixedUntilMs
}

private data class ActiveScroll(
	val timeMs: Long,
	val widthPx: Float,
) {
	fun centerEnterMs(pixelsPerMs: Float, viewportWidthPx: Float): Long =
		timeMs + (viewportWidthPx / (2f * pixelsPerMs)).toLong()

	fun centerExitMs(pixelsPerMs: Float, viewportWidthPx: Float): Long =
		timeMs + ((viewportWidthPx / 2f + widthPx) / pixelsPerMs).toLong()
}

private fun intervalsOverlap(startA: Long, endA: Long, startB: Long, endB: Long): Boolean =
	startA < endB && startB < endA

internal const val MODE_BOTTOM = 4
internal const val MODE_TOP = 5
private const val DEFAULT_VIEWPORT_WIDTH_PX = 1920f
