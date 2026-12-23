package org.jellyfin.androidtv.danmaku

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.ceil
import kotlin.math.max

/** Measures and draws outlined text. Paints are mutable, so use one instance per thread. */
internal class DanmakuTextPainter(val textSizePx: Float, private val density: Float) {
	private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
		textSize = textSizePx
	}
	private val strokePaint = Paint(textPaint).apply {
		style = Paint.Style.STROKE
		strokeJoin = Paint.Join.ROUND
		strokeWidth = max(density * MIN_STROKE_DP, textSizePx * STROKE_TEXT_RATIO)
	}
	val ascent: Float = textPaint.fontMetrics.ascent
	val descent: Float = textPaint.fontMetrics.descent

	/** Space around the text inside a rendered bitmap that leaves room for the outline. */
	val bitmapPaddingPx: Int = ceil(strokePaint.strokeWidth).toInt() + 1

	fun copy() = DanmakuTextPainter(textSizePx, density)

	fun measure(text: String): Float = textPaint.measureText(text)

	fun draw(canvas: Canvas, text: String, color: Int, x: Float, baseline: Float, alpha: Int = OPAQUE) {
		strokePaint.color = danmakuOutlineColor(color)
		strokePaint.alpha = alpha
		textPaint.color = color
		textPaint.alpha = alpha
		canvas.drawText(text, x, baseline, strokePaint)
		canvas.drawText(text, x, baseline, textPaint)
	}

	fun renderBitmap(text: String, color: Int, textWidthPx: Float): Bitmap {
		val width = ceil(textWidthPx).toInt() + bitmapPaddingPx * 2
		val height = ceil(descent - ascent).toInt() + bitmapPaddingPx * 2
		val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
		draw(Canvas(bitmap), text, color, bitmapPaddingPx.toFloat(), bitmapPaddingPx - ascent)
		return bitmap
	}

	private companion object {
		const val OPAQUE = 255
		const val MIN_STROKE_DP = 2f
		const val STROKE_TEXT_RATIO = 0.08f
	}
}
