package one.tv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import one.tv.CinemaDesign as D

internal data class CinemaState(
    val now:Long=System.currentTimeMillis(),
    val start:Long=now/D.interval*D.interval,
    val cursor:Long=now,
    val channels:List<ChannelGroup> = emptyList(),
    val first:Int=0,val focus:Int=0,
    val live:Broadcast?=null,
    val rows:Map<String,List<GridProgramme>> = emptyMap(),
    val revision:Int=0,
    val error:Boolean=false
){
    val visible get()=channels.subList(first,minOf(first+D.rows,channels.size))
    val group get()=channels.getOrNull(focus)
    val list get()=group?.let { rows[it.key] }.orEmpty()
    val selected get()=list.firstOrNull { cursor in it.start until it.end }
}

/** Keep visited windows and even empty rows; a real source revision marks them stale
 * without blanking the displayed guide. Sized by both row count and programme data. */
internal class CinemaRowMemory(private val maxRows:Int=192,private val maxBytes:Int=8*1024*1024){
    private data class Key(val start:Long,val channel:String)
    private data class Entry(val revision:Long,val rows:List<GridProgramme>,val bytes:Int)
    private val cache=LinkedHashMap<Key,Entry>(32,0.75f,true)
    private var bytes=0
    fun fresh(start:Long,channel:String,revision:Long):Boolean =
        cache[Key(start,channel)]?.revision==revision
    fun window(start:Long):Map<String,List<GridProgramme>> =
        cache.entries.filter { it.key.start==start }.associate { it.key.channel to it.value.rows }
    fun put(start:Long,channel:String,revision:Long,rows:List<GridProgramme>){
        val key=Key(start,channel)
        val size=4096+rows.sumOf {
            512+2*(it.title.length+it.description.length+it.image.length+it.imageAlternatives.sumOf { url->url.length+24 }+
                it.subtitle.length+it.episode.length+it.genre.length+it.credits.length+it.descriptors.length+
                it.year.length+it.country.length)
        }
        bytes-=cache.remove(key)?.bytes ?: 0
        cache[key]=Entry(revision,rows,size)
        bytes+=size
        while(cache.size>maxRows || bytes>maxBytes && cache.size>1){
            val oldest=cache.entries.iterator()
            bytes-=oldest.next().value.bytes
            oldest.remove()
        }
    }
    fun clear(){cache.clear();bytes=0}
}

/** Visible first, then six channels either side; no full-list scan or network burst. */
internal fun cinemaWanted(s:CinemaState):List<ChannelGroup> =
    (listOfNotNull(s.group)+s.visible+
        s.channels.drop(s.first+D.rows).take(D.rows)+
        s.channels.subList(maxOf(0,s.first-D.rows),s.first).asReversed()).distinctBy { it.key }

