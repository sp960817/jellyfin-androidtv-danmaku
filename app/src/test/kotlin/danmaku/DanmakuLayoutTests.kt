package danmaku

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.danmaku.DanmakuItem
import org.jellyfin.androidtv.danmaku.MODE_TOP
import org.jellyfin.androidtv.danmaku.buildDanmakuLayout

class DanmakuLayoutTests : StringSpec({
	fun layout(vararg items: DanmakuItem, allowOverlap: Boolean = false) = buildDanmakuLayout(
		items = items.toList(),
		widths = FloatArray(items.size) { 200f },
		trackCount = 1,
		viewportWidthPx = 1_600f,
		speed = 1f,
		gapPx = 40f,
		allowOverlap = allowOverlap,
	)

	fun scrolling(timeMs: Long) = DanmakuItem(timeMs, mode = 1, color = 0, text = "scroll $timeMs")
	fun top(timeMs: Long) = DanmakuItem(timeMs, mode = MODE_TOP, color = 0, text = "top $timeMs")

	"moves scrolling comments across the viewport and keeps fixed ones centered" {
		val layout = layout(scrolling(0), top(20_000))
		fun visible(timeMs: Long) = buildList { layout.forEachVisible(timeMs) { comment, x -> add(comment.item.text to x) } }

		visible(-1) shouldBe emptyList()
		visible(0) shouldBe listOf("scroll 0" to 1_600f)
		visible(4_000) shouldBe listOf("scroll 0" to 800f)
		visible(9_000) shouldBe listOf("scroll 0" to -200f)
		visible(9_001) shouldBe emptyList()
		visible(21_000) shouldBe listOf("top 20000" to 700f)
		visible(24_001) shouldBe emptyList()
	}

	"lists comments that start within a time window" {
		val layout = layout(scrolling(0), scrolling(5_000), scrolling(10_000))
		layout.startingWithin(1, 10_000).map { it.item.timeMs } shouldBe listOf(5_000L)
		layout.startingWithin(11_000, 12_000) shouldBe emptyList()
	}

	"lets scrolling comments pass over fixed ones only when overlap is allowed" {
		layout(scrolling(0), top(3_000)).comments.map { it.item.text } shouldBe listOf("top 3000")
		layout(scrolling(0), top(3_000), allowOverlap = true).comments.map { it.item.text } shouldBe listOf("scroll 0", "top 3000")
	}

	"never lets scrolling comments overlap each other" {
		layout(scrolling(0), scrolling(1_000), allowOverlap = true).comments.map { it.item.timeMs } shouldBe listOf(0L)
	}
})
