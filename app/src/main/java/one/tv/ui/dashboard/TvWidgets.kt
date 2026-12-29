package one.tv

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import one.tv.data.cache.ImageStore
import one.tv.data.logos.*
import one.tv.domain.models.SourceKind
import one.tv.domain.models.Station
import one.tv.system.preferences.OnePreferences
import one.tv.ui.components.Sheet
import one.tv.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal val TvGold=Color(0xFFFFCF00)
private val tile=Color(0xFF171A21)
private val outline=Color(0xFF373B46)
private const val HOUR=3600000L
/** No dashboard work while the full guide covers it. */
internal object DashboardWorkGate {
    var guideOpen by mutableStateOf(false)
        private set
    @JvmStatic fun setGuideVisible(open:Boolean){guideOpen=open}
}
private val dashboardLogoSlot=Semaphore(1)

internal data class DashboardShow(val group:ChannelGroup,val show:GridProgramme)

internal object DashboardProgrammes {
    fun current(row:List<GridProgramme>,now:Long)=row.firstOrNull { now in it.start until it.end }
    fun next(row:List<GridProgramme>,now:Long)=row.firstOrNull { it.start>=now }
    fun progress(p:GridProgramme,now:Long)=((now-p.start).toFloat()/(p.end-p.start).coerceAtLeast(1)).coerceIn(0f,1f)
    fun scanGroups(priority:List<ChannelGroup>,guideOrder:List<ChannelGroup>,broad:Boolean):List<ChannelGroup> =
        (priority.take(1)+guideOrder.take(8)+priority).distinctBy { it.key }.take(if(broad)16 else 8)
    fun usesPoster(widget:TvWidget)=widget==TvWidget.MOVIES || widget==TvWidget.SERIES
    fun otherChannels(groups:List<ChannelGroup>,current:Map<String,DashboardShow>,main:String):List<DashboardShow> =
        groups.asSequence().filter { it.key!=main }.mapNotNull { current[it.key] }
            .filter { it.show.title.isNotBlank() }.take(4).toList()
    fun sameProgramme(a:GridProgramme,b:GridProgramme)=a.start==b.start &&
        a.title.trim().equals(b.title.trim(),ignoreCase=true)
    fun genre(p:GridProgramme,vararg terms:String):Boolean {
        val normalized=Tmdb.normalize(p.genre)
        return terms.any { term -> term in normalized }
    }
}

private fun clock(ms:Long)=SimpleDateFormat("HH:mm",Locale.getDefault()).format(Date(ms))
private fun times(p:GridProgramme)=clock(p.start)+" – "+clock(p.end)
private fun tonight(now:Long)=Calendar.getInstance().run {
    timeInMillis=now;set(Calendar.HOUR_OF_DAY,20);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0);timeInMillis
}
private fun tomorrow(now:Long)=Calendar.getInstance().run {
    timeInMillis=now;add(Calendar.DAY_OF_YEAR,1);set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0);timeInMillis
}

