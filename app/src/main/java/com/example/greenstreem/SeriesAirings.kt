package com.example.greenstreem

internal object SeriesAirings {
    data class Airing(val title: String, val start: Long, val end: Long, val description: String = "") {
        val episode by lazy { identify(title, description) }
        // Persist the episode on the job, even with older recorders that only return the title.
        fun recordingTitle(): String {
            val code = episode.number
            val name = clean(title)
            if (RecordingNames.numbered(name)) return name
            val suffix = episode.subtitle.takeIf { it.isNotEmpty() && !name.endsWith(it, true) }
            if (code == null && suffix != null) return "$name : $suffix"
            return listOfNotNull(name, code, suffix).joinToString(" · ")
        }
    }

    private val whitespace = Regex("\\s+")
    // This guide uses "Show : Episode". Keep unspaced franchise names such as
    // "The First 48: After Hours" separate from their parent series.
    private val separator = Regex("""\s+:\s+""")
    private val flag = Regex("""(?i)\s*(?:\[(?:new|repeat|rerun)]|\((?:new|repeat|rerun)\)|ᴺᵉʷ)\s*$""")
    private fun clean(text: String) = text.trim().replace(flag, "").replace(whitespace, " ").trim()
    private fun normalized(text: String) = clean(text).replace('’', '\'').lowercase()
    fun showTitle(title: String) = separator.split(RecordingNames.showName(clean(title)), limit = 2).first().trim()
    fun key(title: String) = normalized(showTitle(title))

    data class Episode(val show: String, val number: String?, val subtitle: String) {
        val nameKey = if (subtitle.isBlank()) "" else "$show/title/${normalized(subtitle)}"
        val key = if (number != null) "$show/number/$number" else nameKey
    }

    fun identify(title: String, description: String = ""): Episode {
        val first = description.substringBefore('\n').trim()
        val number = RecordingNames.xmlCode(null, title) ?: RecordingNames.xmlCode(null, first)
        val show = key(title)
        val suffix = separator.split(RecordingNames.showName(clean(title)), limit = 2).getOrNull(1)
        val label = suffix ?: RecordingNames.subtitle(title, description).orEmpty()
        val subtitle = clean(label).takeIf {
            it.length in 2..120 && normalized(it) != show &&
                normalized(it) !in setOf("new", "repeat", "rerun", "tba", "tbd", "unknown", "no description")
        }.orEmpty()
        return Episode(show, number, subtitle)
    }

    // A title with no episode metadata is not evidence of a rerun. Prefer numbers
    // when both listings have them, even if episodes share the same subtitle.
    class Index {
        private val identities = hashSetOf<String>()
        private val named = hashSetOf<String>()
        fun addKey(key: String) { if (key.isNotEmpty()) identities.add(key) }
        fun add(episode: Episode) {
            addKey(episode.key)
            if (episode.nameKey.isNotEmpty()) named.add(episode.nameKey)
        }
        fun contains(episode: Episode) = episode.key.isNotEmpty() &&
            (episode.key in identities || episode.nameKey in identities ||
                (episode.number == null && episode.nameKey in named))
    }

    fun candidates(title: String, listings: List<Airing>, now: Long, from: Long): List<Airing> {
        val target = key(title)
        if (target.isEmpty()) return emptyList()
        return listings.filter { it.start >= from && it.end > now && it.end > it.start &&
            it.end - it.start <= 86400000L && key(it.title) == target }
            .distinctBy { it.start }.sortedBy { it.start }
    }

    fun matches(title: String, listings: List<Airing>, now: Long, from: Long, seen: Index = Index()) =
        candidates(title, listings, now, from).filter { slot ->
            if (seen.contains(slot.episode)) false else { seen.add(slot.episode); true }
        }
}
