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
    fun episode(title:String,desc:String,start:Long):Name {
        val folder=segment(title.substringBeforeMatch())
        val first=desc.substringBefore('\n').trim()
        val match=number.find(first) ?: number.find(title)
        val code=match?.let { parseCode(it.value) }
        val date=SimpleDateFormat("yyyy-MM-dd HHmm",Locale.US).format(Date(start))
        val subtitle=when {
            number.containsMatchIn(first) -> first.substringAfter(number.find(first)!!.value).trimStart(' ',':','-','·','–').substringBefore(" | ")
            number.containsMatchIn(title) -> title.substringAfter(number.find(title)!!.value).trimStart(' ',':','-','·','–')
            '\n' in desc -> first
            else -> ""
        }.takeIf { it.length in 1..90 && it!=title && !it.endsWith(".") }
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