internal class CinemaGuideViewModel(private val repo:CatalogRepository):ViewModel(){
    private val current=MutableStateFlow(CinemaState())
    val state=current.asStateFlow()
    private var load:Job?=null
    private val memory=CinemaRowMemory()
    private var loadingWindow:Pair<Long,Long>?=null
    private var limit=Long.MAX_VALUE
    private var earliest=0L
    init {
        viewModelScope.launch {
            while(isActive){
                delay(D.clockStep)
                val now=System.currentTimeMillis()
                val previous=current.value
                if(previous.cursor==previous.now){
                    val start=if(now>=previous.start+D.window)now/D.interval*D.interval else previous.start
                    current.value=previous.copy(now=now,cursor=now,start=start,rows=if(start==previous.start)previous.rows else memory.window(start))
                    if(start!=previous.start)refresh()
                }else current.update { it.copy(now=now) }
            }
        }
        viewModelScope.launch {
            GuideRowsCache.revision.collectLatest {
                // Keep old rows visible while the new source data is read.
                refresh()
                val dates=try {
                    withContext(Dispatchers.IO) {
                        repo.store.rows("SELECT MIN(a),MAX(b) FROM shows").firstOrNull()
                    }
                }catch(_:android.database.SQLException){ null }
                dates?.let {
                    earliest=dates[0].toLongOrNull() ?: 0L
                    limit=dates[1].toLongOrNull() ?: current.value.now+1
                }
            }
        }
    }
    fun channels(groups:List<ChannelGroup>,live:Broadcast?,edited:Broadcast?){
        val s=current.value
        if(edited==null && groups==s.channels){
            current.update { it.copy(live=live) }
            refresh()
            return
        }
        load?.cancel()
        memory.clear()
        val index=groups.indexOfFirst { g->g.broadcasts.any { it.editorId()==(edited ?: live)?.editorId() } }
            .takeIf { it>=0 } ?: s.focus.coerceAtMost(maxOf(0,groups.lastIndex))
        val first=(index-3).coerceIn(0,maxOf(0,groups.size-D.rows))
        val now=if(edited==null && s.channels.isEmpty())System.currentTimeMillis() else s.now
        val start=if(edited==null && s.channels.isEmpty())now/D.interval*D.interval else s.start
        val cursor=if(edited==null && s.channels.isEmpty())now else s.cursor
        current.value=s.copy(channels=groups,first=first,focus=index,live=live,revision=s.revision+1,rows=emptyMap(),now=now,start=start,cursor=cursor)
        refresh()
    }
    // Batch editing can reorder the list without discarding the programme rows.
    fun present(groups:List<ChannelGroup>,selectedKey:String?){
        val s=current.value
        val index=groups.indexOfFirst { it.key==selectedKey }.takeIf { it>=0 }
            ?: s.focus.coerceIn(0,groups.lastIndex.coerceAtLeast(0))
        val first=s.first.coerceIn(maxOf(0,index-D.rows+1),index)
            .coerceAtMost((groups.size-D.rows).coerceAtLeast(0))
        val next=s.copy(channels=groups,first=first,focus=index)
        current.value=next
        if(next.visible.map { it.key }!=s.visible.map { it.key }) refresh()
    }
    private fun refresh(){
        val requested=current.value
        val version=GuideRowsCache.revision.value
        val window=requested.start to version
        // A running reader follows the latest focus instead of restarting six
        // SQL queries on each DPAD event. Only an actual data/window change cancels it.
        if(load?.isActive==true && loadingWindow==window)return
        load?.cancel()
        loadingWindow=window
        load=viewModelScope.launch {
            val attempted=mutableSetOf<String>()
            while(isActive){
                val s=current.value
                if(s.start!=window.first || GuideRowsCache.revision.value!=version)break
                s.visible.forEach { memory.fresh(s.start,it.key,version) }
                val g=cinemaWanted(s).firstOrNull {
                    !memory.fresh(s.start,it.key,version) && it.key !in attempted
                } ?: break
                attempted.add(g.key)
                try {
                    val list=repo.readGuide {
                        g.broadcasts.firstNotNullOfOrNull {
                            val (id,ch)=it.guideStation()
                            guideResolver().grid(id,ch,s.start-D.interval,s.start+D.window+D.interval,true)
                                .filter { p->p.end>p.start }.takeIf { it.isNotEmpty() }
                        }.orEmpty()
                    }
                    ensureActive()
                    if(GuideRowsCache.revision.value!=version)break
                    memory.put(s.start,g.key,version,list)
                    // Never replace the cache with only the currently visible six rows.
                    current.update { if(it.start==s.start)it.copy(rows=memory.window(s.start),error=false) else it }
                }catch(e:android.database.SQLException){ current.update { it.copy(error=true) } }
                yield()
            }
        }
    }
    fun vertical(step:Int){
        val s=current.value
        if(s.channels.isEmpty())return
        val i=(s.focus+step).coerceIn(0,s.channels.lastIndex)
        val f=s.first.coerceIn(maxOf(0,i-D.rows+1),i)
        current.value=s.copy(first=f,focus=i)
        if(f!=s.first)refresh()
    }
    fun horizontal(step:Int){
        val s=current.value
        val p=s.selected
        val target=if(step>0)s.list.firstOrNull { it.start>=(p?.end ?: s.cursor+1) }
            else s.list.lastOrNull { it.end<=(p?.start ?: s.cursor) }
        val point=if(step>0)target?.start ?: maxOf(s.cursor+D.interval,p?.end ?: s.cursor)
            else target?.end?.minus(1) ?: minOf(s.cursor-D.interval,(p?.start ?: s.cursor)-1)
        val lower=maxOf(s.now-D.history,minOf(earliest,s.now))
        val upper=maxOf(s.now,limit-1)
        val cursor=point.coerceIn(lower,upper)
        val start=when{
            cursor<s.start -> s.start-D.interval
            cursor>=s.start+D.window -> s.start+D.interval
            else -> s.start
        }.coerceAtLeast(lower/D.interval*D.interval)
        val at=cursor.coerceIn(start,start+D.window-1)
        current.value=s.copy(cursor=at,start=start,rows=if(start==s.start)s.rows else memory.window(start))
        if(start!=s.start)refresh()
    }
    fun home(){
        val s=current.value
        val now=System.currentTimeMillis()
        val start=now/D.interval*D.interval
        current.value=s.copy(start=start,now=now,cursor=now,rows=memory.window(start))
        refresh()
    }
}
