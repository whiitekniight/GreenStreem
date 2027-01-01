package com.example.greenstreem

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.w3c.dom.Element
import java.net.*
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** UPnP AVTransport renderer support, without assuming a TV has Google services. */
internal object DlnaCasting {
    data class Device(val name: String,val endpoint: String,val service: String)
    private val http=OkHttpClient.Builder().connectTimeout(5,TimeUnit.SECONDS).readTimeout(8,TimeUnit.SECONDS).followRedirects(false).build()
    private fun parse(xml: String): Element {
        require(xml.length<=512_000 && !xml.contains("<!DOCTYPE",true) && !xml.contains("<!ENTITY",true)) { "Invalid TV description" }
        val factory=DocumentBuilderFactory.newInstance().apply { isNamespaceAware=true; isExpandEntityReferences=false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl",true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities",false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities",false) }
        }
        return factory.newDocumentBuilder().parse(xml.byteInputStream()).documentElement
    }
    private fun Element.value(name: String)=(getElementsByTagNameNS("*",name).item(0)
        ?: getElementsByTagName(name).item(0))?.textContent.orEmpty()
    internal fun describe(xml: String,location: String): Device? {
        val root=parse(xml)
        val base=root.value("URLBase").ifBlank { location }
        val services=root.getElementsByTagNameNS("*","service")
        for(n in 0 until services.length) {
            val service=services.item(n) as Element
            val type=service.value("serviceType")
            if(!type.startsWith("urn:schemas-upnp-org:service:AVTransport:")) continue
            val endpoint=URL(URL(base),service.value("controlURL")).toString()
            require(URL(endpoint).host==URL(location).host) { "TV control address differs from discovery address" }
            return Device(root.value("friendlyName").ifBlank { URL(location).host },endpoint,type)
        }
        return null
    }
    fun discover(cancelled: ()->Boolean,found: (Device)->Unit) {
        DatagramSocket().use { socket ->
            socket.soTimeout=700
            socket.broadcast=true
            val request="M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n".toByteArray()
            socket.send(DatagramPacket(request,request.size,InetAddress.getByName("239.255.255.250"),1900))
            val until=System.nanoTime()+6_000_000_000
            val seen=mutableSetOf<String>()
            while(System.nanoTime()<until && !cancelled()) {
                try {
                    val packet=DatagramPacket(ByteArray(8192),8192); socket.receive(packet)
                    val location=String(packet.data,0,packet.length).lineSequence().firstOrNull { it.startsWith("location:",true) }?.substringAfter(':')?.trim() ?: continue
                    if(!seen.add(location)) continue
                    val url=URL(location)
                    if(url.protocol!="http" || !CastSupport.isLan(packet.address) || InetAddress.getByName(url.host)!=packet.address) continue
                    runCatching {
                        http.newCall(Request.Builder().url(location).build()).execute().use { response ->
                            check(response.isSuccessful)
                            val source=response.body!!.source(); source.request(512_001)
                            val bytes=source.readByteArray(minOf(source.buffer.size,512_001))
                            describe(String(bytes,Charsets.UTF_8),location)?.let(found)
                        }
                    }
                } catch(e: SocketTimeoutException) { } catch(e: Exception) { if(cancelled()) break }
            }
        }
    }
    internal class TransportError(val action: String,val httpCode: Int,val upnpCode: String): IllegalStateException(
        "TV rejected $action ($httpCode${if(upnpCode.isBlank()) "" else "/$upnpCode"}).")
    private fun soap(device: Device,action: String,fields: List<Pair<String,String>>): String {
        require(URL(device.endpoint).protocol=="http" && CastSupport.isLan(InetAddress.getByName(URL(device.endpoint).host)))
        val body="<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$action xmlns:u=\"${device.service}\">"+
            fields.joinToString("") { (key,value)->"<$key>${CastSupport.xml(value)}</$key>" }+"</u:$action></s:Body></s:Envelope>"
        return http.newCall(Request.Builder().url(device.endpoint).header("SOAPAction","\"${device.service}#$action\"")
            .post(body.toRequestBody("text/xml; charset=utf-8".toMediaType())).build()).execute().use {
            val body=it.body?.string().orEmpty()
            if(!it.isSuccessful) {
                val code=runCatching { parse(body).value("errorCode") }.getOrDefault("")
                throw TransportError(action,it.code,code)
            }
            body
        }
    }
    fun load(device: Device,media: CastSupport.Media) {
        val sourceMime=media.mimeHint ?: CastSupport.mime(media.url)
        val mime=if(sourceMime=="video/mp2t") "video/mpeg" else sourceMime
        // Some Samsung TVs decide which controls to enable before any HTTP
        // response. Advertise byte seeking only for actual range-backed files.
        val resource = if (!media.live && media.proxied && media.seekableSize > 0) {
            val duration = if (media.durationMs > 0) {
                val ms=media.durationMs
                val time=String.format(java.util.Locale.US,"%d:%02d:%02d.%03d",
                    ms/3600000, ms/60000%60, ms/1000%60, ms%1000)
                " duration=\"$time\""
            } else ""
            "protocolInfo=\"http-get:*:$mime:${CastFileFormat.features(true)}\" size=\"${media.seekableSize}\"$duration"
        } else "protocolInfo=\"http-get:*:$mime:*\""
        val metadata="<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>${CastSupport.xml(media.title)}</dc:title><upnp:class>object.item.videoItem</upnp:class><res $resource>${CastSupport.xml(media.url)}</res></item></DIDL-Lite>"
        // Samsung rejects a new Play transition if the previous resource is still active.
        runCatching { action(device,"Stop") }
        try {
            soap(device,"SetAVTransportURI",listOf("InstanceID" to "0","CurrentURI" to media.url,"CurrentURIMetaData" to metadata))
        } catch(e: TransportError) {
            if(e.upnpCode !in listOf("714","716"))throw e
            // Some renderers reject DIDL metadata but can inspect the same HTTP resource.
            soap(device,"SetAVTransportURI",listOf("InstanceID" to "0","CurrentURI" to media.url,"CurrentURIMetaData" to ""))
        }
        soap(device,"Play",listOf("InstanceID" to "0","Speed" to "1"))
    }

