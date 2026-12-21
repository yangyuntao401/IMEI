package com.immersion.learn

/** Maps restored punctuation back to the recognizer's word times. */
object SentenceSegmenter {
    private val boundary = Regex("""[.!?]+(?=\s|$)""")
    private val clause = Regex(""",\s+(?=(?:ask|but|and|so|then|however|therefore)\b)""", RegexOption.IGNORE_CASE)
    private val abbreviations = setOf("mr", "mrs", "ms", "dr", "prof", "st", "vs", "etc", "e.g", "i.e")
    private val continuations = setOf("not", "and", "but", "or", "because", "if", "to", "the",
        "a", "an", "of", "for", "that", "with", "when", "than")
    private val address = Regex("""^(?:and\s+so[, ]+)?(?:my\s+(?:fellow|dear)\s+\w+|ladies\s+and\s+gentlemen)[,.!?]?$""",
        RegexOption.IGNORE_CASE)
    private val clauseStarts = setOf("and", "but", "so", "then", "however", "therefore", "ask",
        "i", "you", "we", "he", "she", "they", "it")
    private val dependentEndings = continuations + setOf("what", "my", "your", "our", "their",
        "his", "her", "can", "could", "will", "would", "should", "must", "do", "does", "did", "ask",
        "think", "know", "said", "believe", "hope", "feel", "mean", "guess", "told", "heard")

    private fun clean(word: String) = word.trim(',', '.', '!', '?').lowercase()

    /** Chooses a conservative boundary for continuous speech before an endpoint arrives. */
    fun streamingCut(parts: List<Sentence>, wordTimes: List<Long>, words: List<String>,
                     start: Long, end: Long, allowForcedCut: Boolean = true): Int {
        if (words.size < 6) return 0
        val first = parts.firstOrNull()
        if (parts.size > 1 && first != null) {
            val count = first.text.trim().split(Regex("""\s+""")).size
            if (count >= 3 && words.size - count >= 2 &&
                !isAddress(first.text) && clean(words[count - 1]) !in dependentEndings) return count
        }
        if (end - start < 5000 || words.size < 10) return 0
        val candidates = (3..words.size - 2).filter {
            clean(words[it]) in clauseStarts && clean(words[it - 1]) !in dependentEndings &&
                !isAddress(words.take(it).joinToString(" "))
        }
        if (candidates.isNotEmpty()) return candidates.minByOrNull { index ->
            kotlin.math.abs((wordTimes.getOrNull(index) ?: (start + (end - start) * index / words.size)) - start - 3500)
        } ?: 0
        // Prefer a larger inter-word gap when the sentence is still running.
        if (wordTimes.size == words.size) {
            val gap = (3..words.size - 2).filter {
                clean(words[it - 1]) !in dependentEndings && !isAddress(words.take(it).joinToString(" "))
            }.maxByOrNull { wordTimes[it] - wordTimes[it - 1] }
            if (gap != null && wordTimes[gap] - wordTimes[gap - 1] >= 550) return gap
        }
        return if (allowForcedCut && end - start >= 9000)
            (words.size * 2 / 3).coerceIn(3, words.size - 2) else 0
    }

    fun isAddress(text: String) = address.matches(text.trim())

    fun allowsSpeakerCut(words: List<String>, index: Int): Boolean {
        if (index < 4 || words.size - index < 2) return false
        val last = clean(words[index - 1])
        return last !in dependentEndings && last !in setOf("fellow", "dear", "so", "and") &&
            !isAddress(words.take(index).joinToString(" "))
    }

    /** Re-aligns a committed prefix when the recognizer revises earlier words. */
    fun alignedPrefix(previous: List<String>, current: List<String>): Int {
        if (previous.isEmpty()) return 0
        var row = IntArray(current.size + 1) { it }
        for (word in previous) {
            val next = IntArray(current.size + 1)
            next[0] = row[0] + 1
            for (i in current.indices) next[i + 1] = minOf(next[i] + 1, row[i + 1] + 1,
                row[i] + if (word == current[i]) 0 else 1)
            row = next
        }
        val low = (previous.size - 3).coerceIn(0, current.size)
        val high = (previous.size + 3).coerceIn(low, current.size)
        return (low..high).minByOrNull { row[it] * 4 + kotlin.math.abs(it - previous.size) } ?: low
    }

    fun isUnfinished(text: String): Boolean {
        val words = text.trim().split(Regex("""\s+"""))
        return isAddress(text) || (words.size <= 24 &&
            words.last().trimEnd('.', ',', '!', '?').lowercase() in continuations)
    }

    fun split(text: String, start: Long, end: Long, wordTimes: List<Long>): List<Sentence> {
        if (text.isBlank() || end <= start) return emptyList()
        var lastBoundary = 0
        val prepared = StringBuilder(text)
        for (match in clause.findAll(text)) {
            val left = text.substring(lastBoundary, match.range.first).trim().split(Regex("""\s+""")).size
            val right = text.substring(match.range.last + 1).trim().split(Regex("""\s+""")).size
            if (left >= 7 && right >= 5) {
                prepared.setCharAt(match.range.first, '.')
                val next = match.range.last + 1
                prepared.setCharAt(next, prepared[next].uppercaseChar())
                lastBoundary = next
            }
        }
        val content = prepared.toString()
        val pieces = mutableListOf<String>()
        var from = 0
        for (match in boundary.findAll(content)) {
            val before = content.substring(from, match.range.first)
            val last = before.substringAfterLast(' ').lowercase()
            if (match.value == "." && (last in abbreviations || last.length == 1)) continue
            val to = match.range.last + 1
            val piece = content.substring(from, to).trim()
            if (piece.isNotEmpty()) pieces.add(piece)
            from = to
        }
        content.substring(from).trim().takeIf { it.isNotEmpty() }?.let(pieces::add)
        if (pieces.isEmpty()) return emptyList()
        val counts = pieces.map { it.split(Regex("""\s+""")).size }
        val total = counts.sum()
        var consumed = 0
        val starts = counts.map { count ->
            val time = if (consumed == 0) start else {
                val index = if (wordTimes.size == total) consumed else
                    (consumed.toDouble() * wordTimes.size / total).toInt()
                (wordTimes.getOrNull(index) ?: (start + (end - start) * consumed / total))
                    .coerceIn(start, end - 1)
            }
            consumed += count
            time
        }
        return pieces.mapIndexedNotNull { index, piece ->
            val s = starts[index]
            val e = if (index == pieces.lastIndex) end else (starts[index + 1] - 60).coerceAtLeast(s + 1)
            if (e <= s) null else Sentence(piece, s, e, 0.0)
        }
    }
}
