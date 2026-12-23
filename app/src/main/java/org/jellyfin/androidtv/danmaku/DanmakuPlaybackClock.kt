package org.jellyfin.androidtv.danmaku

import kotlin.math.abs

/**
 * Interpolates media time between player samples so danmaku can animate on the
 * display refresh without jumping every time the overlay polls the player.
 *
 * Pause, resume, buffering, speed changes and seeks snap immediately. Small
 * drift while playing is slewed so the clock stays aligned without a visible
 * hitch. The player sample is ignored while frozen unless the user seeks.
 */
internal class DanmakuPlaybackClock(
	private val seekDiscontinuityMs: Long = SEEK_DISCONTINUITY_MS,
	private val slewThresholdMs: Long = SLEW_THRESHOLD_MS,
	private val slewFraction: Float = SLEW_FRACTION,
) {
	private var anchorPositionMs = 0L
	private var anchorUptimeMs = 0L
	private var playbackSpeed = 1f
	private var running = false
	private var hasAnchor = false

	fun sync(
		positionMs: Long,
		isPlaying: Boolean,
		playbackSpeed: Float,
		nowUptimeMs: Long,
	) {
		val safeSpeed = playbackSpeed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
		val predictedPositionMs = positionAt(nowUptimeMs)
		val speedChanged = abs(safeSpeed - this.playbackSpeed) > PLAYBACK_SPEED_EPSILON
		val driftMs = positionMs - predictedPositionMs
		when {
			!hasAnchor -> snap(positionMs, safeSpeed, nowUptimeMs, isPlaying)
			isPlaying != running || speedChanged -> snap(positionMs, safeSpeed, nowUptimeMs, isPlaying)
			abs(driftMs) >= seekDiscontinuityMs -> snap(positionMs, safeSpeed, nowUptimeMs, isPlaying)
			!isPlaying -> {
				if (abs(positionMs - anchorPositionMs) >= seekDiscontinuityMs) {
					snap(positionMs, safeSpeed, nowUptimeMs, isPlaying = false)
				}
			}
			abs(driftMs) >= slewThresholdMs -> {
				anchorPositionMs = predictedPositionMs + (driftMs * slewFraction).toLong()
				anchorUptimeMs = nowUptimeMs
				this.playbackSpeed = safeSpeed
				running = true
			}
		}
		hasAnchor = true
	}

	fun positionAt(nowUptimeMs: Long): Long {
		if (!hasAnchor || !running) return anchorPositionMs
		return anchorPositionMs + ((nowUptimeMs - anchorUptimeMs) * playbackSpeed).toLong()
	}

	private fun snap(
		positionMs: Long,
		playbackSpeed: Float,
		nowUptimeMs: Long,
		isPlaying: Boolean,
	) {
		anchorPositionMs = positionMs
		anchorUptimeMs = nowUptimeMs
		this.playbackSpeed = playbackSpeed
		running = isPlaying
	}

	companion object {
		const val SEEK_DISCONTINUITY_MS = 400L
		const val SLEW_THRESHOLD_MS = 24L
		const val SLEW_FRACTION = 0.35f
		const val MIN_PLAYBACK_SPEED = 0.25f
		const val MAX_PLAYBACK_SPEED = 4f
		const val PLAYBACK_SPEED_EPSILON = 0.001f
	}
}
