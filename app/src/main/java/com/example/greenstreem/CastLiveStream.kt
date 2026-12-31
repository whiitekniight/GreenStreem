package com.example.greenstreem

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.decoder.ffmpeg.CastAudioDecoder
import androidx.media3.extractor.*
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor
import java.io.*
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.Locale

/** Our live casting adapter: existing extractor/decoder, Android AAC encoder, and our TS writer. */
internal class CastLiveStream(private val media: CastSupport.Media, private val directory: File): AutoCloseable {
    data class Segment(val number: Int,val file: File,val duration: Double,val discontinuity: Boolean=false)
    @Volatile var failure: String?=null; private set
    @Volatile private var stopped=false
    private val segments=ArrayDeque<Segment>()
    private var timestamps=TimestampAdjuster(0)
    private var transportClocks=CastTransportClock()
    private var reportedDecodeClock=false
    @Volatile var reconnecting=false; private set
    @Volatile var reconnectCount=0; private set
    @Volatile var lastProgressMs=android.os.SystemClock.elapsedRealtime(); private set
    private var lastSampleTimeUs=0L
    private var nextDiscontinuity=false
    private var segmentDiscontinuity=false
    private var sequence=0
    private var discontinuitySequence=0
    private var segmentStart=-1L
    private var segmentFile: File?=null
    private var segmentOutput: OutputStream?=null
    private var mux: CastTransportStream?=null
    private var audio: CastAudioDecoder?=null
    private var encoder: MediaCodec?=null
    private var audioRate=48000
    private var audioChannels=2
    private var audioTime=0L
    private var audioFrames=0L
    private var videoFormat: Format?=null
    private var audioTrackId: Int?=null
    private val source=DefaultHttpDataSource.Factory().setUserAgent(media.headers.entries.firstOrNull { it.key.equals("User-Agent",true) }?.value ?: "VLC/3.0.21 LibVLC/3.0.21")
        .setDefaultRequestProperties(media.headers).setConnectTimeoutMs(10000).setReadTimeoutMs(15000).setAllowCrossProtocolRedirects(true).createDataSource()
    // A file must wait for the receiver. It must never run to the end in the
    // background, drop unwatched segments or reconnect at EOF like a live stream.
    @Volatile private var finished=false
    @Volatile private var consumed=-1
    private val worker=Thread({ if(media.live) produce() else produceFile() },"Cast audio compatibility")
    init { directory.mkdirs();worker.start() }
    fun ready()=synchronized(segments) { segments.size>=2 || (finished && segments.isNotEmpty()) }
    fun playlist(): String=synchronized(segments) {
        "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:${kotlin.math.ceil(segments.maxOfOrNull { it.duration } ?: 12.0).toInt()}\n#EXT-X-MEDIA-SEQUENCE:${segments.firstOrNull()?.number ?: 0}\n#EXT-X-DISCONTINUITY-SEQUENCE:$discontinuitySequence\n"+
            segments.joinToString("") { (if(it.discontinuity) "#EXT-X-DISCONTINUITY\n" else "")+"#EXTINF:${String.format(Locale.US,"%.3f",it.duration)},\n${it.number}.ts\n" } +
            if(finished) "#EXT-X-ENDLIST\n" else ""
    }
    fun segment(number: Int, consume: Boolean = true): ByteArray?=synchronized(segments) {
        segments.firstOrNull { it.number==number }?.file?.readBytes()?.also {
            if (consume) consumed=maxOf(consumed,number)
        }
    }
    fun continuous(): InputStream=object: InputStream() {
        private var next=synchronized(segments) { segments.firstOrNull()?.number ?: 0 }
        private var current: ByteArrayInputStream?=null
        override fun read(): Int { val one=ByteArray(1);return if(read(one,0,1)<0) -1 else one[0].toInt() and 255 }
        override fun read(bytes: ByteArray,offset: Int,length: Int): Int {
            if(length==0)return 0
            while(!stopped) {
                current?.let { val count=it.read(bytes,offset,length);if(count>=0)return count;current=null;next++ }
                val data=synchronized(segments) {
                    segments.firstOrNull()?.let { if(next<it.number) next=it.number }
                    segment(next)
                }
                if(data!=null)current=ByteArrayInputStream(data)
                else { if(failure!=null || finished)return -1;Thread.sleep(100) }
            }
            return -1
        }
    }
    private fun rotate(time: Long) {
        if (!media.live) {
            while (!stopped && sequence > consumed + 4) Thread.sleep(60)
            if (stopped) throw InterruptedIOException()
        }
        segmentOutput?.close()
        segmentFile?.let { file -> synchronized(segments) {
            segments.add(Segment(sequence++,file,(time-segmentStart).coerceAtLeast(1)/1e6,segmentDiscontinuity))
            while(segments.size>8) { val removed=segments.removeFirst();if(removed.discontinuity) discontinuitySequence++;removed.file.delete() }
        } }
        segmentDiscontinuity=nextDiscontinuity;nextDiscontinuity=false
        segmentStart=time;segmentFile=File(directory,"$sequence.ts")
        segmentOutput=BufferedOutputStream(FileOutputStream(segmentFile!!))
        mux=CastTransportStream(segmentOutput!!).also { it.tables() }
    }
    private fun sample(format: Format,bytes: ByteArray,time: Long,flags: Int) {
        if(stopped)throw InterruptedIOException()
        lastSampleTimeUs=maxOf(lastSampleTimeUs,time)
        lastProgressMs=android.os.SystemClock.elapsedRealtime()
        reconnecting=false
        when {
            format.sampleMimeType=="video/avc" -> {
                val key=flags and C.BUFFER_FLAG_KEY_FRAME!=0
                if(mux==null && !key)return
                check(mux==null || time-segmentStart<30_000_000) { "The stream has no usable video keyframes" }
                if(key && (mux==null || time-segmentStart>=3_000_000)) rotate(time)
                val dts=if (timestamps.timestampOffsetUs != C.TIME_UNSET)
                    transportClocks.decodeTime(time,timestamps.timestampOffsetUs) else null
                if(dts!=null && !reportedDecodeClock) { reportedDecodeClock=true;android.util.Log.i("GreenStreemCast","Original video decode timing retained") }
                if(key) mux?.tables()
                val prefix=if(key) format.initializationData.fold(ByteArray(0)) { all,data -> all+data } else ByteArray(0)
                mux?.sample(true,prefix+bytes,time,dts)
            }
            format.sampleMimeType?.startsWith("audio/")==true -> {
                if(mux==null)return
                val decoder=audio ?: CastAudioDecoder(format).also { audio=it }
                val offeredAt=android.os.SystemClock.elapsedRealtime()
                while(!decoder.offer(bytes,time)) {
                    if(stopped) throw InterruptedIOException()
                    if(android.os.SystemClock.elapsedRealtime()-offeredAt>5000) throw IOException("Audio decoder stalled")
                    drainAudio();Thread.sleep(2)
                }
                drainAudio()
            }
        }
    }
    private fun drainAudio() {
        while(audio?.drain { pcm,time,rate,channels ->
            val codec=encoder ?: MediaCodec.createEncoderByType("audio/mp4a-latm").also {
                audioRate=rate;audioChannels=minOf(channels,2);audioTime=time
                val f=MediaFormat.createAudioFormat("audio/mp4a-latm",rate,audioChannels).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE,160000);setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,32768)
                }
                it.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);it.start();encoder=it
            }
            pcm.order(ByteOrder.nativeOrder())
            // FFmpeg emits signed 16-bit PCM in native channel order; retain centre dialogue when downmixing.
            val frames=pcm.remaining()/(2*channels)
            val converted=java.nio.ByteBuffer.allocate(frames*audioChannels*2).order(ByteOrder.nativeOrder())
            val values=ShortArray(channels)
            repeat(frames) {
                repeat(channels) { values[it]=pcm.short }
                if(channels<=2) repeat(channels) { converted.putShort(values[it]) }
                else {
                    val centre=values[2]*0.707
                    val left=(values[0]+centre+(if(channels>4) values[4]*0.707 else 0.0))*0.5
                    val right=(values[1]+centre+(if(channels>5) values[5]*0.707 else 0.0))*0.5
                    converted.putShort(left.toInt().coerceIn(-32768,32767).toShort());converted.putShort(right.toInt().coerceIn(-32768,32767).toShort())
                }
            }
            converted.flip()
            val encodingStarted=android.os.SystemClock.elapsedRealtime()
            while(converted.hasRemaining() && !stopped) {
                if(android.os.SystemClock.elapsedRealtime()-encodingStarted>5000) throw IOException("Audio encoder stalled")
                drainEncoder(codec)
                val index=codec.dequeueInputBuffer(10000)
                if(index>=0) {
                    val input=codec.getInputBuffer(index)!!;input.clear()
                    val size=minOf(input.remaining(),converted.remaining())/(2*audioChannels)*(2*audioChannels)
                    val part=converted.duplicate();part.limit(converted.position()+size);input.put(part);converted.position(converted.position()+size)
                    codec.queueInputBuffer(index,0,size,audioTime+audioFrames*1_000_000/audioRate,0);audioFrames+=size/(2*audioChannels)
                }
            }
            drainEncoder(codec)
        }==true) { }
    }
    private fun drainEncoder(codec: MediaCodec) {
        val info=MediaCodec.BufferInfo()
        while(true) {
            val index=codec.dequeueOutputBuffer(info,0)
            if(index<0) { if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)continue;return }
            try {
                if(info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0) {
                    val bytes=ByteArray(info.size+7);val size=bytes.size
                    val frequency=listOf(96000,88200,64000,48000,44100,32000,24000,22050,16000,12000,11025,8000,7350).indexOf(audioRate)
                    check(frequency>=0) { "Unsupported audio sample rate" }
                    bytes[0]=0xff.toByte();bytes[1]=0xf1.toByte();bytes[2]=((1 shl 6) or (frequency shl 2) or (audioChannels shr 2)).toByte()
                    bytes[3]=(((audioChannels and 3) shl 6) or (size shr 11)).toByte();bytes[4]=(size shr 3).toByte();bytes[5]=(((size and 7) shl 5) or 31).toByte();bytes[6]=0xfc.toByte()
                    codec.getOutputBuffer(index)!!.apply { position(info.offset);limit(info.offset+info.size);get(bytes,7,info.size) }
                    mux?.sample(false,bytes,info.presentationTimeUs)
                }
            } finally { codec.releaseOutputBuffer(index,false) }
        }
    }
    private inner class Track: TrackOutput {
        private var format: Format?=null
        private var pending=ByteArrayOutputStream()
        override fun format(format: Format) { this.format=format;if(format.sampleMimeType?.startsWith("video/")==true) {
            check(format.sampleMimeType=="video/avc") { "This live video codec needs a compatible TV" };videoFormat=format
        } }
        override fun sampleData(input: androidx.media3.common.DataReader,length: Int,allowEndOfInput: Boolean,sampleDataPart: Int): Int {
            val bytes=ByteArray(minOf(length,65536));val count=input.read(bytes,0,bytes.size)
            if(count<0) { if(allowEndOfInput)return -1;throw EOFException() };pending.write(bytes,0,count);return count
        }
        override fun sampleData(data: ParsableByteArray,length: Int,sampleDataPart: Int) { val bytes=ByteArray(length);data.readBytes(bytes,0,length);pending.write(bytes) }
        override fun sampleMetadata(timeUs: Long,flags: Int,size: Int,offset: Int,cryptoData: TrackOutput.CryptoData?) {
            val bytes=pending.toByteArray();val start=bytes.size-offset-size
            check(start>=0 && bytes.size<=16*1024*1024) { "Invalid live sample" }
            format?.let { sample(it,bytes.copyOfRange(start,start+size),timeUs,flags) }
            pending=ByteArrayOutputStream().also { if(offset>0) it.write(bytes,bytes.size-offset,offset) }
        }
    }
    private fun resetInput() {
        runCatching { source.close() }
        runCatching { audio?.close() };audio=null
        runCatching { encoder?.stop() };runCatching { encoder?.release() };encoder=null
        audioFrames=0;audioTrackId=null;videoFormat=null
        // Drop only the unfinished segment. Published segments remain available to TVs.
        runCatching { segmentOutput?.close() };segmentOutput=null
        segmentFile?.delete();segmentFile=null;mux=null
    }
    /** Only used after a receiver rejects a file. Read the revocable local URL
     * with range support, preserve AVC frames, and turn the first audio track into AAC. */
    private fun produceFile() {
        try {
            val ts = media.url.endsWith(".ts")
            val extractor: Extractor = if (ts) {
                TsExtractor(TsExtractor.MODE_SINGLE_PMT, timestamps, DefaultTsPayloadReaderFactory())
            } else {
                val choices = DefaultExtractorsFactory().createExtractors()
                choices.first { if (media.url.endsWith(".mp4")) it is androidx.media3.extractor.mp4.Mp4Extractor
                    else it is androidx.media3.extractor.mkv.MatroskaExtractor }
            }
            var seek: SeekMap? = null
            var videoId: Int? = null
            var resumed = media.position <= 0
            val data = DataSpec(android.net.Uri.parse(media.url))
            fun open(offset: Long): DefaultExtractorInput {
                source.close()
                val length = source.open(data.subrange(offset))
                val reader = androidx.media3.common.DataReader { bytes, start, count ->
                    val n = source.read(bytes, start, count)
                    if (ts && n > 0) transportClocks.consume(bytes, start, n)
                    n
                }
                return DefaultExtractorInput(reader, offset, if (length < 0) length else offset + length)
            }
            try {
                extractor.init(object : ExtractorOutput {
                    override fun track(id: Int, type: Int): TrackOutput {
                        if (type == C.TRACK_TYPE_VIDEO && (videoId == null || videoId == id)) {
                            videoId = id
                            return Track()
                        }
                        if (type == C.TRACK_TYPE_AUDIO && (audioTrackId == null || audioTrackId == id)) {
                            audioTrackId = id
                            return Track()
                        }
                        return DummyTrackOutput()
                    }
                    override fun endTracks() = Unit
                    override fun seekMap(seekMap: SeekMap) { seek = seekMap }
                })
                var input = open(0)
                val holder = PositionHolder()
                while (!stopped) {
                    val action = extractor.read(input, holder)
                    if (action == Extractor.RESULT_END_OF_INPUT) break
                    if (action == Extractor.RESULT_SEEK) {
                        input = open(holder.position)
                        continue
                    }
                    val index = seek
                    if (!resumed && index != null) {
                        resumed = true
                        if (index.isSeekable && mux == null) {
                            val point = index.getSeekPoints(media.position * 1000).first
                            extractor.seek(point.position, point.timeUs)
                            input = open(point.position)
                        }
                    }
                }
                if (!stopped) {
                    check(mux != null) { "No compatible video track found for this TV." }
                    drainAudio()
                    rotate(lastSampleTimeUs)
                    finished = true
                }
            } finally { extractor.release() }
        } catch (error: Exception) {
            if (!stopped) failure = "The TV needs a compatible H.264 video. You can continue on this device."
        } finally { resetInput() }
    }
    private fun produce() {
        var retries=0
        try {
            while(!stopped) {
                try {
                    timestamps=TimestampAdjuster(if(sequence==0) 0 else lastSampleTimeUs+100_000)
                    transportClocks=CastTransportClock()
                    val attemptStarted=android.os.SystemClock.elapsedRealtime()
                    source.open(DataSpec(android.net.Uri.parse(media.url)))
                    val reader=androidx.media3.common.DataReader { buffer,offset,count ->
                        val read=source.read(buffer,offset,count)
                        if(read>0) transportClocks.consume(buffer,offset,read)
                        read
                    }
                    // Live connections are sequential, even when a provider reports a finite window length.
                    // Unknown length prevents the extractor seeking to the end to probe duration.
                    val input=DefaultExtractorInput(reader,0,C.LENGTH_UNSET.toLong())
                    val extractor=TsExtractor(TsExtractor.MODE_SINGLE_PMT,timestamps,DefaultTsPayloadReaderFactory())
                    try {
                        extractor.init(object: ExtractorOutput {
                            override fun track(id: Int,type: Int): TrackOutput {
                                if(type==C.TRACK_TYPE_VIDEO) return Track()
                                if(type==C.TRACK_TYPE_AUDIO && (audioTrackId==null || audioTrackId==id)) { audioTrackId=id;return Track() }
                                return DummyTrackOutput()
                            }
                            override fun endTracks() {}
                            override fun seekMap(seekMap: SeekMap) {}
                        })
                        val holder=PositionHolder()
                        while(!stopped && extractor.read(input,holder)!=Extractor.RESULT_END_OF_INPUT) {
                            if(android.os.SystemClock.elapsedRealtime()-maxOf(lastProgressMs,attemptStarted)>25_000) throw IOException("Live stream stalled")
                        }
                        if(!stopped) throw EOFException("Live source disconnected")
                    } finally { extractor.release() }
                } catch(error: IOException) {
                    if(stopped) break
                    // Reopen the original provider address to renew expired redirect tokens.
                    // A TV keeps the same relay URL; output timestamps and sequence stay forward.
                    reconnecting=true;reconnectCount++;nextDiscontinuity=true
                    android.util.Log.i("GreenStreemCast","Reconnecting live source ($reconnectCount)")
                    resetInput()
                    if(android.os.SystemClock.elapsedRealtime()-lastProgressMs<10_000) retries=0
                    val waitMs=longArrayOf(500,1000,2000,4000,5000)[minOf(retries++,4)]
                    val until=android.os.SystemClock.elapsedRealtime()+waitMs
                    while(!stopped && android.os.SystemClock.elapsedRealtime()<until) Thread.sleep(100)
                }
            }
        } catch(error: Exception) {
            if(!stopped) {
                failure=if(error is IllegalStateException) error.message ?: "This stream cannot be cast" else "The live relay could not continue. Stop casting to resume on this device."
                android.util.Log.w("GreenStreemCast","Live compatibility stream failed: ${error.javaClass.simpleName}")
            }
        } finally { resetInput() }
    }
    override fun close() { stopped=true;runCatching { source.close() };worker.interrupt();worker.join(2000);directory.deleteRecursively() }
}
