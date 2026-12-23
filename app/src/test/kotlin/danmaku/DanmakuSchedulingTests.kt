package danmaku

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.danmaku.DanmakuTrackInput
import org.jellyfin.androidtv.danmaku.MODE_BOTTOM
import org.jellyfin.androidtv.danmaku.MODE_TOP
import org.jellyfin.androidtv.danmaku.assignDanmakuTracks
import org.jellyfin.androidtv.danmaku.danmakuBaselineY
import kotlin.random.Random

class DanmakuSchedulingTests : StringSpec({
	"rounds fractional row release times up to preserve the full gap" {
		val items = listOf(0L, 333L, 334L).map { DanmakuTrackInput(it, 1, 80f) }
		assignDanmakuTracks(items, 1, 0.3f, 4_000, 20f, 1_920f).toList() shouldBe listOf(0, -1, 0)
	}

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

	"drops a scrolling comment that would run into a later top comment" {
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
		tracks.toList() shouldBe listOf(-1, 0)
	}

	"still shows top and bottom comments during heavy scrolling traffic" {
		val scrolling = List(600) { DanmakuTrackInput(timeMs = it * 100L, mode = 1, widthPx = 600f) }
		val fixed = List(10) { DanmakuTrackInput(timeMs = it * 6_000L, mode = if (it % 2 == 0) MODE_TOP else MODE_BOTTOM, widthPx = 300f) }
		val items = (scrolling + fixed).sortedBy(DanmakuTrackInput::timeMs)
		val tracks = assignDanmakuTracks(items, 7, 0.24f, 4_000, 48f, 1_920f)
		items.indices.count { items[it].mode != 1 && tracks[it] >= 0 } shouldBe 10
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

	"blocks scrolling text only when it would reach a visible top comment" {
		fun tracks(scrollTimeMs: Long) = assignDanmakuTracks(
			items = listOf(
				DanmakuTrackInput(timeMs = 0, mode = MODE_TOP, widthPx = 120f),
				DanmakuTrackInput(timeMs = scrollTimeMs, mode = 1, widthPx = 100f),
			),
			trackCount = 1,
			pixelsPerMs = 0.24f,
			fixedDurationMs = 4_000,
			gapPx = 20f,
			viewportWidthPx = 1_920f,
		).toList()
		// The head needs 3750 ms to reach the centered comment, which disappears at 4000 ms.
		tracks(200) shouldBe listOf(0, -1)
		tracks(300) shouldBe listOf(0, 0)
	}

	"puts the first bottom comment on the lowest row of the display area" {
		val track = assignDanmakuTracks(
			items = listOf(DanmakuTrackInput(timeMs = 0, mode = MODE_BOTTOM, widthPx = 90f)),
			trackCount = 3,
			pixelsPerMs = 0.1f,
			fixedDurationMs = 4_000,
			gapPx = 20f,
			viewportWidthPx = 1_920f,
		).single()
		danmakuBaselineY(track, rowHeight = 34f, ascent = -20f, verticalPaddingPx = 6f) shouldBe 94f
	}

	"never overlaps accepted comments in dense mixed traffic" {
		val random = Random(42)
		val viewport = 1_920f
		val pixelsPerMs = 0.24f
		val items = List(3_000) {
			val mode = listOf(1, 1, 1, 1, 1, 1, 1, 1, MODE_TOP, MODE_BOTTOM).random(random)
			DanmakuTrackInput(random.nextLong(600_000), mode, 52f * random.nextInt(2, 45))
		}.sortedBy(DanmakuTrackInput::timeMs)
		val tracks = assignDanmakuTracks(items, 7, pixelsPerMs, 4_000, 48f, viewport)

		fun span(item: DanmakuTrackInput, timeMs: Long): ClosedFloatingPointRange<Float>? {
			val age = timeMs - item.timeMs
			val fixed = item.mode == MODE_TOP || item.mode == MODE_BOTTOM
			val left = if (fixed) (viewport - item.widthPx) / 2f else viewport - age * pixelsPerMs
			val visible = age >= 0 && if (fixed) age < 4_000 else left + item.widthPx > 0
			return if (visible) left..(left + item.widthPx) else null
		}

		var overlaps = 0
		for (timeMs in 0L..600_000L step 50L) {
			items.indices.filter { tracks[it] >= 0 && items[it].timeMs in (timeMs - 20_000)..timeMs }
				.mapNotNull { index -> span(items[index], timeMs)?.let { tracks[index] to it } }
				.groupBy({ it.first }, { it.second })
				.values.forEach { spans ->
					overlaps += spans.sortedBy { it.start }.zipWithNext().count { (a, b) -> b.start < a.endInclusive - 1f }
				}
		}
		overlaps shouldBe 0
	}
})
