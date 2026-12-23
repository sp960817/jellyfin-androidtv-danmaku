package org.jellyfin.androidtv.danmaku

private const val MERGE_WINDOW_MS = 10_000L
private const val DARK_LUMINANCE = 48
private const val COLOR_BLACK = 0xFF000000.toInt()
private const val COLOR_WHITE = 0xFFFFFFFF.toInt()
private val lineBreaks = Regex("\\s*[\\r\\n]+\\s*")

/** Modes 7 (positioned), 8 (script) and 9 (BAS) carry instructions instead of displayable text. */
private val scriptedModes = 7..9

internal fun isScriptedDanmaku(mode: Int): Boolean = mode in scriptedModes

/** Canvas draws a single line only, so multi-line comments are joined. */
internal fun singleLineDanmakuText(text: String): String {
	val trimmed = text.trim()
	return if ('\n' in trimmed || '\r' in trimmed) trimmed.replace(lineBreaks, " ") else trimmed
}

/**
 * Collapses equal texts into their first occurrence, labelled with the number of repeats.
 * The window is about as long as a scrolling comment stays on screen. [items] must be
 * sorted by time.
 */
internal fun mergeRepeatedDanmaku(items: List<DanmakuItem>, windowMs: Long = MERGE_WINDOW_MS): List<DanmakuItem> {
	val counts = IntArray(items.size)
	val firstIndexByText = HashMap<String, Int>()
	items.forEachIndexed { index, item ->
		val first = firstIndexByText[item.text]
		if (first != null && item.timeMs - items[first].timeMs <= windowMs) {
			counts[first]++
		} else {
			firstIndexByText[item.text] = index
			counts[index] = 1
		}
	}
	return items.mapIndexedNotNull { index, item ->
		when (val count = counts[index]) {
			0 -> null
			1 -> item
			else -> item.copy(text = "${item.text} ×$count")
		}
	}
}

/** Dark text is unreadable with the usual black outline. */
@Suppress("MagicNumber")
internal fun danmakuOutlineColor(textColor: Int): Int {
	val red = textColor shr 16 and 0xFF
	val green = textColor shr 8 and 0xFF
	val blue = textColor and 0xFF
	val luminance = (red * 299 + green * 587 + blue * 114) / 1000
	return if (luminance < DARK_LUMINANCE) COLOR_WHITE else COLOR_BLACK
}
