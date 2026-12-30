package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.testing.jsonResponse
import dev.brahmkshatriya.echo.testing.test
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class KugouExtensionTest {

    @Test
    fun decryptsKrc() {
        val lines = parseKugouContent(KRC, isKrc = true)

        assertEquals(listOf("Hello world", "Bye"), lines.map { it.text })
        assertEquals(listOf(1_000L, 3_000L), lines.map { it.startMs })
        assertEquals(3_000L, tidyLines(lines, false).first().endMs)
    }

    @Test
    fun parsesLrc() {
        // "[00:01.50]Hi" followed by "[00:04]Bye"
        val lines = parseKugouContent("WzAwOjAxLjUwXUhpClswMDowNF1CeWU=", isKrc = false)

        assertEquals(listOf(1_500L, 4_000L), lines.map { it.startMs })
        assertEquals(listOf("Hi", "Bye"), lines.map { it.text })
    }

    @Test
    fun searchRemovesDuplicateHashes() = runTest {
        kugou.test(
            start = true,
            configure = {
                id = "kugou_lyrics"
                packageId = "dev.brahmkshatriya.echo.extension.kugou_lyrics"
                name = "Kugou"
                version = "1.0.0"
                permissions { http("mobileservice.kugou.com", "krcs.kugou.com") }
                http { jsonResponse("""{"data":{"info":[$SONG,$SONG]}}""") }
            },
        ) {
            val items: List<Lyrics> = extension.searchLyrics("Song").items

            assertEquals(listOf("abc"), items.map { it.id })
        }
    }

    private companion object {
        const val SONG = """{"hash":"abc","songname":"Song"}"""
        const val KRC = "a3JjMTjb6lmXhn6Jnn2+yETkWllwl1BCbrrBdoEHMx/DPlI7MzWTYjJyaCThdkhTn5xkPvR2KdJXdtFOCfSYH1vZbpv4VGY="
    }
}
