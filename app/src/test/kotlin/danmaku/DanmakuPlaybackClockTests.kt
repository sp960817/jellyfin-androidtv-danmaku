package danmaku

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.danmaku.DanmakuPlaybackClock
import kotlin.math.abs

class DanmakuPlaybackClockTests : StringSpec({
	"interpolates media time from the last playing sample" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 1_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 10_000)
		clock.positionAt(10_250) shouldBe 1_250
	}

	"advances interpolated time with playback speed" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 1_000, isPlaying = true, playbackSpeed = 2f, nowUptimeMs = 10_000)
		clock.positionAt(10_200) shouldBe 1_400
	}

	"freezes in place when the pause sample is slightly stale" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 5_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 1_000)
		clock.sync(positionMs = 5_100, isPlaying = false, playbackSpeed = 1f, nowUptimeMs = 1_199)
		clock.positionAt(1_800) shouldBe 5_199
	}

	"resumes from the frozen position without a jump" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 5_000, isPlaying = false, playbackSpeed = 1f, nowUptimeMs = 1_000)
		clock.sync(positionMs = 5_010, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 1_400)
		clock.positionAt(1_400) shouldBe 5_000
		clock.positionAt(1_500) shouldBe 5_100
	}

	"does not step back when a frame started just before playback resumed" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 5_000, isPlaying = false, playbackSpeed = 1f, nowUptimeMs = 1_000)
		clock.sync(positionMs = 5_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 1_400)
		clock.positionAt(1_390) shouldBe 5_000
	}

	"snaps when the player seeks" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 1_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 0)
		clock.sync(positionMs = 8_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 200)
		clock.positionAt(200) shouldBe 8_000
	}

	"applies a new playback speed immediately" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 1_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 0)
		clock.sync(positionMs = 1_200, isPlaying = true, playbackSpeed = 1.5f, nowUptimeMs = 200)
		clock.positionAt(200) shouldBe 1_200
		clock.positionAt(400) shouldBe 1_500
	}

	"absorbs drift without jumping or running backwards" {
		for (driftMs in listOf(-300L, 300L)) {
			val clock = DanmakuPlaybackClock()
			clock.sync(positionMs = 10_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 0)
			var previous = clock.positionAt(0)
			for (now in 1L..6_000L) {
				if (now % 100 == 0L) clock.sync(10_000 + driftMs + now, true, 1f, now)
				val position = clock.positionAt(now)
				(position - previous) shouldBeInRange 0L..2L
				previous = position
			}
			abs(previous - (16_000 + driftMs)) shouldBeLessThan 30
		}
	}

	"ignores stale paused samples unless the user seeks" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 4_000, isPlaying = false, playbackSpeed = 1f, nowUptimeMs = 0)
		clock.sync(positionMs = 3_900, isPlaying = false, playbackSpeed = 1f, nowUptimeMs = 100)
		clock.positionAt(400) shouldBe 4_000
		clock.sync(positionMs = 9_000, isPlaying = false, playbackSpeed = 1f, nowUptimeMs = 500)
		clock.positionAt(500) shouldBe 9_000
	}
})
