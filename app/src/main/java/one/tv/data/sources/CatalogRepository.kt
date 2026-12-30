package one.tv

import android.content.Context
import kotlinx.coroutines.*
import one.tv.domain.models.*
import one.tv.domain.repositories.MediaRepository

// Keep the Java package bridge until SQLite and the streaming parsers can be split safely.
internal data class GuideSearchHit(val source:String,val sourceName:String,val id:String,val name:String,val selected:Boolean=false,val exact:Boolean=false,val currentTitle:String="")

internal data class GuideFieldCandidate(val id:String,val name:String,val selected:Boolean,val preview:String,val currentTitle:String)

internal class CatalogRepository(context:Context):MediaRepository {
    private val app=context.applicationContext
    internal val store by lazy { Catalog.open(app) }
    init { GuideRowsCache.observe(one.tv.system.preferences.OnePreferences.sources(app)) }
    private val serial=Catalog.worker.asCoroutineDispatcher()
    suspend fun <T> io(action:Catalog.()->T):T=withContext(serial){store.action()}

    // EPG reads must not queue behind playlist downloads on Catalog.worker.
    suspend fun <T> readGuide(action:Catalog.()->T):T=withContext(guideReader){ store.action() }

    suspend fun sources(kind:Int)=io {
        rows("SELECT id,name,url,status,stamp,embedded FROM sources WHERE k=? ORDER BY id",kind.toString())
            .map { Source(it[0],it[1],it[2],it[3],it[4].toLongOrNull()?:0,it[5]) }
    }
    suspend fun imageSources(field:Int)=io {
        val names=rows("SELECT id,name FROM sources WHERE k=2").associate { it[0] to it[1] }
        order(2,-1).filter { source -> field==1 || rows("SELECT id FROM sources WHERE id=? AND url=?",source,NativeGuideStore.URL).isEmpty() }.map { it to names[it].orEmpty() }
    }
    suspend fun stations(id:String)=io {
        rows("SELECT id,name,alias,logo FROM channels WHERE s=? ORDER BY name",id)
            .map { Station(it[0],it[1],it[2],it[3]) }
    }
    suspend fun fieldCandidates(group:ChannelGroup,source:String,field:Int,query:String):List<GuideFieldCandidate> = withContext(guideReader){
        val catalog=store
        val (list,station)=group.preferred.guideStation()
        val selected=catalog.guideResolver().matchField(list,station,source,field)
        val term=Catalog.norm(query)
        val suggested=Catalog.norm(group.name)
        val now=System.currentTimeMillis().toString()
        catalog.rows("SELECT id,name,alias,logo FROM channels WHERE s=? ORDER BY name,id",source)
            .asSequence().filter { item -> term.isBlank() || item.take(3).any { Catalog.norm(it).contains(term) } }
            .sortedWith(compareByDescending<Array<String>> { it[0]==selected }
                .thenByDescending { suggested.isNotBlank() && it.take(3).any { value -> Catalog.norm(value).contains(suggested) } })
            .take(250).map { item ->
                val row=catalog.rows("""SELECT p.title,COALESCE(NULLIF(art.poster,''),p.image),
                    COALESCE(art.fanart,'') FROM shows p LEFT JOIN show_artwork art ON art.s=p.s AND art.id=p.id AND art.a=p.a
                    WHERE p.s=? AND p.id=? AND p.a<=? AND p.b>? ORDER BY p.a DESC LIMIT 1""",source,item[0],now,now).firstOrNull()
                val preview=when(field){2 -> row?.get(1).orEmpty();4 -> row?.get(2).orEmpty();3 -> item[3];else -> ""}
                GuideFieldCandidate(item[0],item[1],item[0]==selected,preview,row?.get(0).orEmpty())
            }.toList()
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


    suspend fun searchGuide(group:ChannelGroup,query:String?=null):List<GuideSearchHit> = withContext(guideReader){
        val words=if(query!=null)listOf(query) else group.broadcasts.flatMap {
            when(it){
                is Broadcast.Terrestrial -> listOf(it.name)
                is Broadcast.Internet -> listOf(it.name,it.entry.channel.alias,it.entry.channel.id)
            }
        }+group.name
        val normalized=words.map(Catalog::norm).filter(String::isNotBlank).toSet()
        val canonical=words.map(::guideChannelName).filter(String::isNotBlank).toSet()
        val (list,station)=group.preferred.guideStation()
        val catalog=store
        val resolver=catalog.guideResolver()
        val active=resolver.rankedChannel(list,0,station)
        val linked=active.associateWith { resolver.match(list,station,it) }
        val primary=catalog.prefs.getString("map/primary/$list/${station[0]}","").orEmpty()
        val now=System.currentTimeMillis().toString()
        val identities=GuideChannelIdentity(catalog.ctx)
        val identity=identities.resolve(words)
        catalog.guideCandidates().asSequence().mapNotNull { item ->
            val name=Catalog.norm(item.name)
            val id=Catalog.norm(item.id)
            val exact=name in normalized || id in normalized || guideChannelName(item.name) in canonical ||
                (identity.isNotBlank() && identities.resolve(listOf(item.id,item.name))==identity)
            val linkedMatch=linked[item.source]==item.id
            val selected=linkedMatch && (primary.isEmpty() || item.source==primary)
            if(exact || (query==null && linkedMatch) || normalized.any { name.contains(it) || id.contains(it) })
                item.copy(selected=selected,exact=exact) else null
        }.sortedWith(compareByDescending<GuideSearchHit>{it.selected}.thenByDescending { it.exact })
            .take(250).map { item ->
                val title=catalog.rows("SELECT title FROM shows WHERE s=? AND id=? AND a<=? AND b>? ORDER BY a DESC LIMIT 1",
                    item.source,item.id,now,now).firstOrNull()?.first().orEmpty()
                item.copy(currentTitle=title)
            }.toList()
    }

    suspend fun logoGuideIds(broadcast:Broadcast):List<String> = withContext(guideReader){
        val (list,station)=broadcast.guideStation()
        val resolver=store.guideResolver()
        val sources=resolver.rankedChannel(list,0,station)+resolver.rankedChannel(list,3,station)
        sources.distinct().map { source ->
            if(source in resolver.rankedChannel(list,3,station))resolver.matchField(list,station,source,3)
            else resolver.match(list,station,source)
        }.filter(String::isNotBlank).distinct()
    }

    suspend fun hasGuide(group:ChannelGroup):Boolean=withContext(guideReader){
        val catalog=store
        val resolver=catalog.guideResolver()
        group.broadcasts.any { broadcast ->
            val (list,station)=broadcast.guideStation()
            resolver.rankedChannel(list,0,station).any { source ->
                val id=resolver.match(list,station,source)
                id.isNotEmpty() && catalog.rows("SELECT 1 FROM shows WHERE s=? AND id=? AND b>? LIMIT 1",source,id,System.currentTimeMillis().toString()).isNotEmpty()
            }
        }
    }

    fun cachedGuideRow(group:ChannelGroup,start:Long,end:Long):List<GridProgramme>? =
        GuideRowsCache[GuideRowsCache.key(group,start,end)]

    suspend fun guideRow(group:ChannelGroup,start:Long,end:Long,landscape:Boolean?=null):List<GridProgramme> {
        val key=GuideRowsCache.key(group,start,end,landscape)
        GuideRowsCache[key]?.let { return it }
        return withContext(guideReader){
            GuideRowsCache[key]?.let { return@withContext it }
            val row=group.broadcasts.firstNotNullOfOrNull { broadcast ->
                val (list,station)=broadcast.guideStation()
                store.guideResolver().grid(list,station,start,end,landscape).takeIf { it.isNotEmpty() }
            }.orEmpty()
            GuideRowsCache.put(key,row)
            row
        }
    }

    /** Daily rows bypass the expensive decorated guide cache. No artwork/HTTP. */
    suspend fun dashboardSchedule(group:ChannelGroup,start:Long,end:Long):List<GridProgramme> = withContext(guideReader){
        group.broadcasts.firstNotNullOfOrNull { broadcast ->
            val (list,station)=broadcast.guideStation()
            store.guideResolver().dashboardSchedule(list,station,start,end).takeIf { it.isNotEmpty() }
        }.orEmpty()
    }

    /** Query image roles independently of the first broadcast that provided the schedule. */
    suspend fun programmeArtwork(group:ChannelGroup,show:GridProgramme,landscape:Boolean):GuideArtworkLookup=withContext(guideReader){
        val resolver=store.guideResolver()
        val field=if(landscape)4 else 2
        val (list,station)=group.preferred.guideStation()
        val first=resolver.artworkFor(list,station,show,landscape)
        // Respect explicit source/channel choices. Only try another equivalent broadcast when
        // filling is permitted, and never tune an alternate channel for artwork.
        if(first.candidates.isNotEmpty() || !store.flag("fill$list") ||
            store.prefs.getString("map/block/$list/${station[0]}","")=="1" ||
            store.prefs.getString("map/field/$field/$list/${station[0]}","").orEmpty().isNotBlank() ||
            store.prefs.getString((if(landscape)"fanart" else "thumb")+list,"").orEmpty().isNotBlank())
            return@withContext first
        val diagnostics=first.diagnostics.toMutableList()
        for(broadcast in group.broadcasts.drop(1).take(2)){
            ensureActive()
            val (other,identity)=broadcast.guideStation()
            val lookup=resolver.artworkFor(other,identity,show,landscape)
            diagnostics.addAll(lookup.diagnostics)
            if(lookup.candidates.isNotEmpty())return@withContext GuideArtworkLookup(lookup.candidates,diagnostics,lookup.episode ?: first.episode,(first.identityUrls+lookup.identityUrls).distinct().take(24))
        }
        GuideArtworkLookup(diagnostics=diagnostics,episode=first.episode,identityUrls=first.identityUrls)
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
