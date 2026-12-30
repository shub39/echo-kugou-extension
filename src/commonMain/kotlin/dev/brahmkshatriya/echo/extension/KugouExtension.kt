package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.Extension
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.toFeedPage
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json

@Extension("kugou_lyrics")
val kugou = extension {
    val cleanHeaders by settings.switch(
        key = "clean_headers",
        title = "Clean Section Headers",
        default = false,
        summary = "Removes bracketed section tags like [Verse], [Chorus] from lyrics.",
    )
    val preferKrc by settings.switch(
        key = "prefer_krc",
        title = "Prefer KRC Decryption",
        default = false,
        summary = "Prefers Kugou proprietary KRC format for more precise timing.",
    )

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    // Returns null on any failure so that the next fallback can run.
    suspend fun httpGet(url: String, vararg params: Pair<String, String>): String? = try {
        val response = http.get(url) {
            header("User-Agent", USER_AGENT)
            params.forEach { (name, value) -> parameter(name, value) }
        }
        if (response.status.value in 200..299) response.bodyAsText() else null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    suspend fun searchSongs(
        query: String,
        page: Int = 1,
        pageSize: Int = 8,
    ): List<KugouSearchResponse.Info> {
        if (query.isBlank()) return emptyList()
        val body = httpGet(
            SEARCH_URL,
            "version" to "9108",
            "plat" to "0",
            "pagesize" to pageSize.toString(),
            "page" to page.toString(),
            "showtype" to "0",
            "keyword" to query.trim(),
        ) ?: return emptyList()
        return runCatching { json.decodeFromString<KugouSearchResponse>(body).data.info }
            .getOrDefault(emptyList())
    }

    // Echo needs unique ids in a lyrics list.
    fun toLyricsList(songs: List<KugouSearchResponse.Info>): List<Lyrics> =
        songs.distinctBy { it.hash }.map {
            Lyrics(id = it.hash, title = it.songname, subtitle = it.singername)
        }

    suspend fun findTrack(track: Track): List<KugouSearchResponse.Info> {
        val rawTitle = track.title.trim()
        val title = cleanTrackTitle(rawTitle)
        val artist = track.artists.firstOrNull()?.name?.trim().orEmpty()

        var hits = searchSongs("$title $artist")
        if (hits.isEmpty() && title != rawTitle) hits = searchSongs("$rawTitle $artist")
        if (hits.isEmpty() && artist.isNotBlank()) hits = searchSongs(title)
        return hits
    }

    suspend fun fetchCandidates(hash: String): List<KugouHashSearchResponse.Candidate> {
        if (hash.isBlank()) return emptyList()
        val body = httpGet(
            LYRICS_SEARCH_URL,
            "ver" to "1",
            "man" to "yes",
            "client" to "mobi",
            "hash" to hash,
        ) ?: return emptyList()
        return runCatching { json.decodeFromString<KugouHashSearchResponse>(body).candidates }
            .getOrDefault(emptyList())
    }

    suspend fun downloadLines(
        candidate: KugouHashSearchResponse.Candidate,
    ): List<Lyrics.LineLyric> {
        val formats = if (preferKrc.value) listOf("krc", "lrc") else listOf("lrc", "krc")
        for (format in formats) {
            val body = httpGet(
                DOWNLOAD_URL,
                "ver" to "1",
                "man" to "yes",
                "client" to "pc",
                "fmt" to format,
                "id" to candidate.id,
                "accesskey" to candidate.accesskey,
            ) ?: continue
            val lines = runCatching {
                val download = json.decodeFromString<KugouSearchCandidateDownloadResponse>(body)
                if (download.status != 200 || download.content.isBlank()) emptyList()
                else parseKugouContent(download.content, isKrc = format == "krc")
            }.getOrDefault(emptyList())
            if (lines.isNotEmpty()) return lines
        }
        return emptyList()
    }

    lyrics {
        forTrack { track, _ ->
            toLyricsList(findTrack(track)).toFeedPage()
        }

        search { query, cursor ->
            val page = cursor?.toIntOrNull() ?: 1
            val songs = searchSongs(query, page, PAGE_SIZE)
            toLyricsList(songs).toFeedPage(
                nextCursor = if (songs.size >= PAGE_SIZE) (page + 1).toString() else null
            )
        }

        load { lyrics ->
            var hash = lyrics.id.trim()

            // Anything other than an MD5 hash has to be resolved through a search first.
            if (!HASH_REGEX.matches(hash)) {
                val query = "${lyrics.title} ${lyrics.subtitle.orEmpty()}"
                hash = searchSongs(query).firstOrNull()?.hash ?: hash
            }

            var candidates = fetchCandidates(hash)
            if (candidates.isEmpty()) {
                val other = searchSongs(cleanTrackTitle(lyrics.title))
                    .firstOrNull { it.hash != hash }
                if (other != null) candidates = fetchCandidates(other.hash)
            }
            check(candidates.isNotEmpty()) { "No lyric candidates found for song" }

            var lines = emptyList<Lyrics.LineLyric>()
            for (candidate in candidates.sortedByDescending { it.score }) {
                lines = downloadLines(candidate)
                if (lines.isNotEmpty()) break
            }
            check(lines.isNotEmpty()) { "Failed to download or parse lyrics from candidates" }

            lyrics.copy(content = Lyrics.Line(tidyLines(lines, cleanHeaders.value)))
        }
    }
}

private const val SEARCH_URL = "https://mobileservice.kugou.com/api/v3/search/song"
private const val LYRICS_SEARCH_URL = "https://krcs.kugou.com/search"
private const val DOWNLOAD_URL = "https://krcs.kugou.com/download"
private const val PAGE_SIZE = 20
private const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
private val HASH_REGEX = Regex("^[a-fA-F0-9]{32}$")
