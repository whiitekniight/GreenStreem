package com.example.greenstreem

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object RecordingNames {
    private val number=Regex("""(?i)\bS(?:eason)?\s*(\d{1,4})\s*[-,:.]?\s*E(?:pisode)?\s*(\d{1,5})\b""")
    private val ns=Regex("""^\s*(\d{1,4})(?:/\d+)?\s*\.\s*(\d{1,5})(?:/\d+)?(?:\..*)?\s*$""")
    private val invalid=Regex("""[\\/:*?"<>|#%\p{Cntrl}]""")
    private val reserved=Regex("""(?i)^(con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\..*)?$""")
    private fun code(s:Int,e:Int)="S"+s.toString().padStart(2,'0')+"E"+e.toString().padStart(2,'0')
    fun xmlCode(system:String?,raw:String):String? {
        if(system=="xmltv_ns") return ns.matchEntire(raw)?.let { code(it.groupValues[1].toInt()+1,it.groupValues[2].toInt()+1) }
        return parseCode(raw)
    }
    private fun parseCode(s:String)=number.find(s)?.let { code(it.groupValues[1].toInt(),it.groupValues[2].toInt()) }
    fun description(episode:String?,subtitle:String,description:String):String {
        val header=listOfNotNull(episode,subtitle.trim().ifBlank { null }).joinToString(" - ")
        return if(header.isEmpty() || description.startsWith(header,true)) description else (header+"\n"+description).trim()
    }
    fun segment(value:String):String {
        val safe=invalid.replace(value," ").replace(Regex("\\s+")," ").take(58).trim { it==' ' || it=='.' || it.isHighSurrogate() }
        return if(safe.isBlank() || reserved.matches(safe)) "Show $safe".trim() else safe
    }
    data class Name(val folder:String,val file:String)
    // Some feeds run a title and a complete synopsis together on a single line.
    private val synopsisStart = Regex(""" (?:While|When|After|Before|During|As|In|On|With) [a-z]""")
    private fun episodeLabel(text: String): String {
        if (text.length <= 90 && !text.endsWith(".")) return text
        val end = synopsisStart.find(text)?.range?.first ?: return ""
        val words = text.take(end).split(" ")
        return if (words.size in 2..10 && words.first().firstOrNull()?.isUpperCase() == true &&
            words.last().firstOrNull()?.isUpperCase() == true &&
            words.all { it.firstOrNull()?.isUpperCase() == true || it in listOf("the","in","of","a","and","to","on","for","at") }
        ) text.take(end) else ""
    }

    fun subtitle(title: String, desc: String): String? {
        val first=desc.substringBefore('\n').trim()
        return when {
            number.containsMatchIn(first) -> first.substringAfter(number.find(first)!!.value).trimStart(' ',':','-','·','–').substringBefore(" | ").let(::episodeLabel)
            number.containsMatchIn(title) -> title.substringAfter(number.find(title)!!.value).trimStart(' ',':','-','·','–')
            '\n' in desc -> first
            else -> ""
        }.takeIf { it.length in 1..90 && it!=title && !it.endsWith(".") }
    }
    fun episode(title:String,desc:String,start:Long):Name {
        val folder=segment(SeriesAirings.showTitle(title))
        val details=SeriesAirings.identify(title,desc)
        val code=details.number
        val date=SimpleDateFormat("yyyy-MM-dd HHmm",Locale.US).format(Date(start))
        val subtitle=details.subtitle.takeIf { it.isNotBlank() }
        val suffix=subtitle?.let { segment(it) } ?: folder
        return Name(folder,(code ?: date)+" - "+suffix+".ts")
    }
    fun numbered(text:String)=number.containsMatchIn(text)
    fun showName(title:String)=title.substringBeforeMatch()
    private fun String.substringBeforeMatch():String = number.find(this)?.let {
        substring(0,it.range.first).trimEnd(' ',':','-','·','–','(').ifBlank { this }
    } ?: this
    fun fallback(file:String, id:String)=file.removeSuffix(".ts")+" - "+id.take(8)+".ts"
}
