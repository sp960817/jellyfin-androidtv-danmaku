package org.jellyfin.androidtv.danmaku

import androidx.annotation.StringRes
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import org.jellyfin.androidtv.R

// HTTP errors can echo a private token path. Only expose localized errors and status codes.
internal class DanmakuApiException(
	@param:StringRes val messageRes: Int,
	vararg val formatArgs: Any,
) : IOException()

class DanmuApiClient {
	suspend fun match(apiUrl: String, fileName: String): DanmakuMatch = withContext(Dispatchers.IO) {
		val payload = JsonObject(mapOf("fileName" to JsonPrimitive(fileName))).toString()
		val root = request(endpoint(apiUrl, "match"), R.string.danmaku_match_failed, payload)
		(root["matches"] as? JsonArray).orEmpty().firstNotNullOfOrNull { element ->
			val match = element as? JsonObject ?: return@firstNotNullOfOrNull null
			DanmakuMatch(
				episodeId = match.primitive("episodeId")?.longOrNull ?: return@firstNotNullOfOrNull null,
				animeTitle = match.text("animeTitle").orEmpty(),
				episodeTitle = match.text("episodeTitle").orEmpty(),
			)
		} ?: throw DanmakuApiException(R.string.danmaku_match_not_found)
	}

	suspend fun comments(apiUrl: String, episodeId: Long): List<DanmakuItem> = withContext(Dispatchers.IO) {
		val url = endpoint(apiUrl, "comment/$episodeId?withRelated=true&chConvert=1&format=json")
		val root = request(url, R.string.danmaku_load_failed)
		val items = parseDanmakuComments(root)
		ensureActive()
		mergeRepeatedDanmaku(items)
	}

	suspend fun searchEpisodes(apiUrl: String, anime: String): List<DanmakuAnimeCandidate> = withContext(Dispatchers.IO) {
		val encodedAnime = URLEncoder.encode(anime.trim(), Charsets.UTF_8.name())
		val root = request(endpoint(apiUrl, "search/episodes?anime=$encodedAnime"), R.string.danmaku_search_failed)
		parseDanmakuEpisodeSearch(root)
	}

	private fun endpoint(apiUrl: String, path: String): String {
		return "${normalizeDanmuApiBaseUrl(apiUrl)}/$path"
	}

	private suspend fun request(url: String, @StringRes failure: Int, body: String? = null): JsonObject {
		val connection = URL(url).openConnection() as? HttpURLConnection ?: throw DanmakuApiException(failure)
		try {
			connection.connectTimeout = CONNECT_TIMEOUT_MS
			connection.readTimeout = READ_TIMEOUT_MS
			connection.setRequestProperty("Accept", "application/json")
			if (body != null) {
				connection.requestMethod = "POST"
				connection.doOutput = true
				connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
				connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body) }
			}
			return connection.readResponse(failure)
		} finally {
			connection.disconnect()
		}
	}

	@OptIn(ExperimentalSerializationApi::class)
	private suspend fun HttpURLConnection.readResponse(@StringRes failure: Int): JsonObject {
		val status = responseCode
		if (status !in HttpURLConnection.HTTP_OK until HttpURLConnection.HTTP_MULT_CHOICE) {
			errorStream?.close()
			throw DanmakuApiException(R.string.danmaku_request_failed, status)
		}
		// Decode once from the stream without retaining a second copy of the episode as a String.
		currentCoroutineContext().ensureActive()
		val root = inputStream.use { Json.decodeFromStream<JsonObject>(it) }
		currentCoroutineContext().ensureActive()
		if (root.primitive("success")?.booleanOrNull == false) throw DanmakuApiException(failure)
		return root
	}

	private companion object {
		const val CONNECT_TIMEOUT_MS = 10_000
		const val READ_TIMEOUT_MS = 30_000
	}
}

private fun JsonObject.primitive(key: String) = this[key] as? JsonPrimitive
private fun JsonObject.text(key: String) = primitive(key)?.takeIf { it.isString }?.content

internal fun parseDanmakuEpisodeSearch(root: JsonObject): List<DanmakuAnimeCandidate> {
	return (root["animes"] as? JsonArray).orEmpty().mapNotNull { animeElement ->
		val animeObject = animeElement as? JsonObject ?: return@mapNotNull null
		val title = animeObject.text("animeTitle").orEmpty()
		if (title.isBlank()) return@mapNotNull null
		val episodes = (animeObject["episodes"] as? JsonArray).orEmpty().mapNotNull episode@{ episodeElement ->
			val episodeObject = episodeElement as? JsonObject ?: return@episode null
			val episodeId = episodeObject.primitive("episodeId")?.longOrNull
				?: return@episode null
			DanmakuEpisodeCandidate(
				episodeId = episodeId,
				episodeTitle = episodeObject.text("episodeTitle").orEmpty(),
			)
		}
		if (episodes.isEmpty()) return@mapNotNull null
		DanmakuAnimeCandidate(
			animeTitle = title,
			typeDescription = animeObject.text("typeDescription").orEmpty(),
			episodes = episodes,
		)
	}
}

internal fun normalizeDanmuApiBaseUrl(apiUrl: String): String {
	val base = apiUrl.trim().trimEnd('/')
	if (base.isBlank()) throw DanmakuApiException(R.string.danmaku_api_required)
	return if (base.endsWith("/api/v2")) base else "$base/api/v2"
}

internal fun parseDanmakuComments(root: JsonObject): List<DanmakuItem> {
	val comments = root["comments"] as? JsonArray ?: return emptyList()
	val items = comments.mapNotNullTo(ArrayList<DanmakuItem>(comments.size)) { element ->
		val item = element as? JsonObject ?: return@mapNotNullTo null
		val packed = item.text("p")?.split(',', limit = 4)
		val timeMs = packed?.getOrNull(0)?.toDoubleOrNull()?.times(1000)?.takeIf(Double::isFinite)?.toLong()
			?: item.primitive("progress")?.longOrNull
			?: return@mapNotNullTo null
		val text = item.text("m")
			?: item.text("content")
			?: return@mapNotNullTo null
		val mode = packed?.getOrNull(1)?.trim()?.toIntOrNull() ?: item.primitive("mode")?.intOrNull ?: 1
		if (text.isBlank() || isScriptedDanmaku(mode)) return@mapNotNullTo null
		DanmakuItem(
			timeMs = timeMs.coerceAtLeast(0),
			mode = mode,
			color = packed?.getOrNull(2)?.trim()?.toIntOrNull() ?: item.primitive("color")?.intOrNull ?: 0xFFFFFF,
			text = singleLineDanmakuText(text),
		)
	}
	items.sortBy(DanmakuItem::timeMs)
	return items
}
