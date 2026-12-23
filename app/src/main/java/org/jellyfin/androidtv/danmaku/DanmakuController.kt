package org.jellyfin.androidtv.danmaku

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.annotation.StringRes
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.preference.UserPreferences
import org.jellyfin.androidtv.ui.playback.PlaybackController
import timber.log.Timber

class DanmakuController @JvmOverloads constructor(
	private val context: Context,
	private val view: DanmakuView,
	private val playbackController: PlaybackController,
	private val preferences: UserPreferences,
	private val apiClient: DanmuApiClient = DanmuApiClient(),
	private val matchStore: DanmakuMatchStore = DanmakuMatchStore(context),
	private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
	private class Target(val itemId: UUID, val apiUrl: String)

	private var target: Target? = null
	private var wasEnabled = false
	private var loadJob: Job? = null
	private var searchJob: Job? = null
	private var commentsLoaded = false
	private var activeDialog: AlertDialog? = null
	private var currentMatch: DanmakuMatch? = null
	private var manualMatchActive = false
	private var released = false

	private val update = object : Runnable {
		override fun run() {
			if (released) return
			val enabled = preferences[UserPreferences.danmakuEnabled]
			syncTarget(enabled)
			if (enabled && commentsLoaded) syncPlayback()
			view.postDelayed(this, if (enabled) PLAYBACK_SYNC_INTERVAL_MS else DISABLED_INTERVAL_MS)
		}
	}

	private fun syncPlayback() = view.syncPlayback(
		positionMs = playbackController.realtimeCurrentPosition,
		isPlaying = playbackController.isPlaying,
		playbackSpeed = playbackController.playbackSpeed,
	)

	// Invalidate dialogs and requests together, including when the queue becomes empty.
	private fun syncTarget(enabled: Boolean) {
		val itemId = playbackController.currentlyPlayingItem?.id
		val apiUrl = preferences[UserPreferences.danmakuApiUrl]
		val changed = target?.itemId != itemId || (itemId != null && target?.apiUrl != apiUrl)
		if (changed) {
			loadJob?.cancel()
			cancelSearch()
			target = itemId?.let { Target(it, apiUrl) }
			currentMatch = null
			manualMatchActive = false
			showComments(emptyList(), loaded = false)
		}
		view.visibility = if (enabled) View.VISIBLE else View.GONE
		if (enabled && (changed || !wasEnabled)) {
			applyPreferences()
			if (!commentsLoaded && loadJob?.isActive != true) loadCurrentItem()
		}
		wasEnabled = enabled
	}

	private fun isCurrent(request: Target): Boolean =
		!released && target === request && request.itemId == playbackController.currentlyPlayingItem?.id &&
			request.apiUrl == preferences[UserPreferences.danmakuApiUrl]

	private fun cancelSearch() {
		searchJob?.cancel()
		activeDialog?.dismiss()
		activeDialog = null
	}

	fun start() {
		view.removeCallbacks(update)
		view.post(update)
	}

	fun toggle(): Boolean {
		val enable = !preferences[UserPreferences.danmakuEnabled]
		if (enable && preferences[UserPreferences.danmakuApiUrl].isBlank()) {
			Toast.makeText(context, R.string.danmaku_api_required, Toast.LENGTH_LONG).show()
			return false
		}
		preferences[UserPreferences.danmakuEnabled] = enable
		syncTarget(enable)
		// Do not wait for the slower disabled poll before resuming playback.
		view.removeCallbacks(update)
		view.post(update)
		Toast.makeText(context, if (enable) R.string.danmaku_turned_on else R.string.danmaku_turned_off, Toast.LENGTH_SHORT).show()
		return enable
	}

	fun refresh() {
		applyPreferences()
		view.invalidate()
	}

	fun getCurrentMatchLabel(): String = currentMatch?.let { match ->
		listOf(match.animeTitle, match.episodeTitle).filter(String::isNotBlank).joinToString(" · ")
	}.orEmpty().ifBlank {
		context.getString(if (loadJob?.isActive == true) R.string.danmaku_match_pending else R.string.danmaku_unmatched)
	}

	fun hasManualMatch(): Boolean = manualMatchActive

	fun showManualSearch() {
		syncTarget(preferences[UserPreferences.danmakuEnabled])
		val request = target ?: return
		val item = playbackController.currentlyPlayingItem ?: return
		if (request.apiUrl.isBlank()) {
			Toast.makeText(context, R.string.danmaku_api_required, Toast.LENGTH_LONG).show()
			return
		}
		cancelSearch()
		val input = EditText(context).apply {
			setText(item.seriesName ?: item.name.orEmpty())
			setSelectAllOnFocus(true)
			isSingleLine = true
			inputType = InputType.TYPE_CLASS_TEXT
			val padding = (DIALOG_INPUT_PADDING_DP * resources.displayMetrics.density).toInt()
			setPadding(padding, padding, padding, padding)
		}
		activeDialog = AlertDialog.Builder(context)
			.setTitle(R.string.danmaku_manual_search)
			.setMessage(R.string.danmaku_manual_search_hint)
			.setView(input)
			.setNegativeButton(android.R.string.cancel, null)
			.setPositiveButton(R.string.danmaku_search) { _, _ -> searchManualMatches(request, input.text.toString()) }
			.create()
			.apply {
				setOnDismissListener { if (activeDialog === this) activeDialog = null }
				show()
			}
	}

	fun clearManualMatch() {
		val request = target ?: return
		if (!isCurrent(request)) return
		cancelSearch()
		matchStore.remove(request.itemId)
		manualMatchActive = false
		currentMatch = null
		showComments(emptyList(), loaded = false)
		loadCurrentItem()
		Toast.makeText(context, R.string.danmaku_auto_match_restored, Toast.LENGTH_SHORT).show()
	}

	fun release() {
		released = true
		cancelSearch()
		view.removeCallbacks(update)
		scope.cancel()
		view.setItems(emptyList())
	}

	// Unlike a cancelled suspension, a late network error can arrive as an ordinary IOException.
	private suspend fun Target.ensureCurrent() {
		currentCoroutineContext().ensureActive()
		if (!isCurrent(this)) throw CancellationException("Danmaku target changed")
	}

	private fun launchRequest(request: Target, @StringRes fallback: Int, action: suspend () -> Unit) = scope.launch {
		try {
			action()
		} catch (error: IOException) {
			reportError(request, error, fallback)
		} catch (error: IllegalArgumentException) {
			// Includes malformed JSON and malformed addresses such as an out-of-range port.
			reportError(request, error, fallback)
		} catch (error: SecurityException) {
			reportError(request, error, fallback)
		}
	}

	private suspend fun reportError(request: Target, error: Exception, @StringRes fallback: Int) {
		request.ensureCurrent()
		// Exception messages may include the full source URL.
		Timber.w("Danmaku request failed (%s)", error.javaClass.simpleName)
		Toast.makeText(context, describe(error, fallback), Toast.LENGTH_LONG).show()
	}

	private fun loadCurrentItem(selection: DanmakuMatch? = null) {
		val request = target ?: return
		val item = playbackController.currentlyPlayingItem ?: return
		if (!isCurrent(request) || request.apiUrl.isBlank()) return
		loadJob?.cancel()
		loadJob = launchRequest(request, R.string.danmaku_load_failed) {
			val saved = if (selection == null) matchStore.get(item.id) else null
			// A broken saved episode must still be removable from the player menu.
			if (saved != null) {
				currentMatch = saved
				manualMatchActive = true
			}
			val match = selection ?: saved ?: apiClient.match(request.apiUrl, item.toDanmakuFileName())
			request.ensureCurrent()
			val comments = apiClient.comments(request.apiUrl, match.episodeId)
			request.ensureCurrent()
			if (selection != null) matchStore.set(item.id, match)
			currentMatch = match
			manualMatchActive = selection != null || saved != null
			showComments(comments, loaded = true)
			val message = if (selection != null) R.string.danmaku_manual_match_loaded else R.string.danmaku_loaded
			Toast.makeText(context, context.getString(message, comments.size), Toast.LENGTH_SHORT).show()
		}
	}

	private fun searchManualMatches(request: Target, query: String) {
		if (query.isBlank() || !isCurrent(request)) return
		Toast.makeText(context, R.string.danmaku_searching, Toast.LENGTH_SHORT).show()
		searchJob?.cancel()
		searchJob = launchRequest(request, R.string.danmaku_search_failed) {
			val candidates = apiClient.searchEpisodes(request.apiUrl, query)
			request.ensureCurrent()
			if (candidates.isEmpty()) {
				Toast.makeText(context, R.string.danmaku_search_no_results, Toast.LENGTH_LONG).show()
			} else {
				showAnimeCandidates(request, candidates)
			}
		}
	}

	private fun showAnimeCandidates(request: Target, candidates: List<DanmakuAnimeCandidate>) {
		if (released) return
		val labels = candidates.map { candidate ->
			buildString {
				append(candidate.animeTitle)
				if (candidate.typeDescription.isNotBlank()) append("\n${candidate.typeDescription}")
				append(context.getString(R.string.danmaku_episode_count, candidate.episodes.size))
			}
		}.toTypedArray()
		activeDialog?.dismiss()
		activeDialog = AlertDialog.Builder(context)
			.setTitle(R.string.danmaku_choose_program)
			.setItems(labels) { _, index -> showEpisodeCandidates(request, candidates[index]) }
			.setNegativeButton(android.R.string.cancel, null)
			.create()
			.apply {
				setOnDismissListener { if (activeDialog === this) activeDialog = null }
				show()
			}
	}

	private fun showEpisodeCandidates(request: Target, candidate: DanmakuAnimeCandidate) {
		if (!isCurrent(request)) return
		val currentEpisode = playbackController.currentlyPlayingItem?.indexNumber?.minus(1) ?: 0
		val initialIndex = currentEpisode.coerceIn(0, candidate.episodes.lastIndex)
		val labels = candidate.episodes.map { episode ->
			episode.episodeTitle.ifBlank { context.getString(R.string.danmaku_episode_unknown) }
		}.toTypedArray()
		activeDialog?.dismiss()
		activeDialog = AlertDialog.Builder(context)
			.setTitle(context.getString(R.string.danmaku_choose_episode, candidate.animeTitle))
			.setSingleChoiceItems(labels, initialIndex) { dialog, index ->
				dialog.dismiss()
				if (isCurrent(request)) {
					val episode = candidate.episodes[index]
					loadCurrentItem(DanmakuMatch(episode.episodeId, candidate.animeTitle, episode.episodeTitle))
				}
			}
			.setNegativeButton(android.R.string.cancel, null)
			.create()
			.apply {
				setOnShowListener { listView.setSelection(initialIndex) }
				setOnDismissListener { if (activeDialog === this) activeDialog = null }
				show()
			}
	}

	private fun showComments(comments: List<DanmakuItem>, loaded: Boolean) {
		commentsLoaded = loaded
		if (comments.isNotEmpty() && preferences[UserPreferences.danmakuEnabled]) syncPlayback()
		view.setItems(comments)
	}

	@Suppress("SpreadOperator")
	private fun describe(error: Exception, @StringRes fallback: Int): String = when (error) {
		is DanmakuApiException -> context.getString(error.messageRes, *error.formatArgs)
		else -> context.getString(fallback)
	}

	private fun applyPreferences() {
		view.fontSizeSp = preferences[UserPreferences.danmakuFontSize]
		view.opacityPercent = preferences[UserPreferences.danmakuOpacity]
		view.displayAreaPercent = preferences[UserPreferences.danmakuDisplayArea]
		view.speed = preferences[UserPreferences.danmakuSpeed]
		view.allowOverlap = preferences[UserPreferences.danmakuAllowOverlap]
		view.timeOffsetMs = preferences[UserPreferences.danmakuTimeOffset]
	}

	private companion object {
		const val PLAYBACK_SYNC_INTERVAL_MS = 100L
		const val DISABLED_INTERVAL_MS = 500L
		const val DIALOG_INPUT_PADDING_DP = 24
	}
}
