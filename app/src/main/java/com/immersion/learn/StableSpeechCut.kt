package com.immersion.learn

/** Requires a boundary to survive a second recognition update before committing it. */
class StableSpeechCut {
    private var candidate = ""
    private var candidateAt = 0L
    private var lastProbe = 0L

    fun shouldProbe(decodedMs: Long, wordCount: Int): Boolean {
        if (decodedMs - lastProbe < 640 || wordCount < 6) return false
        lastProbe = decodedMs
        return true
    }

    fun confirm(words: List<String>, cut: Int, decodedMs: Long, stabilityMs: Long = 320): Int {
        val signature = words.take(cut).joinToString(" ")
        val stable = signature.isNotBlank() && candidate.isNotBlank() &&
            (signature == candidate || signature.startsWith("$candidate "))
        if (stable && decodedMs - candidateAt >= stabilityMs) {
            val count = candidate.split(' ').size.coerceAtMost(cut)
            candidate = ""
            return count
        }
        if (signature != candidate) {
            candidate = signature
            candidateAt = decodedMs
        }
        return 0
    }

    fun reset() {
        candidate = ""
        candidateAt = 0
        lastProbe = 0
    }
}
