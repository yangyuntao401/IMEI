package com.immersion.learn

import kotlin.math.roundToLong

/** Small parsed cue before indices are assigned. */
data class RawCue(val startMs: Long, val endMs: Long, val text: String)

/**
 * Parses TTML / WebVTT / SRT subtitle payloads and merges YouTube auto-caption fragments.
 * Pure Kotlin so parsing and merging are covered by JVM unit tests.
 */
object SubtitleParser {
    // A study cue must stay readable in the floating window. YouTube auto
    // captions often have no punctuation and overlapping timings, so merging
    // fragments without a cap can produce a cue lasting minutes.
    private const val MAX_MERGED_DURATION_MS = 10_000L
    private const val MAX_MERGED_WORDS = 28
    private const val MAX_MERGED_CHARS = 190
    private const val MAX_CUE_DURATION_MS = 12_000L
    private const val MAX_CUE_WORDS = 32
    private const val MAX_CUE_CHARS = 220

    private val P_TAG = Regex("(?is)<p\\b([^>]*)>(.*?)</p>")
    private val ATTR_BEGIN = Regex("(?i)\\bbegin\\s*=\\s*[\"']([^\"']+)[\"']")
    private val ATTR_END = Regex("(?i)\\bend\\s*=\\s*[\"']([^\"']+)[\"']")
    private val ATTR_DUR = Regex("(?i)\\bdur\\s*=\\s*[\"']([^\"']+)[\"']")
    private val VTT_TIMING = Regex(
        "(?m)^\\s*((?:\\d{1,2}:)?\\d{1,2}:\\d{2}[.,]\\d{1,3}|\\d{1,2}:\\d{2}[.,]\\d{1,3})\\s*-->\\s*((?:\\d{1,2}:)?\\d{1,2}:\\d{2}[.,]\\d{1,3}|\\d{1,2}:\\d{2}[.,]\\d{1,3})"
    )
    private val TAG = Regex("<[^>]+>")
    private val NUM_ENTITY = Regex("&#(x?[0-9a-fA-F]+);")
    private val MULTI_SPACE = Regex("\\s+")

    fun parse(content: String): List<RawCue> {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return emptyList()
        return when {
            trimmed.contains("WEBVTT", ignoreCase = true) -> parseVtt(trimmed)
            trimmed.contains("-->") -> parseVtt(trimmed)
            else -> parseTtml(trimmed)
        }
    }

    fun parseTtml(xml: String): List<RawCue> {
        val cues = mutableListOf<RawCue>()
        for (match in P_TAG.findAll(xml)) {
            val attrs = match.groupValues[1]
            val body = match.groupValues[2]
            val begin = ATTR_BEGIN.find(attrs)?.groupValues?.get(1)?.let(::parseTimeMs) ?: continue
            val endRaw = ATTR_END.find(attrs)?.groupValues?.get(1)?.let(::parseTimeMs)
            val dur = ATTR_DUR.find(attrs)?.groupValues?.get(1)?.let(::parseTimeMs)
            val end = endRaw ?: dur?.let { begin + it } ?: (begin + 2_000L)
            val text = cleanMarkup(body)
            if (text.isNotBlank()) cues.add(RawCue(begin, maxOf(end, begin + 20L), text))
        }
        if (cues.isNotEmpty()) return cues
        // Some TTML variants use <body><p ...> without namespace or uppercase tags; regex above is case-insensitive
        return emptyList()
    }