    // Called only after PLAYING. A new cast often has only a second or two
    // of local progress. Seeking then can race the TV opening its first range.
    fun resumeAfterStart(device: Device, media: CastSupport.Media) {
        if (media.live || media.position < 5000) return
        if (media.durationMs > 0 && media.position >= media.durationMs) return
        // Resuming is optional. A TV rejecting Seek must not reload the movie.
        runCatching { seek(device,media.position) }
    }
    fun action(device: Device,action: String) { soap(device,action,if(action=="Play") listOf("InstanceID" to "0","Speed" to "1") else listOf("InstanceID" to "0")) }
    private fun transportState(device: Device) =
        parse(soap(device,"GetTransportInfo",listOf("InstanceID" to "0"))).value("CurrentTransportState").trim()
    fun playing(device: Device) = transportState(device) == "PLAYING"

    // Samsung may spend several seconds opening an MKV and fetching its index.
    // Replacing the source during TRANSITIONING cancels a valid startup.
    internal suspend fun awaitPlayback(device: Device, clock: () -> Long = System::nanoTime,
                                       poll: suspend () -> Unit = { kotlinx.coroutines.delay(500) }): Boolean {
        val started = clock()
        while (true) {
            poll()
            val state = transportState(device)
            if (state == "PLAYING") return true
            val limitMs = if (state == "TRANSITIONING") 25_000L else 6_000L
            if (clock() - started >= TimeUnit.MILLISECONDS.toNanos(limitMs)) return false
        }
    }
    private fun positionInfo(device: Device) = parse(soap(device,"GetPositionInfo",listOf("InstanceID" to "0")))
    private fun Element.positionMs(): Long {
        val parts=value("RelTime").trim().split(':')
        require(parts.size==3) { "This TV does not report a seek position" }
        val h=parts[0].toLong()
        val m=parts[1].toLong()
        val s=parts[2].toDouble()
        require(h in 0..9999 && m in 0..59 && s>=0 && s<60) { "Invalid TV playback time" }
        return (h*3600+m*60)*1000+(s*1000).toLong()
    }
    fun position(device: Device) = positionInfo(device).positionMs()

    fun seek(device: Device,position: Long) {
        val seconds=(position.coerceAtLeast(0)/1000)
        soap(device,"Seek",listOf("InstanceID" to "0","Unit" to "REL_TIME","Target" to "%02d:%02d:%02d".format(java.util.Locale.US,seconds/3600,seconds/60%60,seconds%60)))
    }
}
