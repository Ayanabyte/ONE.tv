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

internal class CinemaGuideViewModel(private val repo:CatalogRepository):ViewModel(){
    private val current=MutableStateFlow(CinemaState())
    val state=current.asStateFlow()
    private var load:Job?=null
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
                    current.value=previous.copy(now=now,cursor=now,start=start)
                    if(start!=previous.start)refresh()
                }else current.update { it.copy(now=now) }
            }
        }
        viewModelScope.launch {
            GuideRowsCache.revision.collectLatest {
                // A background import may invalidate several times during a single load.
                // Finish displaying the visible rows before re-reading them.
                load?.join()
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
        val index=groups.indexOfFirst { g->g.broadcasts.any { it.editorId()==(edited ?: live)?.editorId() } }
            .takeIf { it>=0 } ?: s.focus.coerceAtMost(maxOf(0,groups.lastIndex))
        val first=(index-3).coerceIn(0,maxOf(0,groups.size-D.rows))
        current.value=s.copy(channels=groups,first=first,focus=index,live=live,revision=s.revision+1,rows=emptyMap())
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
        if(next.visible.map { it.key }!=s.visible.map { it.key }) refresh(reuseVisible=load?.isActive!=true)
    }
    private fun refresh(reuseVisible:Boolean=false){
        load?.cancel()
        val s=current.value
        load=viewModelScope.launch {
            val ordered=s.visible.sortedBy { it!=s.group }
            val result=mutableMapOf<String,List<GridProgramme>>()
            for(g in ordered){
                try {
                    val list=s.rows[g.key]?.takeIf { reuseVisible } ?: repo.readGuide {
                        g.broadcasts.firstNotNullOfOrNull {
                            val (id,ch)=it.guideStation()
                            guideResolver().grid(id,ch,s.start-D.interval,s.start+D.window+D.interval,true)
                                .filter { p->p.end>p.start }.takeIf { it.isNotEmpty() }
                        }.orEmpty()
                    }
                    ensureActive()
                    result[g.key]=list
                    current.update { it.copy(rows=it.rows+ (g.key to list),error=false) }
                }catch(e:android.database.SQLException){ current.update { it.copy(error=true) } }
            }
            current.update { it.copy(rows=result.toMap()) }
        }
    }
    fun vertical(step:Int){
        val s=current.value
        if(s.channels.isEmpty())return
        val i=(s.focus+step).coerceIn(0,s.channels.lastIndex)
        val f=s.first.coerceIn(maxOf(0,i-D.rows+1),i)
        current.value=s.copy(first=f,focus=i)
        if(f!=s.first)refresh(reuseVisible=load?.isActive!=true)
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
        current.value=s.copy(cursor=at,start=start,rows=if(start==s.start)s.rows else emptyMap())
        if(start!=s.start)refresh()
    }
    fun home(){
        val s=current.value
        val now=System.currentTimeMillis()
        current.value=s.copy(start=now/D.interval*D.interval,now=now,cursor=now,rows=emptyMap())
        refresh()
    }
}
