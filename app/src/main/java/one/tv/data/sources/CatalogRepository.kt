package one.tv

import android.content.Context
import kotlinx.coroutines.*
import one.tv.domain.models.*
import one.tv.domain.repositories.MediaRepository

// Keep the Java package bridge until SQLite and the streaming parsers can be split safely.
internal class CatalogRepository(context:Context):MediaRepository {
    private val app=context.applicationContext
    internal val store by lazy { Catalog.open(app) }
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
    override suspend fun entries(kind:SourceKind)=io {
        require(kind!=SourceKind.GUIDE)
        val names=rows("SELECT id,name FROM sources WHERE k=?",kind.id.toString()).associate { it[0] to it[1] }
        buildList<Entry> {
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


    suspend fun guideRows(channels:List<ChannelGroup>,start:Long,end:Long)=io {
        val now=System.currentTimeMillis()
        val today=guideDay(now)
        val tomorrow=guideDay(now,1)
        val after=guideDay(now,2)
        val prepared=PreparedGuide(this)
        val revision=prepared.revision()
        channels.map { group ->
            if(start<today || end>after) prepared.raw(group,start,end)
            else listOf(today,tomorrow).filter { day -> day<end && guideDay(day,1)>start }
                .flatMap { day -> prepared.day(group,day,revision) }
                .filter { it.start<end && it.end>start }.distinctBy { it.start }
        }
    }

    suspend fun prepareGuide(channels:List<ChannelGroup>) {
        val now=System.currentTimeMillis()
        io { PreparedGuide(this).prune(now) }
        for(group in channels){
            guideRows(listOf(group),guideDay(now),guideDay(now,2))
            yield()
        }
    }

    override suspend fun current(entry:Entry,time:Long)=io {
        val data=current(entry.source,entry.channel.columns(),time)
        Programme(data[2],data[3],data[4],data[6])
    }
}