/** All entries are read from the same unified TV/EPG repository, never tuned to obtain data. */
internal class TvWidgets(
    private val host:MainActivity,private val prefs:SharedPreferences,private val channels:List<Channels.Channel>,
    private val last:Int?,private val empty:String,private val loading:Boolean,private val settingsFocus:Boolean,
    private val accent:Color=TvGold
){
    private val repo=CatalogRepository(host)
    private val logos=ChannelLogos(host)
    private val sources=OnePreferences.sources(host)
    private fun tune(group:ChannelGroup){
        when(val broadcast=group.preferred){
            is Broadcast.Terrestrial->host.dashboardTune(broadcast.index)
            is Broadcast.Internet->StreamActivity.openChannel(host,broadcast.entry)
        }
    }

    @Composable fun Screen(focus:FocusRequester){
        var resumed by remember { mutableStateOf(host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
        DisposableEffect(host){
            val observer=LifecycleEventObserver { _,_-> resumed=host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
            host.lifecycle.addObserver(observer)
            onDispose { host.lifecycle.removeObserver(observer) }
        }
        // Leaving TV disposes all producer effects, including queued artwork requests.
        if(!resumed || DashboardWorkGate.guideOpen)return
        val widgets=remember { TvWidgetSettings.order(prefs).filter { TvWidgetSettings.enabled(prefs,it) } }
        var groups by remember { mutableStateOf<List<ChannelGroup>?>(null) }
        var sourceFailed by remember { mutableStateOf(false) }
        var historyRevision by remember { mutableIntStateOf(0) }
        var guideSettingsRevision by remember { mutableIntStateOf(0) }
        var allChannels by remember { mutableStateOf(false) }
        DisposableEffect(Unit){
            val historyPrefs=host.getSharedPreferences("tv_history",Context.MODE_PRIVATE)
            val h=SharedPreferences.OnSharedPreferenceChangeListener { _,_-> historyRevision++ }
            val s=SharedPreferences.OnSharedPreferenceChangeListener { _,key->
                if(key==null || key.startsWith("editor."))guideSettingsRevision++
            }
            historyPrefs.registerOnSharedPreferenceChangeListener(h)
            sources.registerOnSharedPreferenceChangeListener(s)
            onDispose {
                historyPrefs.unregisterOnSharedPreferenceChangeListener(h)
                sources.unregisterOnSharedPreferenceChangeListener(s)
            }
        }
        LaunchedEffect(channels,guideSettingsRevision){
            val online=try { repo.entries(SourceKind.TV) }
                catch(_:android.database.SQLException){sourceFailed=true;emptyList()}
            groups=withContext(Dispatchers.Default){ unifyChannels(channels,online,sources) }
        }
        val visible=groups.orEmpty()
        if(visible.isEmpty()){
            Column(Modifier.fillMaxSize().padding(top=32.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                Label(if(groups==null || loading)"Cargando canales…" else if(sourceFailed)"No se pudieron leer las listas IPTV" else empty,18,Muted,false,3)
                if(groups!=null && !loading){
                    WidgetTarget(Modifier.width(220.dp).height(48.dp).focusRequester(focus),{host.dashboardReload()}){
                        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Label("Actualizar canales",16,Paper,true)}
                    }
                    LaunchedEffect(Unit){if(!settingsFocus)focus.requestFocus()}
                }
            }
            return
        }
        if(prefs.getString("tv.layout","Widgets ligeros")=="Lista de canales"){
            LightweightChannels(visible,focus)
            return
        }
        val recentIds=remember(historyRevision){TvHistory.recent(host)}
        val recent=remember(visible,recentIds){
            val byId=visible.flatMap { g->g.broadcasts.map { it.editorId() to g } }.toMap()
            recentIds.mapNotNull { byId[it] }.distinctBy { it.key }
        }
        val main=recent.firstOrNull() ?: visible.firstOrNull { g->g.broadcasts.any { it is Broadcast.Terrestrial && it.index==last } } ?: visible.first()
        val favourites=remember(visible,guideSettingsRevision){
            val keys=GuideChannelSettings.favourites(sources)
            visible.filter { it.key in keys }
        }
        val prioritized=remember(visible,recent,favourites,main){(listOf(main)+recent+favourites+visible).distinctBy { it.key }}
        // Native DVB refresh belongs to the guide/player, not the dashboard.
        // Consume imported rows without observing per-channel guide invalidations.
        var data by remember { mutableStateOf<Map<String,List<GridProgramme>>>(emptyMap()) }
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit){while(isActive){now=System.currentTimeMillis();delay(30000)}}
        val timeBucket=now/(30*60000L)
        val broad=widgets.any { it in listOf(TvWidget.HIGHLIGHTS,TvWidget.MOVIES,TvWidget.SERIES,TvWidget.TONIGHT,TvWidget.SPORTS,TvWidget.NEXT,TvWidget.NOW) }
        val day=widgets.any { it==TvWidget.MOVIES || it==TvWidget.SERIES || it==TvWidget.TONIGHT }
        val candidates=remember(prioritized,visible,broad){DashboardProgrammes.scanGroups(prioritized,visible,broad)}
        val needsGuide=broad || TvWidget.LIVE in widgets
        LaunchedEffect(candidates,day,needsGuide){
            if(!needsGuide)return@LaunchedEffect
            delay(300)
            while(isActive){
                val from=System.currentTimeMillis()/(30*60000L)*30*60000L
                val until=if(day)tomorrow(from)+2*HOUR else from+4*HOUR
                val snapshot=linkedMapOf<String,List<GridProgramme>>()
                for((index,group) in candidates.withIndex()){
                    ensureActive()
                    val row=try { repo.guideRow(group,from,until,true).take(48) }
                    catch(_:android.database.SQLException){emptyList()}
                    catch(_:SecurityException){emptyList()}
                    catch(_:IllegalArgumentException){emptyList()}
                    snapshot[group.key]=row
                    // Publish the hero early, then one atomic snapshot for all other widgets.
                    if(index==0)data=data+snapshot
                    delay(150)
                }
                data=snapshot.toMap()
                delay(90000)
            }
        }
        val current=DashboardProgrammes.current(data[main.key].orEmpty(),now)
        val next=DashboardProgrammes.next(data[main.key].orEmpty(),now)
        val nowItems=remember(data,now,candidates){candidates.mapNotNull { g->DashboardProgrammes.current(data[g.key].orEmpty(),now)?.let { DashboardShow(g,it) } }}
        val otherNow=remember(nowItems,visible,main){DashboardProgrammes.otherChannels(visible,nowItems.associateBy { it.group.key },main.key)}
        val nextItems=remember(data,now,candidates){candidates.mapNotNull { g->DashboardProgrammes.next(data[g.key].orEmpty(),now)?.let { DashboardShow(g,it) } }.sortedBy { it.show.start }}
        val future=remember(data,now,candidates,day){if(day)candidates.flatMap { g->data[g.key].orEmpty().filter { it.end>now }.map { DashboardShow(g,it) } } else emptyList()}
        val highlights=remember(nowItems,nextItems){(nowItems+nextItems).distinctBy { Tmdb.normalize(it.show.title) }
            .sortedWith(compareByDescending<DashboardShow>{it.show.image.isNotBlank()}
                .thenByDescending { DashboardProgrammes.genre(it.show,"cine","pelicula","serie","entretenimiento","deporte") })
            .take(12)}
        val resumes=remember(historyRevision){TvHistory.local(host)}
        val reminders=remember(historyRevision,timeBucket){TvHistory.reminders(host,now)}
        if(allChannels)AllChannels(visible){allChannels=false}
        val ordered=if(widgets.isEmpty())listOf(TvWidget.RECENT) else widgets
        // Pair the two bottom widgets by default, keeping arbitrary user reordering intact.
        val paired=ordered.zipWithNext().any { it.first==TvWidget.CONTINUE && it.second==TvWidget.HIGHLIGHTS }
        val initialRecent=ordered.firstOrNull()==TvWidget.LIVE && ordered.getOrNull(1)==TvWidget.RECENT
        val firstWidget=if(initialRecent)TvWidget.RECENT else ordered.first()
        LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(top=2.dp,bottom=18.dp)){
            for(widget in ordered){
                if(paired && widget==TvWidget.HIGHLIGHTS)continue
                item(key=widget.name){
                    val f=if(widget==firstWidget)focus else null
                    when(widget){
                        TvWidget.LIVE -> Live(main,current,next,otherNow,now,f)
                        TvWidget.RECENT -> ChannelRow(if(recent.isEmpty())"Canales" else widget.title,
                            widget,if(recent.isEmpty())visible.take(7) else recent.take(7),f,{allChannels=true})
                        TvWidget.FAVOURITES -> ChannelRow(widget.title,widget,favourites,f,{allChannels=true})
                        TvWidget.CONTINUE -> if(paired){
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                Box(Modifier.weight(1.25f)){ResumeRow(resumes,f)}
                                Box(Modifier.weight(1f)){ProgrammeRow(TvWidget.HIGHLIGHTS,highlights,now,null,compact=true)}
                            }
                        }else ResumeRow(resumes,f)
                        TvWidget.HIGHLIGHTS -> ProgrammeRow(widget,highlights,now,f)
                        TvWidget.NOW -> ProgrammeRow(widget,nowItems,now,f)
                        TvWidget.NEXT -> ProgrammeRow(widget,nextItems,now,f)
                        TvWidget.MOVIES -> ProgrammeRow(widget,future.filter { it.show.start<tomorrow(now) && DashboardProgrammes.genre(it.show,"cine","pelicula","movie","film") }.sortedBy { it.show.start },now,f)
                        TvWidget.SERIES -> ProgrammeRow(widget,future.filter { it.show.start<tomorrow(now) && (it.show.episode.isNotBlank() || DashboardProgrammes.genre(it.show,"serie","series")) }.sortedBy { it.show.start },now,f)
                        TvWidget.SPORTS -> ProgrammeRow(widget,nowItems.filter { DashboardProgrammes.genre(it.show,"deporte","sport","futbol","baloncesto","tenis") },now,f)
                        TvWidget.TONIGHT -> ProgrammeRow(widget,future.filter { it.show.end>tonight(now) && it.show.start<tomorrow(now)+2*HOUR }.sortedBy { it.show.start },now,f)
                        TvWidget.REMINDERS -> ReminderRow(reminders,f)
                    }
                }
            }
        }
        LaunchedEffect(firstWidget){
            if(!settingsFocus){withFrameNanos {};runCatching { focus.requestFocus() }}
        }
    }

    @Composable private fun WidgetTarget(mod:Modifier,action:()->Unit,content:@Composable BoxScope.()->Unit){
        var focused by remember { mutableStateOf(false) }
        val shape=RoundedCornerShape(10.dp)
        Box(mod.onFocusChanged { focused=it.isFocused }.clip(shape).background(tile)
            .border(if(focused)2.dp else 1.dp,if(focused)accent else outline,shape)
            .clickable(role=Role.Button,onClick=action),content=content)
    }

    @Composable private fun Logo(group:ChannelGroup){
        CompactLogo(group)
    }

    @Composable private fun Progress(value:Float,modifier:Modifier=Modifier){
        Box(modifier.height(5.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF5C626C))){
            Box(Modifier.fillMaxWidth(value.coerceIn(0f,1f)).fillMaxHeight().background(accent,RoundedCornerShape(8.dp)))
        }
    }

    @Composable private fun Artwork(
        group:ChannelGroup,show:GridProgramme?,modifier:Modifier,
        landscape:Boolean=true,allowAlternate:Boolean=landscape
    ){
        val bitmap by key(group.key,show,landscape,allowAlternate){
            produceState<Bitmap?>(null){
                if(show==null || !prefs.getBoolean("tv.widget.images",true) || !sources.getBoolean("images",true) || !sources.getBoolean("epg",true))return@produceState
                value=DashboardArtwork.load(host,repo,group,show,landscape,allowAlternate)
            }
        }
        Box(modifier.background(tile),contentAlignment=Alignment.Center){
            val image=bitmap
            if(image!=null){
                // An alternative portrait remains fully visible instead of stretching it across a horizontal card.
                val matches=ImageStore.matchesArtworkFormat(image.width,image.height,landscape)
                Image(image.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=if(matches)ContentScale.Crop else ContentScale.Fit)
            }
        }
    }

    /** Fixed size logo with a stable channel identity. Only used for channel labels, never programme artwork. */
    @Composable private fun CompactLogo(group:ChannelGroup){
        val (key,station)=when(val b=group.preferred){
            is Broadcast.Terrestrial->LogoKey(Medium.TDT,b.channel.input,b.channel.id.toString()) to Station("",b.channel.name)
            is Broadcast.Internet->LogoKey(Medium.IPTV,b.entry.source,b.entry.channel.id) to b.entry.channel
        }
        val bitmap by androidx.compose.runtime.key(key,station){
            produceState<Bitmap?>(null){
                if(prefs.getBoolean("tv.widget.images",true)){
                    value=dashboardLogoSlot.withPermit {
                        withTimeoutOrNull(8000){ logos.load(key,station,darkBackground=true) }
                    }
                }
            }
        }
        Box(Modifier.size(44.dp,27.dp),contentAlignment=Alignment.Center){
            bitmap?.let { Image(it.asImageBitmap(),group.name,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
                ?: Label(group.name.take(4),11,Muted,true)
        }
    }

    @Composable private fun Live(group:ChannelGroup,show:GridProgramme?,next:GridProgramme?,others:List<DashboardShow>,now:Long,focus:FocusRequester?){
        val h=TvWidgetSettings.height(prefs,TvWidget.LIVE,158,192,232)
        Row(Modifier.fillMaxWidth().height(h.dp).clip(RoundedCornerShape(13.dp)).background(tile).border(1.dp,outline,RoundedCornerShape(13.dp)),
            horizontalArrangement=Arrangement.spacedBy(9.dp)){
            WidgetTarget(Modifier.weight(1.8f).fillMaxHeight().then(if(focus!=null)Modifier.focusRequester(focus) else Modifier),{tune(group)}){
                Artwork(group,show,Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha=.45f),Color.Transparent,Color.Black.copy(alpha=.94f)))))
                Column(Modifier.fillMaxSize().padding(11.dp),verticalArrangement=Arrangement.SpaceBetween){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Logo(group)
                        Box(Modifier.weight(1f)){Label(group.name,15,Paper,true)}
                        Box(Modifier.background(Color(0xFFE30613),RoundedCornerShape(5.dp)).padding(7.dp,3.dp)){Label("● DIRECTO",11,Paper,true)}
                    }
                    Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Label(show?.title ?: "Ver canal",23,Paper,true,2)
                        if(show!=null){
                            Label(times(show),14,Muted,true)
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                                Progress(DashboardProgrammes.progress(show,now),Modifier.weight(1f))
                                Label("${((show.end-now+59999)/60000).coerceAtLeast(0)} min",13,Paper)
                            }
                        }else Label("Sin programación disponible",13,Muted)
                    }
                }
            }
            Column(Modifier.weight(.73f).fillMaxHeight().padding(top=9.dp,bottom=9.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                Label("Siguiente",16,Paper,true)
                if(next!=null)WidgetTarget(Modifier.fillMaxWidth().weight(1f),{showDetails(group,next,now)}){
                    Column(Modifier.fillMaxSize()){
                        Artwork(group,next,Modifier.fillMaxWidth().weight(1f))
                        Column(Modifier.padding(6.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                            Label(next.title,15,Paper,true,2)
                            Label(times(next),12,Muted)
                        }
                    }
                }else Label("Sin programación disponible",12,Muted,false,3)
            }
            Column(Modifier.weight(1.05f).fillMaxHeight().padding(top=9.dp,end=8.dp,bottom=6.dp),
                verticalArrangement=Arrangement.spacedBy(3.dp)){
                Label("Ahora en otros canales",16,Paper,true)
                if(others.isEmpty())Label("Sin programación disponible",12,Muted,false,3)
                // One aligned row per channel in the unified guide's order; no logo-only cards.
                val rowCount=if(h<=158)3 else 4
                val lineHeight=((h-50)/rowCount).coerceAtLeast(27)
                others.take(rowCount).forEach { entry->
                    key(entry.group.key){
                        WidgetTarget(Modifier.fillMaxWidth().height(lineHeight.dp),{tune(entry.group)}){
                            Row(Modifier.fillMaxSize().padding(horizontal=5.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                CompactLogo(entry.group)
                                Column(Modifier.weight(1f),verticalArrangement=Arrangement.Center){
                                    Label(entry.show.title,13,Paper,true,1)
                                    Label(entry.group.name+" · "+clock(entry.show.start),10,Muted,lines=1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable private fun ChannelRow(title:String,widget:TvWidget,items:List<ChannelGroup>,focus:FocusRequester?,all:()->Unit){
        val height=TvWidgetSettings.height(prefs,widget,48,62,82)
        Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
            Label(title,16,Paper,true)
            LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(bottom=2.dp)){
                itemsIndexed(items,key={_,g->g.key}){ i,g->
                    WidgetTarget(Modifier.width(106.dp).height(height.dp).then(if(i==0 && focus!=null)Modifier.focusRequester(focus) else Modifier),{tune(g)}){
                        Column(Modifier.fillMaxSize().padding(4.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                            Logo(g)
                            Label(g.name,12,Paper,true)
                        }
                    }
                }
                item {
                    WidgetTarget(Modifier.width(106.dp).height(height.dp).then(if(items.isEmpty() && focus!=null)Modifier.focusRequester(focus) else Modifier),all){
                        Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                            Label("▦",20,Paper,true);Label("+ Ver todos",12,Paper,true)
                        }
                    }
                }
            }
        }
    }

    private fun showDetails(group:ChannelGroup,show:GridProgramme,now:Long){
        if(now in show.start until show.end){tune(group);return}
        host.lifecycleScope.launch { cinemaAction(host,repo,group,show,show){} }
    }

    @Composable private fun ProgrammeRow(widget:TvWidget,items:List<DashboardShow>,now:Long,focus:FocusRequester?,compact:Boolean=false){
        val portrait=DashboardProgrammes.usesPoster(widget)
        val width=if(portrait)TvWidgetSettings.height(prefs,widget,86,106,132)
            else if(compact)TvWidgetSettings.height(prefs,widget,109,128,154)
            else TvWidgetSettings.height(prefs,widget,130,162,200)
        // Posters are 2:3; programme fanart is 16:9. The caption has its own area below the artwork.
        val imageHeight=if(portrait)(width*1.5f).toInt() else (width*9f/16f).toInt()
        val captionHeight=if(portrait)57 else 42
        val height=imageHeight+captionHeight
        Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
            Label(widget.title,16,Paper,true)
            LazyRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(bottom=2.dp)){
                itemsIndexed(items.distinctBy { it.group.key to it.show.start }.take(30),key={_,it->it.group.key+"/"+it.show.start}){ i,entry->
                    WidgetTarget(Modifier.width(width.dp).height(height.dp)
                        .then(if(i==0 && focus!=null)Modifier.focusRequester(focus) else Modifier),{showDetails(entry.group,entry.show,now)}){
                        Column(Modifier.fillMaxSize()){
                            Artwork(entry.group,entry.show,Modifier.fillMaxWidth().height(imageHeight.dp),
                                landscape=!portrait,allowAlternate=!portrait)
                            Column(Modifier.fillMaxWidth().height(captionHeight.dp).background(tile).padding(horizontal=7.dp,vertical=3.dp),
                                verticalArrangement=Arrangement.Center){
                                Label(entry.show.title,13,Paper,true,if(portrait)2 else 1)
                                Label(entry.group.name+" · "+clock(entry.show.start),10,Muted,lines=1)
                            }
                        }
                    }
                }
                if(items.isEmpty())item { EmptyWidget("Sin programación disponible",height,focus) }
            }
        }
    }

    @Composable private fun EmptyWidget(message:String,height:Int,focus:FocusRequester?){
        Box(Modifier.height(height.dp).width(190.dp).clip(RoundedCornerShape(10.dp)).background(tile)
            .then(if(focus!=null)Modifier.focusRequester(focus).focusable() else Modifier).padding(10.dp),contentAlignment=Alignment.Center){
            Label(message,13,Muted,false,2)
        }
    }

    @Composable private fun ResumeRow(items:List<LocalResume>,focus:FocusRequester?){
        val height=TvWidgetSettings.height(prefs,TvWidget.CONTINUE,78,101,132)
        Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
            Label(TvWidget.CONTINUE.title,16,Paper,true)
            LazyRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp),contentPadding=PaddingValues(bottom=2.dp)){
                itemsIndexed(items.take(24),key={_,it->it.uri}){ i,item->
                    WidgetTarget(Modifier.width(155.dp).height(height.dp).then(if(i==0 && focus!=null)Modifier.focusRequester(focus) else Modifier),
                        {StreamActivity.resumeLocal(host,item)}){
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.95f)))))
                        Column(Modifier.fillMaxSize().padding(8.dp),verticalArrangement=Arrangement.SpaceBetween){
                            Label("▶",19,accent,true)
                            Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Label(item.title,13,Paper,true,2)
                                Progress(item.position.toFloat()/item.duration.coerceAtLeast(1),Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                item {
                    WidgetTarget(Modifier.width(155.dp).height(height.dp).then(if(items.isEmpty() && focus!=null)Modifier.focusRequester(focus) else Modifier),
                        {StreamActivity.open(host,"Películas")}){
                        Column(Modifier.fillMaxSize().padding(10.dp),verticalArrangement=Arrangement.Center){
                            Label("▶",22,accent,true)
                            Label(if(items.isEmpty())"Abrir vídeo local" else "Añadir vídeo",14,Paper,true)
                            if(items.isEmpty())Label("Todavía no hay vídeos pendientes",11,Muted,false,2)
                        }
                    }
                }
            }
        }
    }

    @Composable private fun ReminderRow(items:List<TvReminder>,focus:FocusRequester?){
        val height=TvWidgetSettings.height(prefs,TvWidget.REMINDERS,55,72,95)
        Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
            Label(TvWidget.REMINDERS.title,16,Paper,true)
            LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                itemsIndexed(items,key={_,it->it.group+"/"+it.start}){ i,item->
                    WidgetTarget(Modifier.width(200.dp).height(height.dp).then(if(i==0 && focus!=null)Modifier.focusRequester(focus) else Modifier),
                        { android.app.AlertDialog.Builder(host).setTitle(item.title).setMessage(item.station+" · "+clock(item.start)).setPositiveButton("Cerrar",null).show() }){
                        Column(Modifier.fillMaxSize().padding(8.dp),verticalArrangement=Arrangement.Center){
                            Label(item.title,14,Paper,true,2);Label(item.station+" · "+clock(item.start),12,Muted)
                        }
                    }
                }
                if(items.isEmpty())item { EmptyWidget("No tienes recordatorios",height,focus) }
            }
        }
    }

    @Composable private fun LightweightChannels(groups:List<ChannelGroup>,focus:FocusRequester){
        LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(5.dp)){
            itemsIndexed(groups,key={_,g->g.key}){ i,g->
                WidgetTarget(Modifier.fillMaxWidth().height(47.dp).then(if(i==0)Modifier.focusRequester(focus) else Modifier),{tune(g)}){
                    Row(Modifier.fillMaxSize().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
                        val b=g.preferred
                        Box(Modifier.width(60.dp)){Label(if(b is Broadcast.Terrestrial)b.channel.number else "IPTV",14,Muted)}
                        Label(g.name,17,Paper,true)
                    }
                }
            }
        }
        LaunchedEffect(Unit){if(!settingsFocus){withFrameNanos {};runCatching { focus.requestFocus() }}}
    }

    @Composable private fun AllChannels(groups:List<ChannelGroup>,close:()->Unit){
        val first=remember { FocusRequester() }
        Sheet("Todos los canales",close){
            LazyColumn(Modifier.fillMaxWidth().heightIn(max=340.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                itemsIndexed(groups,key={_,g->g.key}){ i,g->
                    WidgetTarget(Modifier.fillMaxWidth().height(47.dp).then(if(i==0)Modifier.focusRequester(first) else Modifier),{close();tune(g)}){
                        Row(Modifier.fillMaxSize().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                            val b=g.preferred
                            Box(Modifier.width(54.dp)){Label(if(b is Broadcast.Terrestrial)b.channel.number else "IPTV",13,Muted)}
                            Logo(g);Box(Modifier.weight(1f)){Label(g.name,16,Paper,true)}
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit){withFrameNanos {};runCatching { first.requestFocus() }}
    }
}
