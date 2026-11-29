package com.example.greenstreem

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.net.URLEncoder
import java.security.MessageDigest

/** Last series queue, private to the configured provider/account. */
internal data class SeriesPlaybackQueue(
    val urls: List<String>, val titles: List<String>, val keys: List<String>,
    val seriesId: Int, val seriesName: String?, val seriesCover: String?
) {
    fun indexOf(key: String, url: String) = if(urls.size==titles.size && urls.size==keys.size) {
        keys.indices.firstOrNull { keys[it]==key && urls[it]==url } ?: -1
    } else -1

    companion object {
        private val gson=Gson()
        private fun prefs(c:Context)=c.getSharedPreferences("iptv_prefs",Context.MODE_PRIVATE)
        private fun storageKey(c:Context):String {
            val p=prefs(c)
            val identity=listOf("playlist_type","server_url","username","password","m3u_url")
                .joinToString("\u0000") { p.getString(it,"").orEmpty() }
            return "series_playback_queue_"+MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }
        fun save(c:Context,queue:SeriesPlaybackQueue) {
            prefs(c).edit().putString(storageKey(c),gson.toJson(queue)).apply()
        }
        fun restore(c:Context,key:String,url:String):SeriesPlaybackQueue? {
            val saved=runCatching { gson.fromJson(prefs(c).getString(storageKey(c),""),SeriesPlaybackQueue::class.java) }.getOrNull()
            if(saved!=null && runCatching { saved.indexOf(key,url)>=0 }.getOrDefault(false))return saved
            // Upgrade path: 1.9.75 already cached the episode catalog, but not the
            // playback queue. Match both episode key and exact source URL.
            return legacyCachedQueue(c,key,url)?.also { save(c,it) }
        }
        private fun legacyCachedQueue(c:Context,key:String,url:String):SeriesPlaybackQueue? = runCatching {
            val id=key.removePrefix("series_").substringBefore("_s").toIntOrNull() ?: return null
            val p=prefs(c)
            val base=XtreamManager.baseUrl
            val m3u=if(p.getString("playlist_type","")=="m3u")p.getString("m3u_url","").orEmpty()
                else if(base.isBlank())"" else "$base/get.php?username=${URLEncoder.encode(XtreamManager.username,"UTF-8")}&password=${URLEncoder.encode(XtreamManager.password,"UTF-8")}&type=m3u_plus&output=ts"
            val prefix="series_fallback_${"$base|${XtreamManager.username}|$m3u".hashCode()}_${id}_"
            val type=object:TypeToken<Map<String,List<XtreamEpisode>>>(){}.type
            p.all.keys.filter { it.startsWith(prefix) && !it.endsWith("_at") }.forEach { cacheKey ->
                val groups=gson.fromJson<Map<String,List<XtreamEpisode>>>(p.getString(cacheKey,""),type).orEmpty()
                val hasRealSeason=groups.any { (season,episodes) -> (season.toIntOrNull() ?: 0)>0 || episodes.any { (it.season ?: 0)>0 } }
                val entries=groups.entries.sortedWith(compareBy<Map.Entry<String,List<XtreamEpisode>>> { it.key.toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it.key })
                    .filter { !hasRealSeason || it.key.toIntOrNull()!=0 }
                    .flatMap { (season,episodes) -> episodes.sortedWith(compareBy<XtreamEpisode> { it.episodeNum ?: Int.MAX_VALUE }.thenBy { it.title }).map { season to it } }
                    .distinctBy { it.second.id }
                val queue=SeriesPlaybackQueue(
                    entries.map { (_,ep) -> ep.directUrl?.takeIf { it.isNotBlank() } ?: "$base/series/${XtreamManager.username}/${XtreamManager.password}/${ep.id}.${ep.containerExtension ?: "mp4"}" },
                    entries.map { it.second.title },entries.map { (season,ep) -> "series_${id}_s${season}_ep${ep.id}" },
                    id,null,null)
                if(queue.indexOf(key,url)>=0)return queue
            }
            null
        }.getOrNull()
    }
}
