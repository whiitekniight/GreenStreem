package com.example.greenstreem

internal object SeriesAirings {
    data class Airing(val title:String, val start:Long, val end:Long,val description:String="")
    private val whitespace = Regex("\\s+")
    fun key(title:String) = RecordingNames.showName(title).trim().replace(whitespace," ").lowercase()
    fun matches(title:String, listings:List<Airing>, now:Long, from:Long):List<Airing> {
        val target=key(title)
        if(target.isEmpty()) return emptyList()
        return listings.filter { it.start >= from && it.end > now && it.end > it.start &&
            it.end-it.start <= 86400000L && key(it.title)==target }
            .distinctBy { it.start }.sortedBy { it.start }
    }
}
