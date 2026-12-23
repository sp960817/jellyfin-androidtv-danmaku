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
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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
	var enabled = false

	fun controller(): DanmakuController {
		val item = mockk<BaseItemDto>(relaxed = true) { every { id } returns UUID(0, 1) }
		val playback = mockk<PlaybackController>(relaxed = true) { every { currentlyPlayingItem } returns item }
		val preferences = mockk<UserPreferences>(relaxed = true) {
			every { this@mockk[UserPreferences.danmakuApiUrl] } returns "http://source"
			every { this@mockk[UserPreferences.danmakuEnabled] } answers { enabled }
			every { this@mockk[UserPreferences.danmakuEnabled] = any() } answers { enabled = secondArg() }
		}
		val view = mockk<DanmakuView>(relaxed = true) { every { setItems(capture(shown)) } returns Unit }
		val store = mockk<DanmakuMatchStore>(relaxed = true)
		every { store.get(any()) } returns null
		val context = mockk<Context>(relaxed = true)
		return DanmakuController(context, view, playback, preferences, apiClient, store, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
	}

	beforeTest {
		shown.clear()
		enabled = false
		mockkStatic(Toast::class)
		every { Toast.makeText(any(), any<String>(), any()) } returns mockk(relaxed = true)
		every { Toast.makeText(any(), any<Int>(), any()) } returns mockk(relaxed = true)
		clearMocks(apiClient)
		coEvery { apiClient.match(any(), any()) } returns DanmakuMatch(1, "anime", "episode")
		coEvery { apiClient.comments(any(), any()) } returns comments
	}
	afterTest { unmockkStatic(Toast::class) }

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
