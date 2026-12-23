package danmaku

import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.danmaku.DanmakuApiException
import org.jellyfin.androidtv.danmaku.DanmuApiClient
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue

class DanmuApiClientTests : StringSpec({
	val client = DanmuApiClient()
	val received = ConcurrentLinkedQueue<String>()
	lateinit var server: HttpServer
	lateinit var source: String

	beforeTest {
		received.clear()
		server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		source = "http://127.0.0.1:${server.address.port}/private"
	}
	afterTest { server.stop(0) }

	fun respond(path: String, body: String, status: Int = 200) {
		server.createContext("/private/api/v2/$path") { exchange ->
			exchange.use {
				val payload = it.requestBody.bufferedReader().readText()
				received.add("${it.requestMethod} ${it.requestURI} $payload".trim())
				val bytes = body.toByteArray()
				it.sendResponseHeaders(status, bytes.size.toLong())
				it.responseBody.write(bytes)
			}
		}
	}

	"matches and loads an episode from a token path, merging repeated text" {
		respond("match", """{"success":true,"matches":[null,{"episodeId":"32","animeTitle":"中文"}]}""")
		respond("comment/32", """{"comments":[{"p":"2,1,0,x","m":"你好"},{"p":"1,1,0,x","m":"你好"}]}""")
		server.start()
		val match = client.match(source, "中文 S01E03")
		match.animeTitle shouldBe "中文"
		val item = client.comments(source, match.episodeId).single()
		item.text shouldBe "你好 ×2"
		item.timeMs shouldBe 1_000L
		received.toList() shouldBe listOf(
			"""POST /private/api/v2/match {"fileName":"中文 S01E03"}""",
			"GET /private/api/v2/comment/32?withRelated=true&chConvert=1&format=json",
		)
	}

	"encodes search terms and does not duplicate the API suffix" {
		respond("search/episodes", """{"animes":[{"animeTitle":"a","episodes":[{"episodeId":1}]}]}""")
		server.start()
		client.searchEpisodes("$source/api/v2/", " A&B + ").single().animeTitle shouldBe "a"
		received.single() shouldBe "GET /private/api/v2/search/episodes?anime=A%26B+%2B"
	}

	"reports error status without passing token-bearing responses to the UI" {
		respond("comment/1", "Not found: /private/api/v2/comment/1", 404)
		respond("comment/2", """{"success":false,"errorMessage":"invalid key: private"}""")
		server.start()
		val http = shouldThrow<DanmakuApiException> { client.comments(source, 1) }
		http.formatArgs.toList() shouldBe listOf(404)
		http.message shouldBe null
		val failure = shouldThrow<DanmakuApiException> { client.comments(source, 2) }
		failure.formatArgs.isEmpty() shouldBe true
		failure.message shouldBe null
	}
})
