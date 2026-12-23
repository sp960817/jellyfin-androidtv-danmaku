package danmaku

import android.content.Context
import android.widget.Toast
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.danmaku.DanmakuController
import org.jellyfin.androidtv.danmaku.DanmakuItem
import org.jellyfin.androidtv.danmaku.DanmakuMatch
import org.jellyfin.androidtv.danmaku.DanmakuMatchStore
import org.jellyfin.androidtv.danmaku.DanmakuView
import org.jellyfin.androidtv.danmaku.DanmuApiClient
import org.jellyfin.androidtv.preference.UserPreferences
import org.jellyfin.androidtv.ui.playback.PlaybackController
import org.jellyfin.sdk.model.api.BaseItemDto
import java.io.IOException
import java.util.UUID

class DanmakuControllerTests : StringSpec({
	val comments = listOf(DanmakuItem(0, 1, 0xFFFFFF, "hello"))
	val shown = mutableListOf<List<DanmakuItem>>()
	val apiClient = mockk<DanmuApiClient>()
	val store = mockk<DanmakuMatchStore>(relaxed = true)
	val update = slot<Runnable>()
	val playback = mockk<PlaybackController>(relaxed = true)
	var source = "http://source"
	var enabled = false

	fun controller(): DanmakuController {
		val preferences = mockk<UserPreferences>(relaxed = true) {
			every { this@mockk[UserPreferences.danmakuFontSize] } returns 26
			every { this@mockk[UserPreferences.danmakuOpacity] } returns 90
			every { this@mockk[UserPreferences.danmakuDisplayArea] } returns 50
			every { this@mockk[UserPreferences.danmakuSpeed] } returns 1f
			every { this@mockk[UserPreferences.danmakuAllowOverlap] } returns false
			every { this@mockk[UserPreferences.danmakuTimeOffset] } returns 0L
			every { this@mockk[UserPreferences.danmakuApiUrl] } answers { source }
			every { this@mockk[UserPreferences.danmakuEnabled] } answers { enabled }
			every { this@mockk[UserPreferences.danmakuEnabled] = any() } answers { enabled = secondArg() }
		}
		val view = mockk<DanmakuView>(relaxed = true) {
			every { setItems(capture(shown)) } returns Unit
			every { post(capture(update)) } returns true
		}
		val context = mockk<Context>(relaxed = true) {
			every { getString(R.string.danmaku_unmatched) } returns "unmatched"
			every { getString(R.string.danmaku_match_pending) } returns "pending"
		}
		return DanmakuController(context, view, playback, preferences, apiClient, store, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
	}

	beforeTest {
		shown.clear()
		enabled = false
		mockkStatic(Toast::class)
		every { Toast.makeText(any(), any<String>(), any()) } returns mockk(relaxed = true)
		every { Toast.makeText(any(), any<Int>(), any()) } returns mockk(relaxed = true)
		source = "http://source"
		clearMocks(apiClient, store, playback)
		val item = mockk<BaseItemDto>(relaxed = true) { every { id } returns UUID(0, 1) }
		every { playback.currentlyPlayingItem } returns item
		every { store.get(any()) } returns null
		coEvery { apiClient.match(any(), any()) } returns DanmakuMatch(1, "anime", "episode")
		coEvery { apiClient.comments(any(), any()) } returns comments
	}
	afterTest { unmockkStatic(Toast::class) }

	"matching ends after invalid input and can be retried" {
		val blocked = CompletableDeferred<Unit>()
		coEvery { apiClient.match(any(), any()) } coAnswers {
			blocked.await()
			throw IllegalArgumentException("invalid port")
		} andThen DanmakuMatch(1, "anime", "episode")
		val controller = controller()
		controller.toggle()
		controller.getCurrentMatchLabel() shouldBe "pending"
		blocked.complete(Unit)
		controller.getCurrentMatchLabel() shouldBe "unmatched"
		repeat(2) { controller.toggle() }
		controller.getCurrentMatchLabel() shouldBe "anime · episode"
	}

	"a stale match cannot start a download before the next playback poll" {
		val blocked = CompletableDeferred<Unit>()
		coEvery { apiClient.match(any(), any()) } coAnswers {
			blocked.await()
			DanmakuMatch(1, "old", "episode")
		}
		val controller = controller()
		controller.toggle()
		source = "http://second"
		blocked.complete(Unit)
		coVerify(exactly = 0) { apiClient.comments(any(), any()) }
		controller.getCurrentMatchLabel() shouldBe "unmatched"
	}

	"a failed saved match can still be removed and replaced with automatic matching" {
		val saved = DanmakuMatch(42, "old", "episode")
		every { store.get(any()) } returns saved andThen null
		coEvery { apiClient.comments(any(), 42) } throws IOException("gone")
		val controller = controller()
		controller.toggle()
		controller.hasManualMatch() shouldBe true
		controller.getCurrentMatchLabel() shouldBe "old · episode"
		controller.clearManualMatch()
		verify(exactly = 1) { store.remove(UUID(0, 1)) }
		controller.hasManualMatch() shouldBe false
		shown.last() shouldBe comments
	}

	"a late IO failure from a cancelled load cannot replace the new result" {
		val blocked = CompletableDeferred<Unit>()
		coEvery { apiClient.comments(any(), any()) } coAnswers {
			withContext(NonCancellable) { blocked.await() }
			throw IOException("late failure")
		} andThen comments
		val controller = controller()
		controller.toggle()
		controller.clearManualMatch()
		shown.last() shouldBe comments
		blocked.complete(Unit)
		shown.last() shouldBe comments
	}

	"changing the source reloads the same item once and clearing it removes stale text" {
		enabled = true
		val controller = controller()
		controller.start()
		update.captured.run()
		source = "http://second"
		repeat(2) { update.captured.run() }
		coVerify(exactly = 1) { apiClient.comments("http://second", 1) }
		source = ""
		update.captured.run()
		shown.last() shouldBe emptyList()
	}

	"an empty queue clears the previous episode" {
		enabled = true
		val controller = controller()
		controller.start()
		update.captured.run()
		shown.last() shouldBe comments
		every { playback.currentlyPlayingItem } returns null
		update.captured.run()
		shown.last() shouldBe emptyList()
	}

	"disabled danmaku do not poll the video clock or load comments" {
		val controller = controller()
		controller.start()
		repeat(3) { update.captured.run() }
		verify(exactly = 0) { playback.realtimeCurrentPosition }
		coVerify(exactly = 0) { apiClient.match(any(), any()) }
		enabled = true
		update.captured.run()
		shown.last() shouldBe comments
	}

	"a cancelled load that finishes late does not clear newer comments" {
		val blockedRequest = CompletableDeferred<Unit>()
		// Network reads cannot be interrupted, so a cancelled load only fails once the read ends.
		coEvery { apiClient.match(any(), any()) } coAnswers {
			withContext(NonCancellable) { blockedRequest.await() }
			currentCoroutineContext().ensureActive()
			DanmakuMatch(1, "anime", "episode")
		} andThen DanmakuMatch(2, "anime", "episode")

		val controller = controller()
		controller.toggle()
		controller.clearManualMatch()
		shown.last() shouldBe comments

		blockedRequest.complete(Unit)
		shown.last() shouldBe comments
	}

	"turning danmaku off and on again does not request them twice" {
		val controller = controller()
		repeat(3) { controller.toggle() }
		enabled shouldBe true
		coVerify(exactly = 1) { apiClient.comments(any(), any()) }
	}

	"turning danmaku on again retries after a failed load" {
		coEvery { apiClient.comments(any(), any()) } throws IOException("offline") andThen comments
		val controller = controller()
		controller.toggle()
		shown.last() shouldBe emptyList()
		repeat(2) { controller.toggle() }
		shown.last() shouldBe comments
	}
})