    fun parseVtt(vtt: String): List<RawCue> {
        val text = vtt.replace("\r\n", "\n").replace('\r', '\n')
        val timing = VTT_TIMING.find(text)
        val cues = mutableListOf<RawCue>()
        if (timing == null) return cues
        // Walk blocks separated by blank lines.
        val blocks = text.split(Regex("\\n\\s*\\n"))
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            var timingIndex = -1
            var match: MatchResult? = null
            for (i in lines.indices) {
                val m = VTT_TIMING.matchEntire(lines[i]) ?: VTT_TIMING.find(lines[i])?.takeIf { it.range.first == 0 }
                if (m != null) {
                    timingIndex = i
                    match = m
                    break
                }
            }
            val m = match ?: continue
            val start = parseTimeMs(m.groupValues[1]) ?: continue
            val end = parseTimeMs(m.groupValues[2]) ?: continue
            val body = lines.drop(timingIndex + 1).joinToString(" ")
            val cleaned = cleanMarkup(body)
            if (cleaned.isNotBlank()) cues.add(RawCue(start, maxOf(end, start + 20L), cleaned))
        }
        return cues
    }

    fun cleanMarkup(raw: String): String {
        var s = raw
        s = s.replace(Regex("(?i)<br\\s*/?>"), " ")
        s = s.replace(Regex("(?i)</?p[^>]*>"), " ")
        s = s.replace(Regex("<\\d{1,2}:\\d{2}(?::\\d{2})?[.,]\\d{1,3}>"), "")
        s = s.replace(TAG, "")
        s = decodeEntities(s)
        return MULTI_SPACE.replace(s, " ").trim()
    }

    private fun decodeEntities(input: String): String {
        var s = input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
        s = NUM_ENTITY.replace(s) { m ->
            val token = m.groupValues[1]
            val code = try {
                if (token.startsWith("x", ignoreCase = true)) token.drop(1).toInt(16) else token.toInt()
            } catch (_: Exception) {
                return@replace m.value
            }
            if (code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
        }
        return s
    }

    fun parseTimeMs(raw: String): Long? {
        var s = raw.trim().replace(',', '.')
        if (s.isEmpty()) return null
        if (s.endsWith("ms", ignoreCase = true)) {
            return s.dropLast(2).trim().toDoubleOrNull()?.roundToLong()
        }
        if (s.endsWith("s", ignoreCase = true)) {
            return s.dropLast(1).trim().toDoubleOrNull()?.times(1000.0)?.roundToLong()
        }
        val parts = s.split(':')
        return try {
            when (parts.size) {
                3 -> {
                    val h = parts[0].toDouble()
                    val m = parts[1].toDouble()
                    val sec = parts[2].toDouble()
                    ((h * 3600.0 + m * 60.0 + sec) * 1000.0).roundToLong()
                }
                2 -> {
                    val m = parts[0].toDouble()
                    val sec = parts[1].toDouble()
                    ((m * 60.0 + sec) * 1000.0).roundToLong()
                }
                1 -> (parts[0].toDouble() * 1000.0).roundToLong()
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Sorts, removes duplicates and (for auto-generated subtitles) merges fragments that are
     * separated by <150ms when the previous cue has no sentence end and the next begins lowercase.
     */
    fun normalize(rawCues: List<RawCue>, autoGenerated: Boolean): List<SubtitleCue> {
        val sorted = rawCues
            .filter { it.text.isNotBlank() && it.endMs > 0 }
            .sortedBy { it.startMs }
        val merged = mutableListOf<RawCue>()
        for (cue in sorted) {
            val last = merged.lastOrNull()
            if (last == null) {
                merged.add(cue)
                continue
            }
            if (last.text.equals(cue.text, ignoreCase = true)) {
                merged[merged.lastIndex] = last.copy(endMs = maxOf(last.endMs, cue.endMs))
                continue
            }
            val gap = cue.startMs - last.endMs
            if (autoGenerated && gap < 150L) {
                val lastLower = last.text.lowercase()
                val cueLower = cue.text.lowercase()
                if (cueLower.startsWith(lastLower)) {
                    // Rolling auto-caption repeated the previous words and appended more.
                    val replacement = RawCue(last.startMs, maxOf(last.endMs, cue.endMs), cue.text)
                    if (isWithinMergeLimit(replacement)) {
                        merged[merged.lastIndex] = replacement
                    } else {
                        // Keep the existing cue and start a new one with only
                        // the newly appended words, preserving a usable boundary.
                        val suffix = cue.text.drop(last.text.length).trimStart(' ', ',', ';', ':')
                        if (suffix.isNotBlank()) {
                            merged.add(RawCue(cue.startMs, maxOf(cue.endMs, cue.startMs + 20L), suffix))
                        } else {
                            merged[merged.lastIndex] = last.copy(endMs = maxOf(last.endMs, cue.endMs))
                        }
                    }
                    continue
                }
                if (lastLower.startsWith(cueLower)) {
                    merged[merged.lastIndex] = last.copy(endMs = maxOf(last.endMs, cue.endMs))
                    continue
                }
                if (!endsSentence(last.text) && startsWithLowercase(cue.text)) {
                    val joined = RawCue(
                        last.startMs,
                        maxOf(last.endMs, cue.endMs),
                        last.text + " " + cue.text
                    )
                    if (isWithinMergeLimit(joined)) {
                        merged[merged.lastIndex] = joined
                        continue
                    }
                    // Otherwise fall through and start a new cue. Auto captions
                    // may have no sentence punctuation for minutes at a time.
                }
            }
            merged.add(cue)
        }
        val fixed = merged.mapIndexed { i, cue ->
            var end = maxOf(cue.endMs, cue.startMs + 20L)
            val next = merged.getOrNull(i + 1)
            if (next != null && end > next.startMs && next.startMs > cue.startMs) end = next.startMs
            RawCue(cue.startMs, maxOf(end, cue.startMs + 20L), cue.text)
        }
        val split = fixed.flatMap(::splitLongCue)
        return split.mapIndexed { index, cue ->
            SubtitleCue(index, cue.startMs, cue.endMs, cue.text)
        }
    }

    /**
     * Lightweight fragment list for semantic segmentation: sorted, exact
     * duplicates merged, rolling auto-caption repeats collapsed, but no
     * sentence merging. Fragment times are the original caption times.
     */
    fun fragments(rawCues: List<RawCue>, autoGenerated: Boolean): List<RawCue> {
        val sorted = rawCues
            .filter { it.text.isNotBlank() && it.endMs > 0 }
            .sortedBy { it.startMs }
        val out = mutableListOf<RawCue>()
        for (cue in sorted) {
            val last = out.lastOrNull()
            if (last == null) {
                out.add(cue)
                continue
            }
            if (last.text.equals(cue.text, ignoreCase = true)) {
                out[out.lastIndex] = last.copy(endMs = maxOf(last.endMs, cue.endMs))
                continue
            }
            if (autoGenerated) {
                val lastLower = last.text.lowercase()
                val cueLower = cue.text.lowercase()
                if (cueLower.startsWith(lastLower)) {
                    val grown = RawCue(last.startMs, maxOf(last.endMs, cue.endMs), cue.text)
                    if (isWithinMergeLimit(grown)) {
                        out[out.lastIndex] = grown
                    } else {
                        val suffix = cue.text.drop(last.text.length).trimStart(' ', ',', ';', ':')
                        if (suffix.isNotBlank()) {
                            out.add(RawCue(cue.startMs, maxOf(cue.endMs, cue.startMs + 20L), suffix))
                        } else {
                            out[out.lastIndex] = last.copy(endMs = maxOf(last.endMs, cue.endMs))
                        }
                    }
                    continue
                }
                if (lastLower.startsWith(cueLower)) {
                    out[out.lastIndex] = last.copy(endMs = maxOf(last.endMs, cue.endMs))
                    continue
                }
            }
            out.add(cue)
        }
        return out.mapIndexed { i, cue ->
            var end = maxOf(cue.endMs, cue.startMs + 20L)
            val next = out.getOrNull(i + 1)
            if (next != null && end > next.startMs && next.startMs > cue.startMs) end = next.startMs
            RawCue(cue.startMs, maxOf(end, cue.startMs + 20L), cue.text)
        }
    }

    private fun wordCount(text: String): Int =
        text.trim().split(MULTI_SPACE).count { it.isNotBlank() }

    private fun isWithinMergeLimit(cue: RawCue): Boolean =
        cue.endMs - cue.startMs <= MAX_MERGED_DURATION_MS &&
            wordCount(cue.text) <= MAX_MERGED_WORDS &&
            cue.text.length <= MAX_MERGED_CHARS

    /**
     * Splits an over-long source cue into study-sized pieces. This covers
     * manual tracks that contain a whole paragraph in one cue as well as
     * auto-caption tracks whose fragments were already accumulated upstream.
     * Time is allocated in proportion to word count.
     */
    private fun splitLongCue(cue: RawCue): List<RawCue> {
        val words = cue.text.trim().split(MULTI_SPACE).filter { it.isNotBlank() }
        val durationMs = cue.endMs - cue.startMs
        if (durationMs <= MAX_CUE_DURATION_MS &&
            words.size <= MAX_CUE_WORDS &&
            cue.text.length <= MAX_CUE_CHARS
        ) {
            return listOf(cue)
        }
        if (words.size <= 1) return listOf(cue)

        val conjunctions = setOf(
            "and", "but", "so", "because", "which", "that", "when", "if",
            "then", "now", "or", "while", "although", "however"
        )
        val segments = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        for (i in words.indices) {
            current.add(words[i])
            if (i == words.lastIndex) break
            val remaining = words.size - i - 1
            val nextWord = words[i + 1].lowercase().trim(',', ';', ':', '.', '?', '!', '"', '\'')
            val endsClause = words[i].trimEnd('"', '\'', ')', ']').lastOrNull() in listOf('.', '?', '!', ';', ':', ',')
            val shouldCut = when {
                current.size >= 26 -> true
                remaining < 8 -> false
                current.size >= 16 && (endsClause || nextWord in conjunctions) -> true
                else -> false
            }
            if (shouldCut) {
                segments.add(current)
                current = mutableListOf()
            }
        }
        if (current.isNotEmpty()) segments.add(current)
        if (segments.size <= 1) return listOf(cue)

        val result = mutableListOf<RawCue>()
        var cursor = cue.startMs
        var consumedWords = 0
        for ((index, segment) in segments.withIndex()) {
            consumedWords += segment.size
            val end = if (index == segments.lastIndex) {
                cue.endMs
            } else {
                val proportional = cue.startMs + durationMs * consumedWords / words.size
                proportional.coerceAtLeast(cursor + 20L)
            }
            result.add(RawCue(cursor, maxOf(end, cursor + 20L), segment.joinToString(" ")))
            cursor = end
        }
        return result
    }

    fun endsSentence(text: String): Boolean {
        val trimmed = text.trimEnd(' ', '"', '\'', ')', ']', '”', '’')
        val last = trimmed.lastOrNull() ?: return true
        return last == '.' || last == '?' || last == '!'
    }

    private fun startsWithLowercase(text: String): Boolean {
        val c = text.firstOrNull { it.isLetter() } ?: return false
        return c.isLowerCase()
    }
}

/** Maps a playback position to the cue it belongs to; gaps resolve to the cue just finished. */
object CueLocator {
    fun findCueIndex(cues: List<SubtitleCue>, positionMs: Long): Int {
        if (cues.isEmpty()) return -1
        var lo = 0
        var hi = cues.size - 1
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }
}