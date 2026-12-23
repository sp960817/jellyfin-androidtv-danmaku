package org.jellyfin.androidtv.danmaku

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.util.LruCache
import android.util.TypedValue
import android.view.View
import android.view.animation.AnimationUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DanmakuView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : View(context, attrs) {
	private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
	private val playbackClock = DanmakuPlaybackClock()
	// Placement identity includes the layout and its text size without allocating a key on every frame.
	private val bitmapCache = object : LruCache<PlacedDanmaku, Bitmap>(BITMAP_CACHE_BYTES) {
		override fun sizeOf(key: PlacedDanmaku, value: Bitmap): Int = value.byteCount
	}

	private class LayoutRequest(
		val items: List<DanmakuItem>,
		val widthPx: Float,
		val areaHeightPx: Float,
		val textSizePx: Float,
		val density: Float,
		val speed: Float,
		val allowOverlap: Boolean,
	)

	/** Everything a frame needs, replaced as a whole so a frame never mixes old and new settings. */
	private class RenderState(
		val items: List<DanmakuItem>,
		val widths: FloatArray,
		val painter: DanmakuTextPainter,
		val layout: DanmakuLayout,
		val rowHeightPx: Float,
		val areaHeightPx: Float,
		val verticalPaddingPx: Float,
	) {
		val prerender = DanmakuPrerenderWindow(layout)
	}

	private var scope: CoroutineScope? = null
	private var layoutJob: Job? = null
	private var prerenderJob: Job? = null
	private var renderState: RenderState? = null
	private var items: List<DanmakuItem> = emptyList()
	private var playbackRunning = false
	private var lastDrawnPositionMs = Long.MIN_VALUE
	private var nextChangeMs = Long.MIN_VALUE

	var timeOffsetMs: Long = 0
		set(value) {
			if (field == value) return
			field = value
			invalidate()
		}
	var opacityPercent: Int = 90
		set(value) {
			if (field == value) return
			field = value
			invalidate()
		}
	var fontSizeSp: Int = 26
		set(value) {
			if (field == value) return
			field = value
			scheduleLayout()
		}
	var displayAreaPercent: Int = 50
		set(value) {
			if (field == value) return
			field = value
			scheduleLayout()
		}
	var speed: Float = 1f
		set(value) {
			if (field == value) return
			field = value
			scheduleLayout()
		}
	var allowOverlap: Boolean = false
		set(value) {
			if (field == value) return
			field = value
			scheduleLayout()
		}

	/** [value] must be sorted by time. */
	fun setItems(value: List<DanmakuItem>) {
		prerenderJob?.cancel()
		bitmapCache.evictAll()
		items = value
		renderState = null
		scheduleLayout()
		invalidate()
	}

	fun syncPlayback(positionMs: Long, isPlaying: Boolean, playbackSpeed: Float) {
		val now = SystemClock.uptimeMillis()
		playbackRunning = isPlaying
		playbackClock.sync(positionMs, isPlaying, playbackSpeed, now)
		if (renderState == null) return
		val positionMsWithOffset = playbackClock.positionAt(now) + timeOffsetMs
		val movedBack = positionMsWithOffset < lastDrawnPositionMs
		val crossedBoundary = positionMsWithOffset > lastDrawnPositionMs && positionMsWithOffset >= nextChangeMs
		if (movedBack || crossedBoundary || (isPlaying && needsAnimation(now))) postInvalidateOnAnimation()
		prerenderUpcoming(positionMsWithOffset)
	}

	// Wake just before the next start or expiry. The controller samples playback every 100 ms.
	private fun needsAnimation(now: Long): Boolean =
		playbackClock.positionAt(now + FRAME_LOOKAHEAD_MS) + timeOffsetMs >= nextChangeMs

	override fun onAttachedToWindow() {
		super.onAttachedToWindow()
		scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
		scheduleLayout()
	}

	override fun onDetachedFromWindow() {
		scope?.cancel()
		scope = null
		renderState = null
		bitmapCache.evictAll()
		super.onDetachedFromWindow()
	}

	override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
		super.onSizeChanged(width, height, oldWidth, oldHeight)
		scheduleLayout()
	}

	override fun onDraw(canvas: Canvas) {
		super.onDraw(canvas)
		// The frame's vsync time advances evenly, unlike the moment this method happens to run.
		val frameTime = AnimationUtils.currentAnimationTimeMillis()
		val positionMs = playbackClock.positionAt(frameTime) + timeOffsetMs
		lastDrawnPositionMs = positionMs
		val state = renderState ?: return

		bitmapPaint.alpha = opacityPercent.coerceIn(MIN_OPACITY_PERCENT, 100) * 255 / 100
		val canvasState = canvas.save()
		canvas.clipRect(0f, 0f, width.toFloat(), state.areaHeightPx)
		nextChangeMs = state.layout.forEachVisible(positionMs) { comment, x ->
			val baseline = danmakuBaselineY(comment.track, state.rowHeightPx, state.painter.ascent, state.verticalPaddingPx)
			drawComment(canvas, state.painter, comment, x, baseline)
		}
		canvas.restoreToCount(canvasState)
		if (playbackRunning && needsAnimation(frameTime)) postInvalidateOnAnimation()
	}

	private fun drawComment(canvas: Canvas, painter: DanmakuTextPainter, comment: PlacedDanmaku, x: Float, baseline: Float) {
		val bitmap = bitmapCache.get(comment)
		if (bitmap == null) {
			val item = comment.item
			painter.draw(canvas, item.text, item.opaqueColor, x, baseline, bitmapPaint.alpha)
		} else {
			val padding = painter.bitmapPaddingPx
			canvas.drawBitmap(bitmap, x - padding, baseline + painter.ascent - padding, bitmapPaint)
		}
	}

	/** Rasterizes comments shortly before they appear, so frames only have to copy bitmaps. */
	private fun prerenderUpcoming(timeMs: Long) {
		if (!isShown || prerenderJob?.isActive == true) return
		val state = renderState ?: return
		val pending = state.prerender.advance(timeMs)
		if (pending.isEmpty()) return
		prerenderJob = scope?.launch(Dispatchers.Default) {
			val painter = state.painter.copy()
			for (comment in pending) {
				ensureActive()
				// Very wide text is always drawn directly to avoid the GPU texture size limit.
				if (comment.widthPx > MAX_BITMAP_TEXT_WIDTH_PX || bitmapCache.get(comment) != null) continue
				val item = comment.item
				val bitmap = runCatching { painter.renderBitmap(item.text, item.opaqueColor, comment.widthPx) }
					.getOrNull() ?: return@launch
				ensureActive()
				bitmapCache.put(comment, bitmap)
			}
		}
	}

	/** Measuring and placing a whole episode is too slow for a frame, so the old layout stays until the new one is ready. */
	private fun scheduleLayout() {
		layoutJob?.cancel()
		layoutJob = scope?.launch {
			if (items.isEmpty() || width <= 0 || height <= 0) return@launch
			val metrics = resources.displayMetrics
			val request = LayoutRequest(
				items = items,
				widthPx = width.toFloat(),
				areaHeightPx = height * displayAreaPercent.coerceIn(MIN_AREA_PERCENT, 100) / 100f,
				textSizePx = TypedValue.applyDimension(
					TypedValue.COMPLEX_UNIT_SP,
					fontSizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP).toFloat(),
					metrics,
				),
				density = metrics.density,
				speed = speed,
				allowOverlap = allowOverlap,
			)
			val previous = renderState
			renderState = withContext(Dispatchers.Default) {
				val painter = DanmakuTextPainter(request.textSizePx, request.density)
				val widths = previous?.widths?.takeIf {
					previous.items === request.items && previous.painter.textSizePx == request.textSizePx
				} ?: FloatArray(request.items.size) { index ->
					ensureActive()
					painter.measure(request.items[index].text)
				}
				buildRenderState(request, painter, widths)
			}
			prerenderJob?.cancel()
			bitmapCache.evictAll()
			prerenderUpcoming(playbackClock.positionAt(SystemClock.uptimeMillis()) + timeOffsetMs)
			invalidate()
		}
	}

	private fun buildRenderState(request: LayoutRequest, painter: DanmakuTextPainter, widths: FloatArray): RenderState {
		val verticalPaddingPx = request.density * VERTICAL_PADDING_DP
		val rowHeightPx = painter.descent - painter.ascent + request.density * TRACK_VERTICAL_GAP_DP
		val layout = buildDanmakuLayout(
			items = request.items,
			widths = widths,
			trackCount = ((request.areaHeightPx - verticalPaddingPx * 2f) / rowHeightPx).toInt().coerceAtLeast(1),
			viewportWidthPx = request.widthPx,
			speed = request.speed,
			gapPx = request.density * TRACK_HORIZONTAL_GAP_DP,
			allowOverlap = request.allowOverlap,
		)
		return RenderState(request.items, widths, painter, layout, rowHeightPx, request.areaHeightPx, verticalPaddingPx)
	}

	private val DanmakuItem.opaqueColor get() = color or OPAQUE_BLACK

	private companion object {
		const val OPAQUE_BLACK = 0xFF000000.toInt()
		const val MIN_OPACITY_PERCENT = 10
		const val MIN_AREA_PERCENT = 20
		const val MIN_FONT_SIZE_SP = 12
		const val MAX_FONT_SIZE_SP = 48
		const val TRACK_VERTICAL_GAP_DP = 4f
		const val TRACK_HORIZONTAL_GAP_DP = 24f
		const val VERTICAL_PADDING_DP = 6f
		const val BITMAP_CACHE_BYTES = 12 * 1024 * 1024
		const val MAX_BITMAP_TEXT_WIDTH_PX = 2_000f
		const val FRAME_LOOKAHEAD_MS = 150L
	}
}
