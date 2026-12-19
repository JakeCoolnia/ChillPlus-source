package com.chillplus.app.update

/**
 * "What's new" notes. Each version's notes ship inside the app, so they show once after an
 * update even offline. Release notes on GitHub should repeat them under a "What's new"
 * heading: the update pop-up of the *previous* version reads them from there.
 */
object WhatsNew {
    private val notes: Map<String, List<String>> = mapOf(
        "0.3.4" to listOf(
            "Clearer help when Android blocks an update: the update prompt now says what to choose (on Android 17, Always allow).",
        ),
        "0.3.3" to listOf(
            "Battery at rest: see your battery's real level, even while the compressor runs.",
            "Readings dim and a note appears if the fridge stops sending updates.",
            "Signal bars on the dashboard, and a hint to move closer when the signal is weak.",
            "See what's new in the update prompt, and after each update.",
            "Works better with TalkBack and large text, with a light tap on + and −.",
            "Up to date with Android 17, and lighter update checks.",
        ),
    )

    /** Notes for [version] ("0.3.3", "0.3.3-dev" …), or null if there are none. */
    fun forVersion(version: String): List<String>? = notes[version.substringBefore('-')]

    /**
     * Whether to show the notes for [current] once at launch. [lastSeen] is the version the
     * notes were last shown for; it is null the first time this code runs, which is either a
     * fresh install (nothing to announce) or an update from a version that didn't track it
     * ([wasUpdated] tells them apart).
     */
    fun shouldShow(current: String, lastSeen: String?, wasUpdated: Boolean): Boolean {
        if (forVersion(current) == null) return false
        return if (lastSeen == null) wasUpdated else Versions.isNewer(current, lastSeen)
    }

    private const val MAX_ITEMS = 6

    /**
     * Pulls the bullet points out of a GitHub release body: the list under a heading
     * containing "What's new", else the first list in the notes. Markdown is stripped.
     */
    fun fromReleaseNotes(body: String): List<String> {
        val lines = body.lines()
        val heading = lines.indexOfFirst { isHeading(it) && it.contains(Regex("what.?s new", RegexOption.IGNORE_CASE)) }
        val start = if (heading >= 0) heading + 1 else 0
        val out = mutableListOf<String>()
        var inList = false
        for (raw in lines.drop(start)) {
            val line = raw.trim()
            if (isHeading(line) && (heading >= 0 || inList)) break
            val bullet = Regex("^[-*]\\s+(.*)").find(line)
            if (bullet != null) {
                inList = true
                out += plain(bullet.groupValues[1])
                if (out.size == MAX_ITEMS) break
            } else if (inList && line.isEmpty().not() && heading < 0) {
                break // first list ended
            }
        }
        return out.filter { it.isNotBlank() }
    }

    private fun isHeading(line: String) = line.trimStart().startsWith("#")

    /** Strips **bold**, _italics_, `code` and [links](url) down to their text. */
    private fun plain(s: String): String = s
        .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        .replace(Regex("\\*\\*|__|`"), "")
        .replace(Regex("(?<![\\w*])[*_]([^*_]+)[*_](?![\\w*])"), "$1")
        .trim()
}
