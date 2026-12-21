package com.immersion.learn

/** Common English forms of address that translate naturally as Chinese vocatives. */
object TranslationPhrases {
    private val addresses = linkedMapOf(
        "my fellow Americans" to "美国同胞们",
        "my fellow citizens" to "各位公民",
        "my fellow colleagues" to "各位同事",
        "ladies and gentlemen" to "女士们、先生们",
        "my friends" to "朋友们"
    )

    data class Address(val prefix: String, val remainder: String)

    fun extract(text: String): Address? {
        val lead = Regex("""^and\s+so[, ]+""", RegexOption.IGNORE_CASE).find(text)
        val body = text.removePrefix(lead?.value.orEmpty())
        for ((english, chinese) in addresses) {
            if (!body.startsWith(english, ignoreCase = true)) continue
            val rest = body.substring(english.length)
            if (rest.isNotEmpty() && rest.first() !in " ,.!?") continue
            val remainder = rest.trimStart(' ', ',', '.', '!', '?').trim()
            return Address((if (lead != null) "因此，" else "") + chinese, remainder)
        }
        return null
    }
}
