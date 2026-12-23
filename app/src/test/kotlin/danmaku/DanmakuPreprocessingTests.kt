package danmaku

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.danmaku.DanmakuItem
import org.jellyfin.androidtv.danmaku.danmakuOutlineColor
import org.jellyfin.androidtv.danmaku.mergeRepeatedDanmaku
import org.jellyfin.androidtv.danmaku.parseDanmakuComments

class DanmakuPreprocessingTests : StringSpec({
	fun item(timeMs: Long, text: String) = DanmakuItem(timeMs, mode = 1, color = 0xFFFFFF, text = text)

	"drops scripted comments and joins multi-line text" {
		val comments = parseDanmakuComments(
			"""{"comments":[
				{"p":"1,7,16777215,x","m":"[0.1,0.2,\"1-1\",4.5,\"positioned\"]"},
				{"p":"2,8,16777215,x","m":"var a = 1"},
				{"p":"3,1,16777215,x","m":" first \r\n second\nthird "}
			]}"""
		)
		comments.map { it.text } shouldBe listOf("first second third")
	}

	"merges equal texts into the first occurrence with a count" {
		val items = listOf(item(0, "哈哈"), item(1_000, "other"), item(4_000, "哈哈"), item(10_000, "哈哈"))
		mergeRepeatedDanmaku(items) shouldBe listOf(item(0, "哈哈 ×3"), item(1_000, "other"))
	}

	"keeps equal texts that are further apart than the window" {
		val items = listOf(item(0, "a"), item(10_001, "a"), item(20_001, "a"), item(20_002, "a"))
		mergeRepeatedDanmaku(items) shouldBe listOf(item(0, "a"), item(10_001, "a ×2"), item(20_002, "a"))
	}

	"outlines dark text in white and other text in black" {
		val black = 0xFF000000.toInt()
		val white = 0xFFFFFFFF.toInt()
		danmakuOutlineColor(0x000000) shouldBe white
		danmakuOutlineColor(0x0000FF) shouldBe white
		danmakuOutlineColor(0xFFFFFF) shouldBe black
		danmakuOutlineColor(0xFF0000) shouldBe black
	}
})
