package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.models.Lyrics
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Decodes a downloaded `content` field, which is either an encrypted KRC file or a plain LRC. */
@OptIn(ExperimentalEncodingApi::class)
internal fun parseKugouContent(content: String, isKrc: Boolean): List<Lyrics.LineLyric> {
    val bytes = Base64.Mime.decode(content.trim())
    return if (isKrc || hasKrcHeader(bytes)) parseKrc(decryptKrc(bytes))
    else parseLrc(bytes.decodeToString())
}

private fun hasKrcHeader(bytes: ByteArray): Boolean =
    bytes.size >= 4 && bytes.decodeToString(0, 3).equals("krc", ignoreCase = true)

private fun decryptKrc(bytes: ByteArray): String {
    if (bytes.size <= 4) return ""
    val offset = if (hasKrcHeader(bytes)) 4 else 0
    val decrypted = ByteArray(bytes.size - offset) { i ->
        (bytes[i + offset].toInt() xor KRC_XOR_KEY[i % KRC_XOR_KEY.size].toInt()).toByte()
    }
    return runCatching { inflateZlib(decrypted) }.getOrDefault(decrypted).decodeToString()
}

private fun parseKrc(text: String): List<Lyrics.LineLyric> = text.lines().mapNotNull { raw ->
    val line = raw.trim()
    if (METADATA_TAG_REGEX.containsMatchIn(line)) return@mapNotNull null
    val match = KRC_LINE_REGEX.find(line) ?: return@mapNotNull null
    val (start, duration, words) = match.destructured
    val startMs = start.toLongOrNull() ?: return@mapNotNull null
    val lyric = KRC_WORD_TAG_REGEX.replace(words, "").trim()
    if (lyric.isBlank()) null
    else Lyrics.LineLyric(startMs, startMs + (duration.toLongOrNull() ?: 0L), lyric)
}

private fun parseLrc(text: String): List<Lyrics.LineLyric> {
    val parsed = mutableListOf<Pair<Long, String>>()
    for (raw in text.lines()) {
        val line = raw.trim()
        if (!line.startsWith("[") || METADATA_TAG_REGEX.containsMatchIn(line)) continue

        val matches = LRC_TIMESTAMP_REGEX.findAll(line).toList()
        if (matches.isEmpty()) continue
        val lyric = line.substring(matches.last().range.last + 1).trim()
        if (lyric.isBlank()) continue

        matches.forEach {
            val (minutes, seconds) = it.destructured
            parsed.add(minutes.toLong() * 60_000 + (seconds.toDouble() * 1000).toLong() to lyric)
        }
    }
    val sorted = parsed.sortedBy { it.first }
    return sorted.mapIndexed { i, (start, lyric) ->
        Lyrics.LineLyric(start, sorted.getOrNull(i + 1)?.first ?: (start + 3_000), lyric)
    }
}

/** Optionally drops section headers, then stretches each line up to the next one. */
internal fun tidyLines(
    lines: List<Lyrics.LineLyric>,
    cleanHeaders: Boolean,
): List<Lyrics.LineLyric> {
    val kept = if (cleanHeaders) lines.filterNot { HEADER_REGEX.matches(it.text) } else lines
    return kept.mapIndexed { i, line ->
        val next = kept.getOrNull(i + 1)?.startMs
        if (next != null && next > line.endMs) Lyrics.LineLyric(line.startMs, next, line.text)
        else line
    }
}

internal fun cleanTrackTitle(title: String): String {
    var cleaned = title
    cleaned = VIDEO_AUDIO_ANNOTATION_REGEX.replace(cleaned, "")
    cleaned = BRACKETED_REMASTER_REGEX.replace(cleaned, "")
    cleaned = TRAILING_REMASTER_REGEX.replace(cleaned, "")
    cleaned = TRAILING_LIVE_REGEX.replace(cleaned, "")
    cleaned = FEATURING_REGEX.replace(cleaned, "")
    return MULTI_SPACE_REGEX.replace(cleaned, " ").trim()
}

private val KRC_XOR_KEY = byteArrayOf(
    64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 0xCE.toByte(), 0xD2.toByte(), 110, 105
)

private val HEADER_REGEX = Regex("""^\[.*?\]$""")
private val KRC_LINE_REGEX = Regex("""^\[(\d+),(\d+)\](.*)""")
private val KRC_WORD_TAG_REGEX = Regex("""<\d+,\d+,\d+>""")
private val LRC_TIMESTAMP_REGEX = Regex("""\[(\d{1,2}):(\d{1,2}(?:\.\d{1,3})?)\]""")
private val METADATA_TAG_REGEX = Regex("""^\[(ti|ar|al|by|offset|id|hash|sign|qq|total|length):""", RegexOption.IGNORE_CASE)
private val VIDEO_AUDIO_ANNOTATION_REGEX = Regex("""(?i)\s*[\[(](official\s*(music\s*)?video|video|audio|lyric\s*video|lyrics|visualizer|mv|hd|hq|4k|extended|bonus\s*track|live(\s*at\s*[^\])]+)?)[\])]""")
private val BRACKETED_REMASTER_REGEX = Regex("""(?i)\s*[\[(]remaster(ed)?(\s*\d+)?[\])]""")
private val TRAILING_REMASTER_REGEX = Regex("""(?i)\s*-\s*remaster(ed)?(\s*\d+)?.*$""")
private val TRAILING_LIVE_REGEX = Regex("""(?i)\s*-\s*live(\s*at\s*.*)?$""")
private val FEATURING_REGEX = Regex("""(?i)\s*[\[(](feat\.?|ft\.?)\s*[^\])]+[\])]""")
private val MULTI_SPACE_REGEX = Regex("""\s+""")
