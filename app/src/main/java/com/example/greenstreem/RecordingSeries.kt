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
            it.getString("channel")==channel.name && it.getString("pc")==recorder(c) &&
            (title==null || SeriesAirings.key(it.getString("title"))==SeriesAirings.key(title)) }
    }
    private fun recorder(c:Context) = if(PcRecorder.enabled(c)) PcRecorder.address(c) else ""
    fun airings(listings:List<XtreamEpgListing>) = listings.map {
        SeriesAirings.Airing(DataUtils.decodeBase64(it.title),it.startTimestamp*1000,it.stopTimestamp*1000,DataUtils.decodeBase64(it.description))
    }
    /** Include jobs created on other paired devices. A failed or partial recording
     * can be tried again when the episode airs later. */
    fun history(c: Context, remote: org.json.JSONArray?, channel: String, guide: List<SeriesAirings.Airing>): SeriesAirings.Index {
        val seen = SeriesAirings.Index()
        val byTime = guide.associateBy { it.start }
        fun remember(title: String, origin: String, time: Long, state: String, bytes: Long, file: String = "") {
            if (state != "Scheduled" && state != "Recording" && !(state == "Completed" && bytes > 0)) return
            val airing = byTime[time]?.takeIf { origin == channel && SeriesAirings.key(it.title) == SeriesAirings.key(title) }
            val code = RecordingNames.xmlCode(null, file).orEmpty()
            val saved = SeriesAirings.identify(title, code)
            seen.add(if (saved.number == null && airing != null) airing.episode else saved)
        }
        if (remote == null) {
            RecordingSchedule.jobs(c).forEach {
                remember(it.title, it.channel, it.guideStart, it.state, it.bytes, it.file)
            }
        } else for (n in 0 until remote.length()) {
            val job = remote.getJSONObject(n)
            remember(job.optString("title"), job.optString("channel"),
                job.optLong("guide_start").takeIf { it > 0 } ?: job.optLong("start"),
                job.optString("state"), job.optLong("bytes"))
            if (job.optString("state") in listOf("Scheduled", "Recording") ||
                (job.optString("state") == "Completed" && job.optLong("bytes") > 0)) {
                seen.addKey(job.optString("episode_key"))
            }
        }
        return seen
    }

    // Removing a watched episode should not put it back in the queue on the next refresh.
    fun rememberDeletion(c: Context, jobId: String, title: String, state: String, file: String = "") {
        if (state != "Completed") return
        val rule = episodes(c).getString("episode_" + jobId.removePrefix("pc:"), null) ?: return
        val key = SeriesAirings.identify(title, RecordingNames.xmlCode(null, file).orEmpty()).key
        if (key.isEmpty() || !prefs(c).contains("rule_$rule")) return
        synchronized(this) {
            val old = episodes(c).getStringSet("watched_$rule", emptySet()).orEmpty()
            episodes(c).edit().putStringSet("watched_$rule", old + key).apply()
        }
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
                val existing=if(PcRecorder.enabled(c)) PcRecorder.jobs(c).getJSONArray("jobs") else null
                val seen=history(c, existing, channel.name, guide)
                // Older installs may have a separate rule for each subtitle of the same show.
                for (rule in rules) {
                    episodes(c).getStringSet("watched_" + rule.getString("id"), emptySet()).orEmpty().forEach(seen::addKey)
                }
                for(rule in rules) {
                    if(rule.getString("pc")!=recorder(c)) continue
                    val id=rule.getString("id")
                    val pc=rule.getString("pc").isNotEmpty()
                    val name=rule.getString("title")
                    val candidates=SeriesAirings.candidates(name,guide,System.currentTimeMillis(),rule.getLong("from"))
                    for(slot in candidates) {
                        if(rule.getString("pc")!=recorder(c) || rule.getString("profile")!=profile(c)) break
                        val jobId=UUID.nameUUIDFromBytes("$id/${slot.start}".toByteArray()).toString()
                        if(owns(c,jobId)) continue
                        if(seen.contains(slot.episode)) {
                            skipped++
                            if(title!=null && !store.contains("rule_$id")) store.edit().putString("rule_$id",rule.toString()).apply()
                            continue
                        }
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
                            val label = slot.recordingTitle()
                            if(pc) {
                                val saved=PcRecorder.schedule(c,label,channel.name,url,start,slot.end,guideStart=start,
                                    jobId=jobId,episodeKey=slot.episode.key)
                                if (saved.optBoolean("duplicate")) {
                                    seen.add(slot.episode)
                                    if (!store.contains("rule_$id")) store.edit().putString("rule_$id",rule.toString()).apply()
                                    skipped++
                                    continue
                                }
                            } else RecordingSchedule.add(c,label,channel.name,url,start,slot.end,guideStart=slot.start,jobId=jobId,
                                episode=RecordingNames.episode(slot.title,slot.description,slot.start))
                            // Mark only successful bookings. A later rerun is still
                            // eligible when the first airing conflicts with another job.
                            seen.add(slot.episode)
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

    data class Repeat(val server: String, val id: String, val title: String, val channel: String,
                      val start: Long, val keep: String, val keepStart: Long)

    // Earlier versions queued every airing. Only review matching one-off jobs
    // created by this profile's own rule. A plain show name proves nothing.
    private fun repeats(c: Context, server: String, remote: org.json.JSONArray?): List<Repeat> {
        val active = rules(c).filter { it.getString("pc") == server && it.getString("profile") == profile(c) }
            .associateBy { it.getString("id") }
        val owned = episodes(c)
        val now = System.currentTimeMillis()
        data class Entry(val id: String, val title: String, val channel: String, val start: Long, val future: Boolean)
        val groups = mutableMapOf<List<String>, MutableList<Entry>>()
        fun consider(id: String, title: String, channel: String, start: Long, state: String, bytes: Long,
                     code: String = "", storedKey: String = "") {
            val rule = owned.getString("episode_$id", null) ?: return
            if (active[rule]?.getString("channel") != channel) return
            val future = state == "Scheduled" && start > now && bytes == 0L
            if (!future && state != "Recording" && !(state == "Completed" && bytes > 0)) return
            val key = SeriesAirings.identify(title, code).key
            if (key.isEmpty()) return
            groups.getOrPut(listOf(rule, title, key, storedKey)) { mutableListOf() }
                .add(Entry(id, title, channel, start, future))
        }
        if (remote == null) {
            for (job in RecordingSchedule.jobs(c)) {
                if (job.repeating() || job.series.isNotEmpty() || job.padBefore != 0 || job.padAfter != 0) continue
                consider(job.id, job.title, job.channel, job.start, job.state, job.bytes,
                    RecordingNames.xmlCode(null, job.file).orEmpty())
            }
        } else for (n in 0 until remote.length()) {
            val job = remote.getJSONObject(n)
            if (job.optInt("weekly") != 0 || job.optString("series").isNotEmpty() ||
                job.optString("repeat_mode", "once") != "once" ||
                job.optInt("pad_before") != 0 || job.optInt("pad_after") != 0) continue
            consider(job.getString("id"), job.getString("title"), job.getString("channel"), job.getLong("start"),
                job.getString("state"), job.optLong("bytes"), storedKey = job.optString("episode_key"))
        }
        return groups.values.flatMap { entries ->
            val first = entries.minBy { it.start }
            entries.filter { it.future && it.start > first.start }.map {
                Repeat(server, it.id, it.title, it.channel, it.start, first.id, first.start)
            }
        }.sortedBy { it.start }
    }

    suspend fun reviewRepeats(c: Context, confirmed: List<Repeat>? = null): List<Repeat> = withContext(Dispatchers.IO) {
        lock.withLock {
            val server = recorder(c)
            val remote = if (server.isEmpty()) null else PcRecorder.jobs(c).getJSONArray("jobs")
            check(server == recorder(c)) { "Recorder changed. Review repeats again." }
            val current = repeats(c, server, remote)
            if (confirmed == null) return@withLock current
            check(current.containsAll(confirmed)) { "Schedules changed. Review repeats again." }
            if (remote != null) {
                for (item in confirmed) PcRecorder.skipRepeat(c, item)
            } else synchronized(RecordingSchedule) {
                check(repeats(c, server, null).containsAll(confirmed)) { "Schedules changed. Review repeats again." }
                val jobs = RecordingSchedule.jobs(c).associateBy { it.id }
                for (item in confirmed) {
                    val job = jobs.getValue(item.id)
                    check(job.start > System.currentTimeMillis() && !RecordingService.isRecording(job.id))
                    RecordingSchedule.cancel(c, job)
                }
            }
            confirmed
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
            episodes(c).edit().remove("watched_$id").apply()
        }
    }
}
