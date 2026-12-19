package one.tv

import android.content.Context
import kotlinx.coroutines.*
import one.tv.domain.models.*
import one.tv.domain.repositories.MediaRepository

// Keep the Java package bridge until SQLite and the streaming parsers can be split safely.
internal data class GuideSearchHit(val source:String,val sourceName:String,val id:String,val name:String)

internal class CatalogRepository(context:Context):MediaRepository {
    private val app=context.applicationContext
    internal val store by lazy { Catalog.open(app) }
    init { GuideRowsCache.observe(one.tv.system.preferences.OnePreferences.sources(app)) }
    private val serial=Catalog.worker.asCoroutineDispatcher()
    suspend fun <T> io(action:Catalog.()->T):T=withContext(serial){store.action()}

    suspend fun sources(kind:Int)=io {
        rows("SELECT id,name,url,status,stamp,embedded FROM sources WHERE k=? ORDER BY id",kind.toString())
            .map { Source(it[0],it[1],it[2],it[3],it[4].toLongOrNull()?:0,it[5]) }
    }
    suspend fun stations(id:String)=io {
        rows("SELECT id,name,alias,logo FROM channels WHERE s=? ORDER BY name",id)
            .map { Station(it[0],it[1],it[2],it[3]) }
    }
    override suspend fun entries(kind:SourceKind)=withContext(guideReader){ store.channelEntries(kind) }

    private fun Catalog.channelEntries(kind:SourceKind):List<Entry> {
        require(kind!=SourceKind.GUIDE)
        val names=rows("SELECT id,name FROM sources WHERE k=?",kind.id.toString()).associate { it[0] to it[1] }
        return buildList<Entry> {
            for(id in order(kind.id,-1)){
                db.rawQuery("SELECT id,name,alias,logo,url FROM channels WHERE s=? ORDER BY rowid",arrayOf(id)).use { cursor ->
                    while(cursor.moveToNext()){
                        fun read(i:Int)=cursor.getString(i).orEmpty()
                        add(Entry(id,names[id].orEmpty(),Station(read(0),read(1),read(2),read(3)),read(4)))
                    }
                }
            }
        }
    }
    suspend fun televisionEntry(source:String,id:String):Entry?=io {
        if(!flag("on$source")) return@io null
        rows("""SELECT c.id,c.name,c.alias,c.logo,c.url,s.name FROM channels c
            JOIN sources s ON c.s=s.id WHERE s.k=0 AND c.s=? AND c.id=?""",source,id)
            .firstOrNull()?.let { Entry(source,it[5],Station(it[0],it[1],it[2],it[3]),it[4]) }
    }


    private fun Catalog.guideCandidates():List<GuideSearchHit>{
        val names=rows("SELECT id,name FROM sources WHERE k=2").associate { it[0] to it[1] }
        return order(2,-1).flatMap { source ->
            rows("SELECT id,name FROM channels WHERE s=? ORDER BY name,id",source).map {
                GuideSearchHit(source,names[source].orEmpty(),it[0],it[1])
            }
        }
    }

    suspend fun searchGuide(text:String):List<GuideSearchHit> = io {
        val wanted=Catalog.norm(text)
        if(wanted.isBlank())emptyList()
        else guideCandidates().asSequence().filter {
            Catalog.norm(it.name).contains(wanted) || Catalog.norm(it.id).contains(wanted)
        }.sortedBy { Catalog.norm(it.name)!=wanted }.take(250).toList()
    }

    suspend fun autoAssignGuide(group:ChannelGroup):Int=io {
        val broadcast=group.preferred
        val (list,station)=broadcast.guideStation()
        val names=group.broadcasts.map { guideChannelName(it.name) }.filter(String::isNotBlank).toSet()
        val displayNames=group.broadcasts.map { Catalog.norm(it.name) }.filter(String::isNotBlank).toSet()
        val edit=prefs.edit()
        var count=0
        for((source,candidates) in guideCandidates().groupBy { it.source }){
            val key="map/$list/$source/${station[0]}"
            if(!prefs.getString(key,"").isNullOrEmpty())continue
            val exact=candidates.filter { Catalog.norm(it.name) in displayNames }
            val byId=if(broadcast is Broadcast.Internet)candidates.firstOrNull { it.id==station[0] } else null
            val matched=byId ?: (if(exact.isNotEmpty())exact else
                candidates.filter { guideChannelName(it.name) in names }).singleOrNull() ?: continue
            edit.putString(key,matched.id)
            count++
        }
        edit.apply()
        count
    }


    fun cachedGuideRow(group:ChannelGroup,start:Long,end:Long):List<GridProgramme>? =
        GuideRowsCache[GuideRowsCache.key(group,start,end)]

    suspend fun guideRow(group:ChannelGroup,start:Long,end:Long):List<GridProgramme> {
        val key=GuideRowsCache.key(group,start,end)
        GuideRowsCache[key]?.let { return it }
        return withContext(guideReader){
            GuideRowsCache[key]?.let { return@withContext it }
            val row=group.broadcasts.firstNotNullOfOrNull { broadcast ->
                val (list,station)=broadcast.guideStation()
                store.grid(list,station,start,end).takeIf { it.isNotEmpty() }
            }.orEmpty()
            GuideRowsCache.put(key,row)
            row
        }
    }

    suspend fun guideRows(channels:List<ChannelGroup>,start:Long,end:Long)=
        channels.map { guideRow(it,start,end) }

    private companion object {
        val guideReader=Dispatchers.IO.limitedParallelism(2)
    }

    override suspend fun current(entry:Entry,time:Long)=io {
        val data=current(entry.source,entry.channel.columns(),time)
        Programme(data[2],data[3],data[4],data[6])
    }
}
