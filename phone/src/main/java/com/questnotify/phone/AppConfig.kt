package com.turnertechsolutions.headsupvr.phone

/**
 * Things to fill in before publishing. Google Play requires a privacy policy link inside the app,
 * and a way to report AI-generated content to you.
 */
object AppConfig {
    /** Where "Report" and "Contact" emails go. */
    const val SUPPORT_EMAIL = "support@example.com"

    /** Public web address of your privacy policy (the same one you enter in Play Console). */
    const val PRIVACY_POLICY_URL = "https://example.com/privacy"
}

/** The last AI suggestions, kept in memory only, so you can report a bad one. */
object AiHistory {
    data class Entry(val time: Long, val text: String, val source: String)

    private val entries = ArrayDeque<Entry>()

    @Synchronized
    fun add(texts: List<String>, source: String) {
        val now = System.currentTimeMillis()
        texts.forEach { entries.addFirst(Entry(now, it, source)) }
        while (entries.size > 30) entries.removeLast()
    }

    @Synchronized
    fun recent(): List<Entry> = entries.toList()
}
