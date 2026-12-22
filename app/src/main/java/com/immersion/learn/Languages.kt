package com.immersion.learn

/** 支持的字幕/翻译语言。code 同时用作字幕轨语言标签前缀与 ML Kit 语言代码。 */
enum class StudyLanguage(
    val code: String,
    val zhName: String,
    val englishName: String,
    val nativeName: String
) {
    ENGLISH("en", "英语", "English", "English"),
    CHINESE("zh", "中文", "Chinese", "中文"),
    JAPANESE("ja", "日语", "Japanese", "日本語"),
    KOREAN("ko", "韩语", "Korean", "한국어"),
    SPANISH("es", "西班牙语", "Spanish", "Español"),
    FRENCH("fr", "法语", "French", "Français"),
    GERMAN("de", "德语", "German", "Deutsch"),
    INDONESIAN("id", "印尼语", "Indonesian", "Bahasa Indonesia"),
    PORTUGUESE("pt", "葡萄牙语", "Portuguese", "Português"),
    RUSSIAN("ru", "俄语", "Russian", "Русский"),
    ARABIC("ar", "阿拉伯语", "Arabic", "العربية"),
    HINDI("hi", "印地语", "Hindi", "हिन्दी"),
    ITALIAN("it", "意大利语", "Italian", "Italiano"),
    VIETNAMESE("vi", "越南语", "Vietnamese", "Tiếng Việt"),
    THAI("th", "泰语", "Thai", "ไทย"),
    TURKISH("tr", "土耳其语", "Turkish", "Türkçe");

    fun matchesTag(tag: String): Boolean {
        val t = tag.lowercase().replace('_', '-')
        return t == code || t.startsWith("$code-")
    }

    companion object {
        fun fromCode(code: String?, fallback: StudyLanguage): StudyLanguage =
            entries.firstOrNull { it.code == code } ?: fallback
    }
}
