package org.jellyfin.androidtv.danmaku

import kotlin.math.abs

/**
 * Interpolates media time between player samples so danmaku can animate on the
 * display refresh.
 *
 * Only seeks move the clock discontinuously. Smaller differences are absorbed by
 * running slightly faster or slower, because samples can be stale by a polling
 * interval and jumping to them would visibly shift every comment on screen. For the
 * same reason pausing freezes the clock where it is.
 */
internal class DanmakuPlaybackClock {
	private var anchorPositionMs = 0L
	private var anchorUptimeMs = 0L
	private var discontinuityUptimeMs = Long.MIN_VALUE
	private var rate = 1f
	private var running = false
	private var hasAnchor = false

	fun sync(positionMs: Long, isPlaying: Boolean, playbackSpeed: Float, nowUptimeMs: Long) {
		val speed = playbackSpeed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
		val predictedPositionMs = positionAt(nowUptimeMs)
		val driftMs = positionMs - predictedPositionMs
		val seeked = !hasAnchor || abs(driftMs) >= SEEK_DISCONTINUITY_MS
		if (seeked || isPlaying != running) discontinuityUptimeMs = nowUptimeMs
		anchorPositionMs = if (seeked) positionMs else predictedPositionMs
		anchorUptimeMs = nowUptimeMs
		rate = if (seeked || abs(driftMs) < DRIFT_TOLERANCE_MS) {
			speed
		} else {
			speed * (1f + (driftMs / DRIFT_CORRECTION_MS).coerceIn(-MAX_RATE_CORRECTION, MAX_RATE_CORRECTION))
		}
		running = isPlaying
		hasAnchor = true
	}

	fun positionAt(nowUptimeMs: Long): Long {
		if (!running) return anchorPositionMs
		// A frame's vsync time can precede the sample that resumed playback.
		val uptimeMs = nowUptimeMs.coerceAtLeast(discontinuityUptimeMs)
		return anchorPositionMs + ((uptimeMs - anchorUptimeMs) * rate).toLong()
	}

	private companion object {
		const val SEEK_DISCONTINUITY_MS = 400L
		const val DRIFT_TOLERANCE_MS = 24L
		const val DRIFT_CORRECTION_MS = 1_000f
		const val MAX_RATE_CORRECTION = 0.1f
		const val MIN_PLAYBACK_SPEED = 0.25f
		const val MAX_PLAYBACK_SPEED = 4f
	}
}
