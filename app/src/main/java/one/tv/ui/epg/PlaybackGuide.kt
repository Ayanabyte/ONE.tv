package one.tv

import android.content.Context
import android.view.KeyEvent
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import one.tv.data.cache.ImageStore
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import one.tv.data.logos.*
import one.tv.ui.theme.*
import java.text.DateFormat

internal class PlaybackGuide(
    private val context: Context,
    private val terrestrial: suspend () -> List<Channels.Channel>,
    private val playing: (Broadcast) -> Boolean,
    private val tune: (Broadcast) -> Unit,
    private val dismiss: () -> Unit,
    private val anchor:(Broadcast)->Boolean=playing
) {
    private val preferences = one.tv.system.preferences.OnePreferences.home(context)
    private var savedOpacity = preferences.getString("guideOpacity","63 %")
        ?.substringBefore(' ')?.toIntOrNull()?.coerceIn(25,100) ?: 63
    private var panelOpacity by mutableIntStateOf(savedOpacity)
    private var editingOpacity by mutableStateOf(false)

    private val repository = CatalogRepository(context)
    private val logos = ChannelLogos(context)
    private var groups by mutableStateOf(emptyList<ChannelGroup>())
    private var index by mutableIntStateOf(0)

    private var fullGuide:FullGuide?=null
    private var cinema:CinemaGuide?=null
    private var localChannels=emptyList<Channels.Channel>()
    private var internetChannels=emptyList<one.tv.domain.models.Entry>()
    private val sourcePreferences=one.tv.system.preferences.OnePreferences.sources(context)

    private fun reloadEditedChannels(channel:Broadcast){
        groups=unifyChannels(localChannels,internetChannels,sourcePreferences,includeHidden=fullGuide!=null || cinema!=null)
        fullGuide?.setChannels(groups,channel)
        cinema?.setChannels(groups,channel)
    }

    fun startFullGuide(preview:(android.graphics.Rect?)->Unit) {
        if(preferences.getString("guideDesign","Clásica")==cinemaChoice){
            cinema=CinemaGuide(context,repository,logos,playing,tune,dismiss,preview,::reloadEditedChannels,anchor)
            return
        }
        fullGuide=FullGuide(context,repository,logos,playing,tune,dismiss,preview,::reloadEditedChannels,anchor=anchor)
    }

    private var synopsisScroll:ScrollState?=null
    private var programmeMode by mutableStateOf(false)
    private var cursor by mutableStateOf<Long?>(null)
    private var visibleWindow:Window?=null

    fun startTdtFullGuide(video:android.view.View){
        fullGuide=FullGuide(context,repository,logos,playing,tune,dismiss,{},::reloadEditedChannels,
            TdtGuidePreview(video))
    }

    fun startOpacityEdit() { editingOpacity = true }

    fun view() = ComposeView(context).apply {
        setContent { OneTheme { this@PlaybackGuide.GuidePanel() } }
    }

    fun key(event: KeyEvent): Boolean {
        cinema?.let { return it.key(event) }
        fullGuide?.let { return it.key(event) }
        val code = event.keyCode
        if (code !in setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK)) return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        if (editingOpacity) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> panelOpacity = (panelOpacity - 5).coerceAtLeast(25)
                KeyEvent.KEYCODE_DPAD_RIGHT -> panelOpacity = (panelOpacity + 5).coerceAtMost(100)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP ->
                    if (event.repeatCount == 0) {
                        savedOpacity = panelOpacity
                        preferences.edit().putString("guideOpacity","$savedOpacity %").apply()
                        editingOpacity = false
                    }
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_DOWN ->
                    if (event.repeatCount == 0) {
                        panelOpacity = savedOpacity
                        editingOpacity = false
                    }
            }
            return true
        }
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                if(programmeMode){programmeMode=false;cursor=null}
                else if(event.repeatCount==0) editingOpacity=true
            }
            KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if(programmeMode){
                    val candidate=if(code==KeyEvent.KEYCODE_DPAD_LEFT) visibleWindow?.previous else visibleWindow?.next
                    if(candidate!=null){cursor=candidate.start;visibleWindow=null}
                }else {
                    val next=(index+(if(code==KeyEvent.KEYCODE_DPAD_LEFT)-1 else 1)).coerceIn(0,groups.lastIndex.coerceAtLeast(0))
                    if(next!=index){index=next;cursor=null;visibleWindow=null}
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if(event.repeatCount==0 && !programmeMode) {
                val group = groups.getOrNull(index)
                if(group!=null){
                    dismiss()
                    if(group.broadcasts.none(playing)) tune(group.preferred)
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if(!programmeMode)programmeMode=true
                else synopsisScroll?.dispatchRawDelta(48f)
            }
            KeyEvent.KEYCODE_BACK -> if(event.repeatCount==0){
                if(programmeMode){programmeMode=false;cursor=null}else dismiss()
            }
        }
        return true
    }

    private data class Show(val title:String,val description:String,val start:Long,val end:Long,val programme:GridProgramme,val levels:List<Advisory> = emptyList())
    private data class Window(val previous:Show?,val current:Show?,val next:Show?)


    private suspend fun schedule(group:ChannelGroup,now:Long):Window? {
        val start=now/1800000L*1800000L
        val programmes=repository.guideRow(group,start-6*3600000L,start+8*3600000L).sortedBy { it.start }
        fun GridProgramme.show()=Show(title,description,start,end,this)
        val current=programmes.firstOrNull { now in it.start until it.end } ?: return Window(
            programmes.lastOrNull { it.end<=now }?.show(),null,programmes.firstOrNull { it.start>=now }?.show())
        return Window(programmes.lastOrNull { it.end<=current.start }?.show(),current.show(),
            programmes.firstOrNull { it.start>=current.end }?.show())
    }

    @Composable fun GuidePanel(){
        LaunchedEffect(this){
            val online = try { repository.entries(one.tv.domain.models.SourceKind.TV) }
                catch(_:android.database.SQLException){ emptyList() }
            val local = terrestrial()
            localChannels=local
            internetChannels=online
            val result = withContext(Dispatchers.Default){ unifyChannels(local,online,sourcePreferences,includeHidden=fullGuide!=null || cinema!=null) }
            index = result.indexOfFirst { it.broadcasts.any(anchor) }.coerceAtLeast(0)
            groups = result
            fullGuide?.setChannels(result)
            cinema?.setChannels(result)
        }
        NativeProviderGuide.Watch(context,groups.flatMap { it.broadcasts }.filterIsInstance<Broadcast.Terrestrial>().map { it.channel })
        cinema?.let { it.Screen();return }
        fullGuide?.let {
            CinemaResources(scoreOnly=true) { it.Screen() }
            return
        }
        val group = groups.getOrNull(index)
        NativeProviderGuide.Watch(context,group?.broadcasts.orEmpty().filterIsInstance<Broadcast.Terrestrial>().map { it.channel })
        val channel = group?.broadcasts?.firstOrNull(playing) ?: group?.preferred
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        val schedules=remember { mutableStateMapOf<String,Pair<Long,Window?>>() }
        val liveSchedule=group?.let { schedules[it.key]?.second }
        val selectedCursor=cursor
        val browsed by key(group?.key,selectedCursor){produceState<Window?>(null){
            try { if(group!=null && selectedCursor!=null)value=schedule(group,selectedCursor) }
            catch(_:android.database.SQLException){} catch(_:SecurityException){} catch(_:IllegalArgumentException){}
        }}
        val schedule=if(selectedCursor==null)liveSchedule else browsed
        SideEffect { visibleWindow=schedule }
        val revision by GuideRowsCache.revision.collectAsState()
        LaunchedEffect(groups,index,revision){
            if (groups.isEmpty()) return@LaunchedEffect
            val nearby=listOf(0,1,-1,2,-2,3,-3).mapNotNull { offset ->
                groups.getOrNull(index+offset)
            }
            var refresh=true
            while(isActive){
                now=System.currentTimeMillis()
                for(item in nearby){
                    val previous=schedules[item.key]
                    if(!refresh && previous!=null && now-previous.first<30000)continue
                    try { schedules[item.key]=now to schedule(item,now) }
                    catch(_:SecurityException){ }
                    catch(_:android.database.SQLException){ }
                    catch(_:IllegalArgumentException){ }
                }
                while(schedules.size>64){
                    val oldest=schedules.entries.filter { nearby.none { group -> group.key==it.key } }.minByOrNull { it.value.first } ?: break
                    schedules.remove(oldest.key)
                }
                refresh=false
                delay(15000)
            }
        }
        val current=schedule?.current
        val enriched by key(group,current?.programme){
            produceState<Show?>(current){
                if(current!=null){
                    delay(350)
                    val canDescribe=Tmdb.allowsGuideField(context,group,1)
                    val local=Ratings.resolve(context,current.programme,null,null)
                    value=current.copy(levels=local.levels,programme=current.programme.copy(age=current.programme.age.ifBlank { local.age }))
                    val tvdbTask=async { TvdbArtwork.lookupMetadata(context,current.programme) }
                    val info=if(TmdbSettings(context).enabled)Tmdb.lookup(context,current.programme) else null
                    val extra=if(TraktSettings(context).enabled)Trakt.lookup(context,current.programme,info) else null
                    val matched=Ratings.resolve(context,current.programme,info,extra)
                    val match=if(matched.levels.isNotEmpty() || local.id.isBlank())matched else local
                    val early=MetadataPriority.enrich(context,current.programme,info,extra,canDescribe,local=match)
                    value=current.copy(description=early.description,programme=early,levels=match.levels)
                    val tvdb=tvdbTask.await()
                    val finalMatch=if(tvdb?.imdbId.isNullOrBlank())match else Ratings.resolve(context,current.programme,info,extra,tvdb).let { if(it.levels.isEmpty() && match.levels.isNotEmpty())match else it }
                    val p=MetadataPriority.enrich(context,current.programme,info,extra,canDescribe,tvdb,finalMatch)
                    value=current.copy(title=listOf(p.title,p.subtitle).filter(String::isNotBlank).distinct().joinToString(" · "),description=p.description,programme=p,levels=finalMatch.levels)
                }
            }
        }
        val picture by key(group,current?.programme){
            produceState<android.graphics.Bitmap?>(null){
                if(group!=null && current!=null) value=DashboardArtwork.load(context,repository,group,current.programme,false,detail=true)
            }
        }
        val synopsis=key(channel,schedule?.current?.start){ rememberScrollState() }
        DisposableEffect(synopsis){
            synopsisScroll=synopsis
            onDispose { if(synopsisScroll===synopsis)synopsisScroll=null }
        }
        BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.BottomCenter){
            val panelHeight=maxHeight*0.31f
            val stripHeight=44.dp
            Column(Modifier.fillMaxWidth()){
                Row(Modifier.fillMaxWidth().background(Color.Black).height(stripHeight).padding(horizontal=34.dp,vertical=4.dp),
                    horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    for(i in maxOf(0,index-2)..minOf(groups.lastIndex,index+2)){
                        val item=groups[i].preferred
                        val focusBorder = if(i==index) Modifier.border(1.dp,if(programmeMode)Muted else Accent) else Modifier
                        key(groups[i].key){ Box(Modifier.weight(1f).fillMaxHeight().then(focusBorder),
                            contentAlignment=Alignment.Center){
                            when(item){
                                is Broadcast.Terrestrial -> ChannelBadge(logos,item.channel,guide=true)
                                is Broadcast.Internet -> {
                                    val entry=item.entry
                                    ChannelBadge(logos,LogoKey(Medium.IPTV,entry.source,entry.channel.id),entry.channel,guide=true)
                                }
                            }
                        } }
                    }
                }
                if(editingOpacity){
                    Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha=panelOpacity/100f))
                        .padding(horizontal=34.dp,vertical=8.dp),
                        verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Label("Opacidad $panelOpacity %   ·   ← → Ajustar   ·   OK Guardar   ·   Atrás Cancelar",14,Paper,true)
                        Box(Modifier.width(220.dp).height(3.dp).background(Color.DarkGray)){
                            Box(Modifier.fillMaxWidth((panelOpacity-25)/75f).height(3.dp).background(Accent))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().height((panelHeight-stripHeight).coerceAtLeast(0.dp)).background(Color.Black.copy(alpha=panelOpacity/100f))
                    .padding(horizontal=34.dp,vertical=5.dp),horizontalArrangement=Arrangement.spacedBy(16.dp)){
                    Programme("Anterior",schedule?.previous,Modifier.weight(1f))
                    Column(Modifier.weight(2f).then(if(programmeMode)Modifier.border(1.dp,Accent).padding(5.dp) else Modifier)){
                        val selected=enriched ?: schedule?.current
                        val status=when { selected==null->"Programación";now<selected.start->"Próximo";now>=selected.end->"Emitido";else->"Ahora" }
                        Programme(status,selected,Modifier.fillMaxWidth())
                        enriched?.let { show ->
                            val progress=((now-show.start).toFloat()/(show.end-show.start).coerceAtLeast(1L)).coerceIn(0f,1f)
                            if(now in show.start until show.end)Box(Modifier.padding(top=6.dp).fillMaxWidth().height(3.dp).background(Color.DarkGray)){
                                Box(Modifier.fillMaxWidth(progress).height(3.dp).background(Accent))
                            }
                            val badges=Ratings.combine(show.programme.descriptors,show.levels,false)
                            if(badges.isNotEmpty())Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                badges.take(5).forEach { RatingCard(it,false) }
                            }
                            Row(Modifier.weight(1f,false).padding(top=5.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                picture?.let { Image(it.asImageBitmap(),null,Modifier.width(80.dp).fillMaxHeight(),contentScale=ContentScale.Fit) }
                                if(show.description.isNotBlank())Column(Modifier.weight(1f).verticalScroll(synopsis)){
                                    Label(show.description,14,Paper,false,Int.MAX_VALUE)
                                    if(show.programme.metadataTvdb)Image(androidx.compose.ui.res.painterResource(R.drawable.tvdb_brand_dark),
                                        "TheTVDB.com",Modifier.size(46.dp,20.dp),contentScale=ContentScale.Fit)
                                }
                            }
                        }
                    }
                    Programme("Siguiente",schedule?.next,Modifier.weight(1f))
                }
                Box(Modifier.fillMaxWidth().background(Color.Black).padding(horizontal=34.dp,vertical=3.dp)){
                    Label(if(programmeMode)"← → Programas · ↑ Canales · ↓ Leer sinopsis · Atrás Volver" else "← → Canales · ↓ Programas · OK Ver canal · ↑ Opacidad",12,Muted)
                }
            }
        }
    }

    @Composable private fun Programme(label:String,show:Show?,modifier:Modifier){
        Column(modifier){
            Label(label,13,Muted)
            Label(show?.title ?: "Sin programación disponible",15,Paper,true,2)
            if(show!=null){
                val time=remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
                Label("${time.format(java.util.Date(show.start))} – ${time.format(java.util.Date(show.end))}",13,Muted)
            }
        }
    }

    companion object {
        @JvmStatic fun previewIptv(host:MainActivity) {
            host.lifecycleScope.launch {
                val entry=try {
                    CatalogRepository(host).entries(one.tv.domain.models.SourceKind.TV).firstOrNull()
                } catch(_:android.database.SQLException){ null }
                if(entry!=null) StreamActivity.openChannel(host,entry,editOpacity=true)
                else Toast.makeText(host,"Añade un canal para ajustar la opacidad en directo",Toast.LENGTH_SHORT).show()
            }
        }

        @JvmStatic @JvmOverloads fun forTdt(host:MainActivity,channels:List<Channels.Channel>,index:Int,anchorIndex:Int=index):PlaybackGuide =
            PlaybackGuide(host,{channels},{ it is Broadcast.Terrestrial && it.index==index },
                { when(it){
                    is Broadcast.Terrestrial -> host.dashboardTune(it.index)
                    is Broadcast.Internet -> StreamActivity.openChannel(host,it.entry)
                } },host::closePlaybackGuide,{ it is Broadcast.Terrestrial && it.index==anchorIndex })
    }
}
