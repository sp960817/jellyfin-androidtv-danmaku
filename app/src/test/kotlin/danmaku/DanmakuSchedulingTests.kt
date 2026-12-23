package danmaku

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.danmaku.DanmakuTrackInput
import org.jellyfin.androidtv.danmaku.MODE_BOTTOM
import org.jellyfin.androidtv.danmaku.MODE_TOP
import org.jellyfin.androidtv.danmaku.assignDanmakuTracks
import org.jellyfin.androidtv.danmaku.danmakuBaselineY

class DanmakuSchedulingTests : StringSpec({
	"spreads simultaneous scrolling comments across idle tracks" {
		val tracks = assignDanmakuTracks(
			items = listOf(
				DanmakuTrackInput(timeMs = 0, mode = 1, widthPx = 80f),
				DanmakuTrackInput(timeMs = 0, mode = 1, widthPx = 80f),
				DanmakuTrackInput(timeMs = 1_100, mode = 1, widthPx = 80f),
			),
			trackCount = 2,
			pixelsPerMs = 0.1f,
			fixedDurationMs = 4_000,
			gapPx = 20f,
			viewportWidthPx = 1_920f,
		)
		tracks.toList() shouldBe listOf(0, 1, 0)
	}

	"keeps a top comment off a row while a scrolling comment crosses the center" {
		val tracks = assignDanmakuTracks(
			items = listOf(
				DanmakuTrackInput(timeMs = 0, mode = 1, widthPx = 100f),
				DanmakuTrackInput(timeMs = 9_600, mode = MODE_TOP, widthPx = 120f),
			),
			trackCount = 1,
			pixelsPerMs = 0.1f,
			fixedDurationMs = 4_000,
			gapPx = 20f,
			viewportWidthPx = 1_920f,
		)
		tracks.toList() shouldBe listOf(0, -1)
	}

	"allows a top comment before scrolling comments reach the center" {
		val tracks = assignDanmakuTracks(
			items = listOf(
				DanmakuTrackInput(timeMs = 0, mode = 1, widthPx = 100f),
				DanmakuTrackInput(timeMs = 0, mode = MODE_TOP, widthPx = 120f),
			),
			trackCount = 1,
			pixelsPerMs = 0.1f,
			fixedDurationMs = 4_000,
			gapPx = 20f,
			viewportWidthPx = 1_920f,
		)
		tracks.toList() shouldBe listOf(0, 0)
	}

	"places bottom comments on the lowest free row" {
		val tracks = assignDanmakuTracks(
			items = listOf(
				DanmakuTrackInput(timeMs = 0, mode = MODE_BOTTOM, widthPx = 90f),
				DanmakuTrackInput(timeMs = 0, mode = MODE_BOTTOM, widthPx = 90f),
			),
			trackCount = 3,
			pixelsPerMs = 0.1f,
			fixedDurationMs = 4_000,
			gapPx = 20f,
			viewportWidthPx = 1_920f,
		)
		tracks.toList() shouldBe listOf(2, 1)
	}

	"does not reuse a row for scrolling while a top comment is still visible" {
		val tracks = assignDanmakuTracks(
			items = listOf(
				DanmakuTrackInput(timeMs = 0, mode = MODE_TOP, widthPx = 100f),
				DanmakuTrackInput(timeMs = 1_000, mode = 1, widthPx = 100f),
				DanmakuTrackInput(timeMs = 4_000, mode = 1, widthPx = 100f),
			),
			trackCount = 1,
			pixelsPerMs = 0.1f,
			fixedDurationMs = 4_000,
			gapPx = 20f,
			viewportWidthPx = 1_920f,
		)
		tracks.toList() shouldBe listOf(0, -1, 0)
	}

	"keeps the first and last rows inside the display area" {
		val ascent = -20f
		val descent = 6f
		val padding = 6f
		val rowHeight = 34f
		val areaHeight = 120f
		danmakuBaselineY(1, 0, rowHeight, areaHeight, ascent, descent, padding) shouldBe
			(padding - ascent plusOrMinus 0.01f)
		danmakuBaselineY(MODE_BOTTOM, 0, rowHeight, areaHeight, ascent, descent, padding) shouldBe
			(areaHeight - padding - descent plusOrMinus 0.01f)
	}
})
