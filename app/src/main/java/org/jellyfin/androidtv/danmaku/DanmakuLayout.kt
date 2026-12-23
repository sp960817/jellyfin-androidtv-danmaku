package org.jellyfin.androidtv.danmaku

import kotlin.math.max

internal class PlacedDanmaku(
	val item: DanmakuItem,
	val widthPx: Float,
	val track: Int,
	val lifetimeMs: Long,
)

/** Immutable result of placing every comment, safe to build on a background thread. */
internal class DanmakuLayout(
	val comments: List<PlacedDanmaku>,
	private val viewportWidthPx: Float,
	private val pixelsPerMs: Float,
) {
	private val maximumLifetimeMs = comments.maxOfOrNull(PlacedDanmaku::lifetimeMs) ?: 0L

	inline fun forEachVisible(timeMs: Long, action: (comment: PlacedDanmaku, x: Float) -> Unit) {
		for (index in indexAt(timeMs - maximumLifetimeMs) until comments.size) {
			val comment = comments[index]
			val ageMs = timeMs - comment.item.timeMs
			if (ageMs < 0) break
			if (ageMs <= comment.lifetimeMs) action(comment, xAt(comment, ageMs))
		}
	}

	fun startingWithin(fromMs: Long, untilMs: Long): List<PlacedDanmaku> =
		comments.subList(indexAt(fromMs), max(indexAt(fromMs), indexAt(untilMs)))

	fun xAt(comment: PlacedDanmaku, ageMs: Long): Float = when (comment.item.mode) {
		MODE_TOP, MODE_BOTTOM -> (viewportWidthPx - comment.widthPx) / 2f
		else -> viewportWidthPx - ageMs * pixelsPerMs
	}

	/** Index of the first comment at or after [timeMs]. */
	fun indexAt(timeMs: Long): Int {
		var low = 0
		var high = comments.size
		while (low < high) {
			val middle = (low + high) ushr 1
			if (comments[middle].item.timeMs < timeMs) low = middle + 1 else high = middle
		}
		return low
	}
}

/** [items] must be sorted by time and [widths] must hold the text width of each item. */
internal fun buildDanmakuLayout(
	items: List<DanmakuItem>,
	widths: FloatArray,
	trackCount: Int,
	viewportWidthPx: Float,
	speed: Float,
	gapPx: Float,
	allowOverlap: Boolean,
): DanmakuLayout {
	val pixelsPerMs = viewportWidthPx / (BASE_SCREEN_TRAVERSAL_MS / speed.coerceIn(MIN_SPEED, MAX_SPEED))
	val tracks = assignDanmakuTracks(
		items = items.mapIndexed { index, item -> DanmakuTrackInput(item.timeMs, item.mode, widths[index]) },
		trackCount = trackCount,
		pixelsPerMs = pixelsPerMs,
		fixedDurationMs = FIXED_DURATION_MS,
		gapPx = gapPx,
		viewportWidthPx = viewportWidthPx,
		allowOverlap = allowOverlap,
	)
	val comments = items.mapIndexedNotNull { index, item ->
		if (tracks[index] < 0) return@mapIndexedNotNull null
		val lifetimeMs = when (item.mode) {
			MODE_TOP, MODE_BOTTOM -> FIXED_DURATION_MS
			else -> ((viewportWidthPx + widths[index]) / pixelsPerMs).toLong()
		}
		PlacedDanmaku(item, widths[index], tracks[index], lifetimeMs)
	}
	return DanmakuLayout(comments, viewportWidthPx, pixelsPerMs)
}

private const val FIXED_DURATION_MS = 4_000L
private const val BASE_SCREEN_TRAVERSAL_MS = 8_000f
private const val MIN_SPEED = 0.5f
private const val MAX_SPEED = 2f
