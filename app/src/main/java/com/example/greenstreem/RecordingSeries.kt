package com.example.greenstreem

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID

/** Series use independent one-time jobs. Never repurpose a legacy repeating schedule. */
internal object RecordingSeries {
    private val lock = Mutex()
    private fun prefs(c: Context) = c.getSharedPreferences("guide_series_v1",0)
    private fun episodes(c: Context) = c.getSharedPreferences("guide_episodes_v1",0)
    fun rules(c: Context) = prefs(c).all.filterKeys { it.startsWith("rule_") }.values.mapNotNull {
        runCatching { JSONObject(it as String) }.getOrNull()
    }
    fun owns(c:Context,id:String) = episodes(c).contains("episode_"+id.removePrefix("pc:"))
    private fun profile(c:Context) = PlaylistProfilesManager.getActiveProfileId(c).orEmpty()
    fun matching(c:Context,channel:Channel,title:String?=null): List<JSONObject> {
        val list=rules(c)
        if(list.isEmpty()) return emptyList()
        val profile=profile(c)
        return list.filter { it.getString("profile")==profile && it.getLong("stream")==channel.id &&
            it.getString("channel")==channel.name && (title==null || SeriesAirings.key(it.getString("title"))==SeriesAirings.key(title)) }
    }
    private fun recorder(c:Context) = if(PcRecorder.enabled(c)) PcRecorder.address(c) else ""
    fun airings(listings:List<XtreamEpgListing>) = listings.map {
        SeriesAirings.Airing(DataUtils.decodeBase64(it.title),it.startTimestamp*1000,it.stopTimestamp*1000,DataUtils.decodeBase64(it.description))
    }
    data class Result(val added:Int,val skipped:Int,val problem:String?)
    suspend fun schedule(c:Context,channel:Channel,url:String,listings:List<XtreamEpgListing>,title:String?=null,from:Long=0L) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val found=matching(c,channel,title)
                val rules=if(title!=null && found.isEmpty()) listOf(JSONObject()
                    .put("id",UUID.randomUUID().toString()).put("profile",profile(c)).put("title",title)
                    .put("channel",channel.name).put("stream",channel.id).put("from",from).put("pc",recorder(c))) else found
                var added=0
                var skipped=0
                var problem:String?=null
                val store=prefs(c)
                val guide=airings(listings)
                for(rule in rules) {
                    if(rule.getString("pc")!=recorder(c)) continue
                    val id=rule.getString("id")
                    val pc=rule.getString("pc").isNotEmpty()
                    val name=rule.getString("title")
                    val candidates=SeriesAirings.matches(name,guide,System.currentTimeMillis(),rule.getLong("from"))
                    val existing=if(pc) PcRecorder.jobs(c).getJSONArray("jobs") else null
                    for(slot in candidates) {
                        if(rule.getString("pc")!=recorder(c) || rule.getString("profile")!=profile(c)) break
                        val jobId=UUID.nameUUIDFromBytes("$id/${slot.start}".toByteArray()).toString()
                        if(owns(c,jobId)) continue
                        if(existing!=null && (0 until existing.length()).any { n ->
                            val job=existing.getJSONObject(n)
                            job.optString("state") in listOf("Scheduled","Recording") &&
                                job.optLong("start")<slot.end && job.optLong("end")>slot.start
                        }) { skipped++; continue }
                        // Allow the single recorder to close a preceding file before a back-to-back episode.
                        val adjacent = !pc && RecordingSchedule.jobs(c).any {
                            it.state in listOf("Scheduled","Recording") && it.end==slot.start
                        }
                        val start=maxOf(System.currentTimeMillis(),slot.start + if(adjacent) 3000L else 0L)
                        try {
                            if(pc) PcRecorder.schedule(c,name,channel.name,url,start,slot.end,guideStart=slot.start,jobId=jobId)
                            else RecordingSchedule.add(c,name,channel.name,url,start,slot.end,guideStart=slot.start,jobId=jobId,
                                episode=RecordingNames.episode(slot.title,slot.description,slot.start))
                            if (!store.contains("rule_"+id)) store.edit().putString("rule_"+id,rule.toString()).apply()
                            episodes(c).edit().putString("episode_"+jobId,id).apply()
                            added++
                        } catch(e: Exception) {
                            if(e is CancellationException) throw e
                            skipped++
                            problem=e.message
                            if (!pc && e.message?.contains("overlap")!=true) break
                        }
                    }
                }
                Result(added,skipped,problem)
            }
        }

    suspend fun stop(c:Context,rule:JSONObject) = withContext(Dispatchers.IO) {
        lock.withLock {
            val store=prefs(c)
            val id=rule.getString("id")
            val pc=rule.getString("pc")
            if(pc.isEmpty()) {
                synchronized(RecordingSchedule) {
                    RecordingSchedule.jobs(c).filter { it.state=="Scheduled" && it.start>System.currentTimeMillis() &&
                        episodes(c).getString("episode_"+it.id,null)==id && !it.repeating() }.forEach { RecordingSchedule.cancel(c,it) }
                }
            } else {
                check(pc==PcRecorder.address(c) && PcRecorder.connected(c)) { "Reconnect the computer that holds this series first." }
                val jobs=PcRecorder.jobs(c).getJSONArray("jobs")
                for(n in 0 until jobs.length()) {
                    val job=jobs.getJSONObject(n)
                    if(job.optString("state")=="Scheduled" && job.optLong("start")>System.currentTimeMillis() &&
                        job.optInt("weekly")==0 && episodes(c).getString("episode_"+job.getString("id"),null)==id)
                        PcRecorder.cancel(c,job.getString("id"))
                }
            }
            store.edit().remove("rule_"+id).apply()
        }
    }
}
