package com.immersion.learn

/** 双向语境 Prompt 与输出清理（纯 Kotlin，可 JVM 单测）。 */
object TranslationPrompt {
    const val SYSTEM_PROMPT =
        "你是一个英译中字幕翻译引擎。结合前后文语境，将当前英文句子精准、自然地翻译为简体中文。只输出当前句的中文译文，严禁翻译前后文，严禁输出任何解释或多余符号。"

    fun systemPrompt(source: StudyLanguage, target: StudyLanguage): String =
        "You are a subtitle translation engine. Translate the current sentence from " +
            "${source.englishName} into ${target.englishName}, using the surrounding " +
            "context only to resolve meaning. Output only the ${target.englishName} " +
            "translation of the current sentence. Do not translate the context. " +
            "Do not add explanations, labels, or extra symbols."

    private val SPECIAL_TOKENS = listOf("<|im_end|>", "<|im_start|>", "<|endoftext|>", "<eop>", "</s>")
    private val LABEL_PREFIX = Regex("^(译文|翻译|中文译文|中文|简体中文|Chinese|Translation)\\s*[:：]\\s*", RegexOption.IGNORE_CASE)
    private val CODE_FENCE = Regex("```[a-zA-Z]*\\s*|```")

    fun userPrompt(prevEn: String?, currentEn: String, nextEn: String?): String {
        val prev = prevEn?.trim()?.takeIf { it.isNotEmpty() } ?: "无"
        val next = nextEn?.trim()?.takeIf { it.isNotEmpty() } ?: "无"
        return "上文：$prev\n当前句：${currentEn.trim()}\n下文：$next"
    }

    fun clean(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var s: String = raw
        for (token in SPECIAL_TOKENS) s = s.replace(token, "")
        s = CODE_FENCE.replace(s, "")
        val lines = s.replace("\r\n", "\n").replace('\r', '\n')
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        s = lines.joinToString(" ")
        s = LABEL_PREFIX.replace(s, "")
        s = s.trim().trim('"', '“', '”', '\'', '‘', '’', '「', '」', '《', '》').trim()
        if (s.isEmpty()) return null
        if (s.contains("上文：") || s.contains("当前句：") || s.contains("下文：")) return null
        if (s.length > 500) s = s.take(500)
        return s
    }
}