package danmaku

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.danmaku.DanmakuPlaybackClock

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

	"freezes immediately when playback pauses or buffers" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 5_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 1_000)
		clock.sync(positionMs = 5_180, isPlaying = false, playbackSpeed = 1f, nowUptimeMs = 1_200)
		clock.positionAt(1_800) shouldBe 5_180
	}

	"snaps on resume so comments stay aligned with the player" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 5_000, isPlaying = false, playbackSpeed = 1f, nowUptimeMs = 1_000)
		clock.sync(positionMs = 5_040, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 1_400)
		clock.positionAt(1_400) shouldBe 5_040
		clock.positionAt(1_500) shouldBe 5_140
	}

	"snaps when the player seeks" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 1_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 0)
		clock.sync(positionMs = 8_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 200)
		clock.positionAt(200) shouldBe 8_000
	}

	"snaps when playback speed changes" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 1_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 0)
		clock.sync(positionMs = 1_200, isPlaying = true, playbackSpeed = 1.5f, nowUptimeMs = 200)
		clock.positionAt(200) shouldBe 1_200
		clock.positionAt(400) shouldBe 1_500
	}

	"slews small drift instead of jumping on every sample" {
		val clock = DanmakuPlaybackClock()
		clock.sync(positionMs = 1_000, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 0)
		clock.sync(positionMs = 1_280, isPlaying = true, playbackSpeed = 1f, nowUptimeMs = 250)
		val corrected = clock.positionAt(250)
		corrected shouldBeGreaterThan 1_250
		corrected shouldBeLessThan 1_280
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
