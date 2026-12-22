package com.immersion.learn

/** Extracts an 11-character YouTube video id from arbitrary share text. */
object YouTubeUrlParser {
    private val URL_ID = Regex(
        "(?i)(?:youtube\\.com/(?:watch\\?[^#\\s]*v=|shorts/|live/|embed/|v/)|youtu\\.be/)([A-Za-z0-9_-]{11})"
    )
    private val QUERY_ID = Regex("(?i)[?&]v=([A-Za-z0-9_-]{11})")
    private val RAW_ID = Regex("^[A-Za-z0-9_-]{11}$")

    fun parseVideoId(shareText: String?): String? {
        if (shareText.isNullOrBlank()) return null
        val text = shareText.trim()
        URL_ID.find(text)?.let { return it.groupValues[1] }
        QUERY_ID.find(text)?.let { return it.groupValues[1] }
        return text.takeIf { RAW_ID.matches(it) }
    }

    fun watchUrl(videoId: String): String = "https://www.youtube.com/watch?v=$videoId"
}