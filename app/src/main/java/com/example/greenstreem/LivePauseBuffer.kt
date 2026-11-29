package com.example.greenstreem

import android.net.Uri
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Private rolling media archive. Keeps original video/audio bytes; never a saved recording. */
internal class LivePauseBuffer(
    private val sourceUrl: String,
    private val headers: Map<String,String>,
    private val directory: File,
    private val windowSeconds: Double = 1800.0,
    private val maxBytes: Long = 2L*1024*1024*1024,
    private val reserveBytes: Long = 500L*1024*1024
) : AutoCloseable {
    data class Chunk(val number: Int,val file: File,val duration: Double,val discontinuity: Boolean,
                     val key: String?=null,val iv: String?=null,val init: String?=null)
    private val chunks = ArrayDeque<Chunk>()
    private val assets = mutableMapOf<String,File>()
    private var bytes = 0L
    private var assetBytes = 0L
    private var duration = 0.0
    private var nextNumber = 0
    private var discontinuities = 0
    @Volatile private var lastPublishMs=android.os.SystemClock.elapsedRealtime()
    @Volatile var totalSeconds = 0.0; private set
    @Volatile var failure: String? = null; private set
    @Volatile private var stopped = false
    private val client = OkHttpClient.Builder().connectTimeout(10,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS).build()
    private val worker = Thread({ produce() },"Live pause buffer")
    init { directory.mkdirs(); worker.start() }
    fun ready() = synchronized(chunks) { chunks.size >= 2 }
    fun savedSeconds() = synchronized(chunks) { duration }
    fun savedBytes() = synchronized(chunks) { bytes }
    fun earliestSeconds() = totalSeconds-savedSeconds()
    fun manifest() = synchronized(chunks) {
        buildString {
            append("#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-TARGETDURATION:${kotlin.math.ceil(chunks.maxOfOrNull { it.duration } ?: 12.0).toInt().coerceAtLeast(1)}\n")
            append("#EXT-X-MEDIA-SEQUENCE:${chunks.firstOrNull()?.number ?: nextNumber}\n#EXT-X-DISCONTINUITY-SEQUENCE:$discontinuities\n")
            var lastKey: String? = null
            var lastInit: String? = null
            chunks.forEach { chunk ->
                if (chunk.discontinuity) append("#EXT-X-DISCONTINUITY\n")
                if (chunk.key != null) append("#EXT-X-KEY:METHOD=AES-128,URI=\"${chunk.key}\",IV=${chunk.iv}\n")
                else if (lastKey != null) append("#EXT-X-KEY:METHOD=NONE\n")
                lastKey=chunk.key
                if (chunk.init != null && chunk.init != lastInit) append("#EXT-X-MAP:URI=\"${chunk.init}\"\n")
                lastInit=chunk.init
                append("#EXTINF:${String.format(Locale.US,"%.3f",chunk.duration)},\n${chunk.file.name}\n")
            }
        }
    }
    fun openFile(name: String): Pair<java.io.InputStream,Long>? = synchronized(chunks) {
        val file = chunks.firstOrNull { it.file.name == name }?.file ?: assets[name] ?: return@synchronized null
        runCatching { file.inputStream() to file.length() }.getOrNull()
    }
    private fun trim(required: Long = 0) = synchronized(chunks) {
        while (chunks.size > 1 && (duration > windowSeconds || bytes+assetBytes+required > maxBytes || directory.usableSpace < reserveBytes+required)) {
            val old=chunks.removeFirst(); bytes-=old.file.length(); duration-=old.duration
            if(old.discontinuity) discontinuities++
            old.file.delete()
        }
    }
    private fun publish(file: File,seconds: Double,discontinuity: Boolean,key: String?=null,iv: String?=null,init: String?=null) {
        synchronized(chunks) {
            chunks.addLast(Chunk(nextNumber++,file,seconds.coerceAtLeast(0.001),discontinuity,key,iv,init))
            bytes+=file.length();duration+=seconds;totalSeconds+=seconds
            lastPublishMs=android.os.SystemClock.elapsedRealtime()
            trim()
            val used=chunks.flatMap { listOfNotNull(it.key,it.init) }.toSet()
            assets.keys.toList().filter { it !in used }.forEach { name -> assets.remove(name)?.let { assetBytes-=it.length();it.delete() } }
        }
    }
    private fun request(url: String,offset: Long=0,length: Long=-1) = Request.Builder().url(url).apply {
        headers.forEach { (name,value) -> header(name,value) }
        if(length>=0) header("Range","bytes=$offset-${offset+length-1}")
    }.build()
    private fun download(url: String,offset: Long=0,length: Long=-1): File {
        val file=File(directory,"${UUID.randomUUID()}.bin")
        try {
            client.newCall(request(url,offset,length)).execute().use { response ->
                check(response.isSuccessful && (length<0 || response.code==206)) { "Pause source unavailable" }
                response.body!!.byteStream().use { input -> file.outputStream().buffered().use { output ->
                    val buffer=ByteArray(32768)
                    while(!stopped) {
                        val count=input.read(buffer);if(count<0)break
                        trim(file.length()+count)
                        check(file.length()+count<=minOf(maxBytes,64L*1024*1024) && synchronized(chunks) { bytes+assetBytes+file.length()+count<=maxBytes } && directory.usableSpace>=reserveBytes+count) { "Not enough free space for live pause" }
                        output.write(buffer,0,count)
                    }
                } }
            }
            if(stopped)throw IOException("Stopped")
            return file
        } catch(e: Exception) { file.delete(); throw e }
    }
    private fun asset(url: String,offset: Long=0,length: Long=-1): String {
        val file=download(url,offset,length)
        synchronized(chunks) { assets[file.name]=file;assetBytes+=file.length() }
        return file.name
    }
    private fun readPlaylist(url: String): androidx.media3.exoplayer.hls.playlist.HlsPlaylist =
        client.newCall(request(url)).execute().use { response ->
            check(response.isSuccessful) { "Pause playlist unavailable" }
            response.body!!.byteStream().use { HlsPlaylistParser().parse(Uri.parse(response.request.url.toString()),it) }
        }
    private fun hls() {
        var url=sourceUrl
        var playlist=readPlaylist(url)
        if(playlist is HlsMultivariantPlaylist) {
            // Separate audio renditions need a multi-playlist archive. Preserve direct playback instead.
            val variant=playlist.variants.firstOrNull { it.audioGroupId==null }
                ?: error("Live pause is unavailable for this channel's separate audio stream")
            url=variant.url.toString();playlist=readPlaylist(url)
        }
        var lastSequence: Long?=null
        var lastDiscontinuity: Int?=null
        var previousInitUrl: String?=null
        var previousInitName: String?=null
        var previousKeyUrl: String?=null
        var previousKeyName: String?=null
        while(!stopped) {
            val media=playlist as? HlsMediaPlaylist ?: error("Unsupported pause playlist")
            val base=java.net.URI(media.baseUri)
            val first=lastSequence ?: (media.mediaSequence+media.segments.size-3).coerceAtLeast(media.mediaSequence)
            media.segments.forEachIndexed { index,segment ->
                val seq=media.mediaSequence+index
                if(seq<first || lastSequence?.let { seq<=it }==true || stopped)return@forEachIndexed
                check(segment.drmInitData==null || segment.fullSegmentEncryptionKeyUri!=null) { "Live pause is unavailable for protected streams" }
                val init=segment.initializationSegment?.let {
                    val initUrl=base.resolve(it.url).toString()+"|${it.byteRangeOffset}|${it.byteRangeLength}"
                    if(previousInitUrl!=initUrl || synchronized(chunks) { !assets.containsKey(previousInitName) }) {
                        previousInitName=asset(base.resolve(it.url).toString(),it.byteRangeOffset,it.byteRangeLength);previousInitUrl=initUrl
                    }
                    previousInitName
                }
                val key=segment.fullSegmentEncryptionKeyUri?.let {
                    val keyUrl=base.resolve(it).toString()
                    if(previousKeyUrl!=keyUrl || synchronized(chunks) { !assets.containsKey(previousKeyName) }) {
                        previousKeyName=asset(keyUrl);previousKeyUrl=keyUrl
                    }
                    previousKeyName
                }
                val file=download(base.resolve(segment.url).toString(),segment.byteRangeOffset,segment.byteRangeLength)
                val discontinuity=media.discontinuitySequence+segment.relativeDiscontinuitySequence
                publish(file,segment.durationUs/1e6,lastDiscontinuity?.let { it!=discontinuity } ?: false,key,
                    segment.encryptionIV ?: "0x${seq.toString(16).padStart(32,'0')}",init)
                lastSequence=seq;lastDiscontinuity=discontinuity
            }
            if(media.hasEndTag) error("This channel is not a continuing live stream")
            Thread.sleep((media.targetDurationUs/2000).coerceIn(500,3000))
            playlist=readPlaylist(url)
        }
    }
    private fun ts() {
        var discontinuity=false
        while(!stopped) {
            var file: File?=null
            var output: java.io.BufferedOutputStream?=null
            var currentBytes=0L
            var checkedBytes=-65536L
            var startPcr: Long?=null
            var lastPcr: Long?=null
            var pmtPid=-1
            var videoPid=-1
            val tables=linkedMapOf<Int,ByteArray>()
            try {
                client.newCall(request(sourceUrl)).execute().use { response ->
                    check(response.isSuccessful) { "Pause channel unavailable" }
                    response.body!!.byteStream().buffered().use { input ->
                        val packet=ByteArray(188)
                        while(!stopped) {
                            val first=input.read();if(first<0)throw IOException("Channel disconnected")
                            if(first!=0x47)continue
                            packet[0]=0x47;var read=1
                            while(read<188) { val count=input.read(packet,read,188-read);if(count<0)throw IOException("Channel disconnected");read+=count }
                            val pid=((packet[1].toInt() and 31) shl 8) or (packet[2].toInt() and 255)
                            val pusi=packet[1].toInt() and 64 != 0
                            val af=(packet[3].toInt() shr 4) and 3
                            val adaptation=af==2 || af==3
                            val random=adaptation && (packet[4].toInt() and 255)>0 && packet[5].toInt() and 64 != 0
                            if(adaptation && (packet[4].toInt() and 255)>=7 && packet[5].toInt() and 16 != 0) {
                                val pcr=((packet[6].toLong() and 255) shl 25) or ((packet[7].toLong() and 255) shl 17) or
                                    ((packet[8].toLong() and 255) shl 9) or ((packet[9].toLong() and 255) shl 1) or ((packet[10].toLong() and 128) shr 7)
                                if(lastPcr!=null && ((pcr-lastPcr!!) and 0x1ffffffffL)>30*90000L) {
                                    val previousSeconds=if(startPcr!=null) ((lastPcr!!-startPcr!!) and 0x1ffffffffL)/90000.0 else 0.0
                                    output?.close()
                                    file?.let { if(previousSeconds>0)publish(it,previousSeconds,discontinuity) else it.delete() }
                                    output=null;file=null;startPcr=pcr;discontinuity=true
                                }
                                lastPcr=pcr;if(startPcr==null)startPcr=pcr
                            }
                            val payload=if(af==1)4 else if(af==3)5+(packet[4].toInt() and 255) else 188
                            if(pusi && pid==0 && payload<183) {
                                tables[0]=packet.copyOf()
                                val section=payload+1+(packet[payload].toInt() and 255)
                                if(section+12<188) {
                                    var pos=section+8
                                    val end=minOf(188,section+3+(((packet[section+1].toInt() and 15) shl 8) or (packet[section+2].toInt() and 255))-4)
                                    while(pos+4<=end) {
                                        if(packet[pos].toInt()!=0 || packet[pos+1].toInt()!=0) {
                                            pmtPid=((packet[pos+2].toInt() and 31) shl 8) or (packet[pos+3].toInt() and 255);break
                                        }
                                        pos+=4
                                    }
                                }
                            }
                            if(pid==pmtPid && pusi && payload<174) {
                                tables[pid]=packet.copyOf()
                                val section=payload+1+(packet[payload].toInt() and 255)
                                if(section+12<188) {
                                    var pos=section+12+(((packet[section+10].toInt() and 15) shl 8) or (packet[section+11].toInt() and 255))
                                    while(pos+5<188 && pos<section+3+(((packet[section+1].toInt() and 15) shl 8) or (packet[section+2].toInt() and 255))-4) {
                                        if((packet[pos].toInt() and 255) in listOf(1,2,16,27,36)) videoPid=((packet[pos+1].toInt() and 31) shl 8) or (packet[pos+2].toInt() and 255)
                                        pos+=5+(((packet[pos+3].toInt() and 15) shl 8) or (packet[pos+4].toInt() and 255))
                                    }
                                }
                            }
                            val seconds=if(startPcr!=null && lastPcr!=null) (((lastPcr!!-startPcr!!) and 0x1ffffffffL)/90000.0) else 0.0
                            if(output==null || seconds>=3 && pid==videoPid && pusi && (random || seconds>=8)) {
                                output?.close()
                                file?.let { publish(it,seconds,discontinuity);discontinuity=false }
                                startPcr=lastPcr
                                file=File(directory,"${UUID.randomUUID()}.ts")
                                output=file!!.outputStream().buffered()
                                tables.values.forEach { output!!.write(it) }
                                currentBytes=tables.size*188L;checkedBytes=currentBytes-65536L
                            }
                            if(currentBytes-checkedBytes>=65536L) {
                                trim(currentBytes+65536L)
                                check(currentBytes<64L*1024*1024 && synchronized(chunks) { bytes+currentBytes+65536<=maxBytes } && directory.usableSpace>reserveBytes+65536) { "Not enough free space or usable timing for live pause" }
                                checkedBytes=currentBytes
                            }
                            output!!.write(packet)
                            currentBytes+=188
                        }
                    }
                }
            } catch(e: IOException) {
                if(stopped)return
                if(android.os.SystemClock.elapsedRealtime()-lastPublishMs>30_000)error("The live pause source stopped responding")
                discontinuity=true;Thread.sleep(1000)
            } finally { output?.close();file?.delete() }
        }
    }
    private fun produce() {
        try { if(Uri.parse(sourceUrl).path.orEmpty().endsWith(".m3u8",true)) hls() else ts() }
        catch(e: Exception) { if(!stopped) failure=(e.message ?: "Live pause unavailable").take(100) }
    }
    override fun close() {
        stopped=true;client.dispatcher.cancelAll();worker.interrupt();worker.join(3000)
        directory.deleteRecursively()
    }
}
