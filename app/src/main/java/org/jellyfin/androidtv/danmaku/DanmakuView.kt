package org.jellyfin.androidtv.danmaku

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.util.LruCache
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil
import kotlin.math.max

class DanmakuView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : View(context, attrs) {
	private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
		style = Paint.Style.FILL
	}
	private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = textPaint.typeface
		style = Paint.Style.STROKE
		strokeJoin = Paint.Join.ROUND
		color = Color.BLACK
	}
	private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
	private val fontMetrics = Paint.FontMetrics()
	private val playbackClock = DanmakuPlaybackClock()
	private val widthCache = HashMap<String, Float>()
	private val bitmapCache = object : LruCache<BitmapKey, Bitmap>(BITMAP_CACHE_KB) {
		override fun sizeOf(key: BitmapKey, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
		override fun entryRemoved(evicted: Boolean, key: BitmapKey, oldValue: Bitmap, newValue: Bitmap?) {
			if (oldValue !== newValue && !oldValue.isRecycled) oldValue.recycle()
		}
	}

	private data class PreparedItem(
		val item: DanmakuItem,
		val widthPx: Float,
		val track: Int,
		val lifetimeMs: Long,
	)

	private data class BitmapKey(
		val text: String,
		val color: Int,
		val textSizePx: Int,
		val strokeWidthPx: Int,
	)

	private var layoutDirty = true
	private var playbackRunning = false
	private var preparedItems: List<PreparedItem> = emptyList()
	private var maximumLifetimeMs = FIXED_DURATION
	private var cachedFontSizeSp = -1

	var timeOffsetMs: Long = 0
		set(value) {
			if (field == value) return
			field = value
			invalidate()
		}
	var fontSizeSp: Int = 26
		set(value) {
			if (field == value) return
			field = value
			markLayoutDirty()
		}
	var opacityPercent: Int = 90
		set(value) {
			if (field == value) return
			field = value
			invalidate()
		}
	var displayAreaPercent: Int = 50
		set(value) {
			if (field == value) return
			field = value
			markLayoutDirty()
		}
	var speed: Float = 1f
		set(value) {
			if (field == value) return
			field = value
			markLayoutDirty()
		}
	private var items: List<DanmakuItem> = emptyList()

	init {
		setLayerType(LAYER_TYPE_HARDWARE, null)
	}

	fun setItems(value: List<DanmakuItem>) {
		items = value.sortedBy(DanmakuItem::timeMs)
		markLayoutDirty()
	}

	fun syncPlayback(positionMs: Long, isPlaying: Boolean, playbackSpeed: Float) {
		playbackRunning = isPlaying
		playbackClock.sync(positionMs, isPlaying, playbackSpeed, SystemClock.uptimeMillis())
		postInvalidateOnAnimation()
	}

	override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
		super.onSizeChanged(width, height, oldWidth, oldHeight)
		if (width != oldWidth || height != oldHeight) markLayoutDirty()
	}

	override fun onDetachedFromWindow() {
		bitmapCache.evictAll()
		super.onDetachedFromWindow()
	}

	override fun onDraw(canvas: Canvas) {
		super.onDraw(canvas)
		if (items.isEmpty() || width <= 0 || height <= 0) return
		if (layoutDirty) prepareLayout()

		val alpha = (opacityPercent.coerceIn(10, 100) * 255 / 100)
		val density = resources.displayMetrics.density
		val verticalPadding = density * VERTICAL_PADDING_DP
		textPaint.getFontMetrics(fontMetrics)
		val rowHeight = (-fontMetrics.ascent + fontMetrics.descent) + density * TRACK_VERTICAL_GAP_DP
		val areaHeight = height * displayAreaPercent.coerceIn(20, 100) / 100f
		val now = playbackClock.positionAt(SystemClock.uptimeMillis()) + timeOffsetMs
		val pixelsPerMs = scrollingPixelsPerMs()
		var index = lowerBound(now - maximumLifetimeMs)
		bitmapPaint.alpha = alpha
		val canvasState = canvas.save()
		canvas.clipRect(0f, 0f, width.toFloat(), areaHeight)
		while (index < preparedItems.size) {
			val prepared = preparedItems[index++]
			val item = prepared.item
			if (item.timeMs > now) break
			val ageMs = now - item.timeMs
			if (ageMs !in 0..prepared.lifetimeMs) continue
			val x = when (item.mode) {
				MODE_TOP, MODE_BOTTOM -> (width - prepared.widthPx) / 2f
				else -> width - ageMs * pixelsPerMs
			}
			if (x + prepared.widthPx < 0f || x > width) continue
			val y = danmakuBaselineY(
				mode = item.mode,
				track = prepared.track,
				rowHeight = rowHeight,
				areaHeight = areaHeight,
				ascent = fontMetrics.ascent,
				descent = fontMetrics.descent,
				verticalPaddingPx = verticalPadding,
			)
			drawComment(canvas, item, x, y)
		}
		canvas.restoreToCount(canvasState)
		if (playbackRunning) postInvalidateOnAnimation()
	}

	private fun drawComment(canvas: Canvas, item: DanmakuItem, x: Float, baseline: Float) {
		val color = item.color or 0xFF000000.toInt()
		val key = BitmapKey(
			text = item.text,
			color = color,
			textSizePx = textPaint.textSize.toInt(),
			strokeWidthPx = (strokePaint.strokeWidth * 10f).toInt(),
		)
		val bitmap = bitmapCache.get(key) ?: renderCommentBitmap(item.text, color)?.also { rendered ->
			bitmapCache.put(key, rendered)
		}
		if (bitmap != null) {
			val pad = bitmapPadPx()
			canvas.drawBitmap(bitmap, x - pad, baseline + fontMetrics.ascent - pad, bitmapPaint)
			return
		}
		val alpha = bitmapPaint.alpha
		textPaint.color = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
		strokePaint.alpha = alpha
		canvas.drawText(item.text, x, baseline, strokePaint)
		canvas.drawText(item.text, x, baseline, textPaint)
	}

	private fun renderCommentBitmap(text: String, color: Int): Bitmap? {
		val pad = bitmapPadPx()
		val widthPx = ceil(textPaint.measureText(text) + pad * 2f).toInt().coerceAtLeast(1)
		val heightPx = ceil(-fontMetrics.ascent + fontMetrics.descent + pad * 2f).toInt().coerceAtLeast(1)
		return runCatching {
			val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
			val bitmapCanvas = Canvas(bitmap)
			val baseline = pad - fontMetrics.ascent
			strokePaint.alpha = 255
			textPaint.color = color
			bitmapCanvas.drawText(text, pad.toFloat(), baseline, strokePaint)
			bitmapCanvas.drawText(text, pad.toFloat(), baseline, textPaint)
			bitmap
		}.getOrNull()
	}

	private fun bitmapPadPx(): Int = ceil(strokePaint.strokeWidth).toInt() + 1

	private fun prepareLayout() {
		layoutDirty = false
		val fontSize = fontSizeSp.coerceIn(12, 48)
		if (cachedFontSizeSp != fontSize) {
			widthCache.clear()
			bitmapCache.evictAll()
			cachedFontSizeSp = fontSize
		}
		val textSize = TypedValue.applyDimension(
			TypedValue.COMPLEX_UNIT_SP,
			fontSize.toFloat(),
			resources.displayMetrics,
		)
		textPaint.textSize = textSize
		strokePaint.textSize = textSize
		strokePaint.strokeWidth = max(resources.displayMetrics.density * 2f, textSize * 0.08f)
		textPaint.getFontMetrics(fontMetrics)
		val density = resources.displayMetrics.density
		val verticalPadding = density * VERTICAL_PADDING_DP
		val rowHeight = (-fontMetrics.ascent + fontMetrics.descent) + density * TRACK_VERTICAL_GAP_DP
		val areaHeight = height * displayAreaPercent.coerceIn(20, 100) / 100f
		val usableHeight = (areaHeight - verticalPadding * 2f).coerceAtLeast(rowHeight)
		val trackCount = (usableHeight / rowHeight).toInt().coerceAtLeast(1)
		val pixelsPerMs = scrollingPixelsPerMs()
		val gapPx = density * TRACK_HORIZONTAL_GAP_DP
		val widths = FloatArray(items.size) { index ->
			widthCache.getOrPut(items[index].text) { textPaint.measureText(items[index].text) }
		}
		val tracks = assignDanmakuTracks(
			items = items.mapIndexed { index, item -> DanmakuTrackInput(item.timeMs, item.mode, widths[index]) },
			trackCount = trackCount,
			pixelsPerMs = pixelsPerMs,
			fixedDurationMs = FIXED_DURATION,
			gapPx = gapPx,
			viewportWidthPx = width.toFloat(),
		)
		preparedItems = items.mapIndexedNotNull { index, item ->
			tracks[index].takeIf { track -> track >= 0 }?.let { track ->
				val lifetimeMs = if (item.mode == MODE_TOP || item.mode == MODE_BOTTOM) {
					FIXED_DURATION
				} else {
					((width + widths[index]) / pixelsPerMs).toLong()
				}
				PreparedItem(item, widths[index], track, lifetimeMs)
			}
		}
		maximumLifetimeMs = max(
			FIXED_DURATION,
			preparedItems.maxOfOrNull(PreparedItem::lifetimeMs) ?: 0L,
		)
	}

	private fun scrollingPixelsPerMs(): Float {
		val screenTraversalMs = BASE_SCREEN_TRAVERSAL_MS / speed.coerceIn(0.5f, 2f)
		return width.coerceAtLeast(1) / screenTraversalMs
	}

	private fun lowerBound(timeMs: Long): Int {
		var low = 0
		var high = preparedItems.size
		while (low < high) {
			val middle = (low + high) ushr 1
			if (preparedItems[middle].item.timeMs < timeMs) low = middle + 1 else high = middle
		}
		return low
	}

	private fun markLayoutDirty() {
		layoutDirty = true
		invalidate()
	}

	companion object {
		private const val FIXED_DURATION = 4_000L
		private const val BASE_SCREEN_TRAVERSAL_MS = 8_000f
		private const val TRACK_VERTICAL_GAP_DP = 8f
		private const val TRACK_HORIZONTAL_GAP_DP = 24f
		private const val VERTICAL_PADDING_DP = 6f
		private const val BITMAP_CACHE_KB = 12 * 1024
	}
}
