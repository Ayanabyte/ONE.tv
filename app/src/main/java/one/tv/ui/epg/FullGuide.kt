package one.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import one.tv.data.cache.ImageStore
import one.tv.data.logos.*
import one.tv.system.preferences.OnePreferences
import one.tv.ui.theme.*
import java.text.DateFormat
import java.util.Date
import java.util.Locale

// Dense EPG rows (e.g. music videos) retain their actual times and cell widths.
internal fun isDenseGuide(programmes:List<GridProgramme>):Boolean {
    val valid=programmes.filter { it.end>it.start }.distinctBy { it.start }
    if(valid.size<4)return false
    val short=valid.count { it.end-it.start<=10*60_000L }
    return short*4>=valid.size*3
}

internal fun nextDenseEntries(programmes:List<GridProgramme>,after:Long):List<GridProgramme> =
    programmes.asSequence().filter { it.start>=after && it.end>it.start }
        .distinctBy { it.start }.sortedBy { it.start }.take(2).toList()

internal class FullGuide(
    private val context: Context,
    private val repository: CatalogRepository,
    private val logos: ChannelLogos,
    private val playing: (Broadcast)->Boolean,
    private val tune: (Broadcast)->Unit,
    private val dismiss: ()->Unit,
    private val preview: (Rect?)->Unit,
    private val edited: (Broadcast)->Unit,
    private val tdtPreview:TdtGuidePreview?=null
){
    private val halfHour=30*60000L
    private val tickCount=4
    private val duration=tickCount*halfHour
    private val rowHeight=38.dp
    private val channelWidth=96.dp
    private val background=Color.Black
    private val block=Color(0xff0d0d0d)
    private val liveBlock=Color(0xff191919)
    private val nowRed=Color(0xffff484b)
    private val amber=Color(0xffffc45c)
    private var detailScroll:ScrollState?=null
    private val opened=System.currentTimeMillis()
    private var start by mutableLongStateOf(opened/halfHour*halfHour)
    private var cursor by mutableLongStateOf(opened)
    private var index by mutableIntStateOf(0)
    private var first by mutableIntStateOf(0)
    private val prefs=OnePreferences.sources(context)
    private var mode by mutableStateOf<GuideBatch?>(null)
    private var batchRequest by mutableStateOf<ChannelGroup?>(null)
    private var heldChannel by mutableStateOf(false)
    private var orderDraft by mutableStateOf<List<ChannelGroup>?>(null)
    private var marksDraft by mutableStateOf<Set<String>>(emptySet())
    private var savedHidden by mutableStateOf(GuideChannelSettings.hidden(prefs).toSet())
    private var savedFavourites by mutableStateOf(GuideChannelSettings.favourites(prefs).toSet())
    private val epgDraft=mutableStateMapOf<String,String?>()
    private val mappedRows=mutableStateMapOf<String,Boolean>()
    private var filterNoGuide by mutableStateOf(false)
    private var missingGuide by mutableStateOf<Set<String>?>(null)
    private val editor=GuideChannelEditor(context,repository,edited,::startBatch,::toggleEpgFilter){ details=true }
    private var editRevision by mutableIntStateOf(0)
    private var confirmHeld=false
    private var details by mutableStateOf(false)
    private var columns by mutableStateOf(false)
    private var allGroups by mutableStateOf(emptyList<ChannelGroup>())
    private val groups:List<ChannelGroup> get() {
        val ordered=orderDraft ?: allGroups
        if(mode==GuideBatch.Visibility)return ordered
        val missing=missingGuide.takeIf { filterNoGuide }
        return ordered.filter { it.key !in savedHidden && (missing==null || it.key in missing) }
    }
    private data class RowKey(val start:Long,val channel:String)
    private val rows=mutableStateMapOf<RowKey,List<GridProgramme>>()
    private val rowOrder=LinkedHashSet<RowKey>()
    private var failed by mutableStateOf(false)
    private val visibleCount get()=if(columns)4 else 8
    private val visible get()=groups.drop(first).take(visibleCount)
    private val currentRows get()=visible.map { rows[RowKey(start,it.key)] ?: repository.cachedGuideRow(it,start,start+duration) }
    private val currentProgrammes get()=currentRows.getOrNull(index-first).orEmpty()
    private val selected get()=currentProgrammes.firstOrNull { cursor in it.start until it.end }
    private val selectedGroup get()=groups.getOrNull(index)

    fun setChannels(value:List<ChannelGroup>,editedChannel:Broadcast?=null){
        allGroups=value
        savedHidden=GuideChannelSettings.hidden(prefs).toSet()
        savedFavourites=GuideChannelSettings.favourites(prefs).toSet()
        val visibleGroups=groups
        val match=if(editedChannel==null)visibleGroups.indexOfFirst { it.broadcasts.any(playing) }
            else visibleGroups.indexOfFirst { group -> group.broadcasts.any { it.editorId()==editedChannel.editorId() } }
        index=if(match>=0)match else index.coerceIn(0,visibleGroups.lastIndex.coerceAtLeast(0))
        first=if(editedChannel==null) index.coerceAtMost((visibleGroups.size-visibleCount).coerceAtLeast(0))
            else first.coerceIn((index-visibleCount+1).coerceAtLeast(0),index)
        if(editedChannel!=null){ rows.clear();rowOrder.clear();logos.invalidateLogos();editRevision++ }
    }

    private fun channel(step:Int){
        val count=groups.size
        index=(index+step).coerceIn(0,(count-1).coerceAtLeast(0))
        first=first.coerceIn((index-visibleCount+1).coerceAtLeast(0),index)
            .coerceAtMost((count-visibleCount).coerceAtLeast(0))
    }

    private fun time(step:Int){
        val row=currentProgrammes
        val current=selected
        val next=if(step>0)row.firstOrNull { it.start>(current?.start ?: cursor) }
            else row.lastOrNull { it.end<=(current?.start ?: cursor) }
        val proposed=if(next!=null) {
            if(step>0) next.start else next.end-1
        } else if(step>0) maxOf(cursor+halfHour,current?.end ?: start+duration)
        else minOf(cursor-halfHour,(current?.start ?: start)-1)
        cursor=proposed.coerceIn(opened-7*86400000L,opened+14*86400000L)
        if(cursor<start || cursor>=start+duration) start=cursor/halfHour*halfHour
    }

    fun key(event:KeyEvent):Boolean{
        if(editor.open)return editor.key(event)
        val code=event.keyCode
        if(code !in setOf(KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_GUIDE,KeyEvent.KEYCODE_INFO,KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_CHANNEL_UP,KeyEvent.KEYCODE_CHANNEL_DOWN))return false
        val confirm=code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_ENTER
        if(event.action==KeyEvent.ACTION_UP && confirm && !details && confirmHeld){
            confirmHeld=false
            if(!event.isCanceled){
                if(mode!=null)applyBatchAction()
                else if(event.eventTime-event.downTime>=500L)openMenu()
                else watchSelectedChannel()
            }
            return true
        }
        if(event.action!=KeyEvent.ACTION_DOWN)return true
        if(mode!=null){
            when(code){
                KeyEvent.KEYCODE_BACK -> if(event.repeatCount==0 && batchRequest==null)finishBatch()
                KeyEvent.KEYCODE_DPAD_UP -> moveSelection(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> moveSelection(1)
                KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER -> if(event.repeatCount==0)confirmHeld=true
            }
            return true
        }
        if(details){
            when(code){
                KeyEvent.KEYCODE_DPAD_UP -> detailScroll?.dispatchRawDelta(-90f)
                KeyEvent.KEYCODE_DPAD_DOWN -> detailScroll?.dispatchRawDelta(90f)
                KeyEvent.KEYCODE_BACK -> if(event.repeatCount==0)details=false
                KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER ->
                    if(event.repeatCount==0) activateDetail()
            }
            return true
        }
        when(code){
            KeyEvent.KEYCODE_BACK -> if(event.repeatCount==0)dismiss()
            KeyEvent.KEYCODE_DPAD_UP -> if(columns)time(-1) else channel(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if(columns)time(1) else channel(1)
            KeyEvent.KEYCODE_DPAD_LEFT -> if(columns)channel(-1) else time(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if(columns)channel(1) else time(1)
            KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER -> {
                if(event.repeatCount==0)confirmHeld=true
                else if(confirmHeld && event.eventTime-event.downTime>=500L){
                    confirmHeld=false
                    openMenu()
                }
            }
            KeyEvent.KEYCODE_CHANNEL_UP,KeyEvent.KEYCODE_CHANNEL_DOWN -> if(event.repeatCount==0){
                val direction=if(code==KeyEvent.KEYCODE_CHANNEL_UP)1 else -1
                val date=java.util.Calendar.getInstance().apply {
                    timeInMillis=cursor
                    add(java.util.Calendar.DATE,direction)
                }
                cursor=date.timeInMillis.coerceIn(opened-7*86400000L,opened+14*86400000L)
                start=cursor/halfHour*halfHour
            }
            KeyEvent.KEYCODE_MENU -> if(event.repeatCount==0){
                columns=!columns
                channel(0)
            }
            KeyEvent.KEYCODE_GUIDE,KeyEvent.KEYCODE_INFO -> if(event.repeatCount==0){
                cursor=System.currentTimeMillis()
                start=cursor/halfHour*halfHour
            }
        }
        return true
    }

    private fun watchSelectedChannel(){
        val group=selectedGroup ?: return
        dismiss()
        if(group.broadcasts.none(playing))tune(group.preferred)
    }

    private fun openMenu(){
        val group=selectedGroup ?: allGroups.firstOrNull() ?: return
        editor.showMenu(group,groups,filterNoGuide,selected!=null)
    }

    private fun toggleEpgFilter(){
        filterNoGuide=!filterNoGuide
        missingGuide=null
        channel(0)
    }

    private fun startBatch(next:GuideBatch){
        val selection=selectedGroup?.key
        columns=false
        mode=next
        heldChannel=next==GuideBatch.Move
        orderDraft=if(next==GuideBatch.Order || next==GuideBatch.Move)allGroups else null
        marksDraft=when(next){
            GuideBatch.Visibility -> savedHidden
            GuideBatch.Favourites -> savedFavourites
            else -> emptySet()
        }
        epgDraft.clear()
        mappedRows.clear()
        restoreSelection(selection)
    }

    private fun restoreSelection(key:String?){
        val i=groups.indexOfFirst { it.key==key }
        if(i>=0)index=i
        channel(0)
    }

    private fun moveSelection(step:Int){
        if(batchRequest!=null)return
        val current=selectedGroup
        val target=groups.getOrNull(index+step)
        val order=orderDraft
        if(heldChannel && current!=null && target!=null && order!=null){
            orderDraft=order.toMutableList().apply {
                java.util.Collections.swap(this,indexOf(current),indexOf(target))
            }
            restoreSelection(current.key)
        }else channel(step)
    }

    private fun applyBatchAction(){
        val group=selectedGroup ?: return
        when(mode){
            GuideBatch.Visibility,GuideBatch.Favourites ->
                marksDraft=GuideChannelSettings.toggle(marksDraft,group.key)
            GuideBatch.Order -> heldChannel=!heldChannel
            GuideBatch.Move -> endBatch(save=true)
            GuideBatch.Epg -> if(batchRequest==null)batchRequest=group
            null -> Unit
        }
    }

    private fun finishBatch(){
        val changed=when(mode){
            GuideBatch.Visibility -> marksDraft!=savedHidden
            GuideBatch.Favourites -> marksDraft!=savedFavourites
            GuideBatch.Epg -> epgDraft.isNotEmpty()
            GuideBatch.Order,GuideBatch.Move -> orderDraft!=allGroups
            null -> false
        }
        if(!changed || mode==GuideBatch.Move){
            endBatch(save=false)
            return
        }
        android.app.AlertDialog.Builder(context).setTitle("¿Guardar los cambios?")
            .setPositiveButton("Guardar"){ _,_->endBatch(save=true) }
            .setNegativeButton("Descartar"){ _,_->endBatch(save=false) }
            .setNeutralButton("Seguir editando",null).show()
    }

    private fun endBatch(save:Boolean){
        val key=selectedGroup?.key
        if(save)when(mode){
            GuideBatch.Visibility -> {
                savedHidden=marksDraft
                prefs.edit().putStringSet("editor.hidden",savedHidden).apply()
            }
            GuideBatch.Favourites -> {
                savedFavourites=marksDraft
                prefs.edit().putStringSet("editor.favourites",savedFavourites).apply()
            }
            GuideBatch.Order,GuideBatch.Move -> orderDraft?.let {
                GuideChannelSettings.order(prefs,it.map(ChannelGroup::key))
                allGroups=it
            }
            GuideBatch.Epg -> GuideChannelSettings.apply(prefs,epgDraft)
            null -> Unit
        }
        mode=null
        heldChannel=false
        orderDraft=null
        epgDraft.clear()
        mappedRows.clear()
        restoreSelection(key)
    }

    private fun stageEpg(group:ChannelGroup,values:Map<String,String?>){
        epgDraft.putAll(values)
        mappedRows[group.key]=values.values.any { it!=null && it!="1" }
        restoreSelection(group.key)
        channel(1)
    }

    private fun activateDetail(){
        val group=selectedGroup
        val show=selected
        if(group!=null && show!=null && System.currentTimeMillis() in show.start until show.end){
            dismiss()
            if(group.broadcasts.none(playing))tune(group.preferred)
        }else details=false
    }

    private data class Artwork(val bitmap:Bitmap,val programme:Boolean)

    @Composable fun Screen(){

        NativeProviderGuide.Watch(context,selectedGroup?.broadcasts.orEmpty().filterIsInstance<Broadcast.Terrestrial>().map { it.channel })
        val assignment=batchRequest
        val cacheRevision by GuideRowsCache.revision.collectAsState()
        LaunchedEffect(assignment){
            if(assignment!=null){
                try {
                    val matches=repository.searchGuide(assignment)
                    val exact=matches.filter { it.exact }
                    if(exact.size==1)stageEpg(assignment,GuideChannelSettings.assignment(assignment,exact.single()))
                    else editor.reviewEpg(assignment){ values -> stageEpg(assignment,values) }
                }catch(_:android.database.SQLException){
                    android.widget.Toast.makeText(context,"No se pudo consultar el EPG",android.widget.Toast.LENGTH_SHORT).show()
                }finally{ batchRequest=null }
            }
        }
        val filterChannels=allGroups
        LaunchedEffect(filterNoGuide,filterChannels,cacheRevision){
            if(filterNoGuide){
                val selectedKey=selectedGroup?.key
                val without=mutableSetOf<String>()
                try {
                    for(group in filterChannels){
                        if(!repository.hasGuide(group))without.add(group.key)
                        kotlinx.coroutines.yield()
                    }
                    missingGuide=without
                    restoreSelection(selectedKey)
                }catch(_:android.database.SQLException){ }
            }
        }
        val batch=visible
        val from=start
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit){
            while(true){delay(15000); now=System.currentTimeMillis()}
        }

        LaunchedEffect(cacheRevision){
            rows.clear();rowOrder.clear()
        }
        LaunchedEffect(batch,from,cacheRevision,editRevision){
            failed=false
            val requested=(listOfNotNull(selectedGroup)+batch).distinctBy { it.key }
            try {
                for(group in requested){
                    val key=RowKey(from,group.key)
                    rows[key]=repository.guideRow(group,from,from+duration)
                    rowOrder.remove(key)
                    rowOrder.add(key)
                }
                while(rowOrder.size>64){
                    val oldest=rowOrder.firstOrNull { it.start!=from || requested.none { group -> group.key==it.channel } }
                        ?: break
                    rowOrder.remove(oldest)
                    rows.remove(oldest)
                }
                delay(180)
                val neighbours=groups.drop(first+batch.size).take(4)+
                    groups.subList((first-2).coerceAtLeast(0),first).asReversed()
                for(group in neighbours)repository.guideRow(group,from,from+duration)
            } catch(_:android.database.SQLException){failed=true}
        }
        val baseSelected=selected
        val tmdbSettings=remember(context){TmdbSettings(context)}
        val traktSettings=remember(context){TraktSettings(context)}
        val metadata by key(baseSelected,selectedGroup,cacheRevision){
            produceState<Pair<TmdbInfo?,TraktInfo?>>(null to null){
                if(baseSelected!=null && !isDenseGuide(currentProgrammes) && (tmdbSettings.enabled || traktSettings.enabled)){
                    delay(450)
                    val tmdb=if(tmdbSettings.enabled)Tmdb.lookup(context,baseSelected) else null
                    value=tmdb to null
                    if(traktSettings.enabled)value=tmdb to Trakt.lookup(context,baseSelected,tmdb)
                }
            }
        }
        val (tmdbInfo,traktInfo)=metadata
        val tvdbMetadata by key(baseSelected,selectedGroup,cacheRevision){
            produceState<TvdbMetadata?>(null){
                if(baseSelected!=null && !isDenseGuide(currentProgrammes)){
                    delay(450)
                    value=TvdbArtwork.lookupMetadata(context,baseSelected)
                }
            }
        }
        val localMatch by key(baseSelected,cacheRevision){
            produceState(CatalogMatch()){
                if(baseSelected!=null) value=Ratings.resolve(context,baseSelected,null,null)
            }
        }
        val remoteMatch by key(baseSelected,metadata,tvdbMetadata,cacheRevision){
            produceState(CatalogMatch()){
                if(baseSelected!=null && !isDenseGuide(currentProgrammes)){
                    delay(120)
                    value=Ratings.resolve(context,baseSelected,tmdbInfo,traktInfo,tvdbMetadata)
                }
            }
        }
        val match=if(remoteMatch.id.isNotBlank() && remoteMatch.levels.isNotEmpty())remoteMatch else if(localMatch.levels.isNotEmpty())localMatch else if(remoteMatch.id.isNotBlank())remoteMatch else localMatch
        val levels=match.levels
        val scores by key(match.id){
            produceState(""){
                if(match.id.isNotBlank()){
                    delay(600)
                    value=OnlineRatings.fetch(context,match.id)
                }
            }
        }
        val allowDescription=Tmdb.allowsGuideField(context,selectedGroup,1)
        val selected=baseSelected?.let { MetadataPriority.enrich(context,it,tmdbInfo,traktInfo,allowDescription,tvdbMetadata,match) }?.let { it.copy(providerScores=scores,age=it.age.ifBlank { match.age }) }
        val landscape=prefs.getString("epg_artwork","poster")=="fanart"
        val image by key(baseSelected,selectedGroup,landscape,cacheRevision,metadata,match.poster,match.fanart){
            produceState<Artwork?>(null){
            value=null
            val urls=selected?.let { listOf(it.image)+it.imageAlternatives }.orEmpty()
            val prefs=OnePreferences.sources(context)
            if(selected!=null && prefs.getBoolean("images",true) && prefs.getBoolean("epg",true)){
                val allowed=Tmdb.allowsGuideField(context,selectedGroup,if(landscape)4 else 2)
                val hasEpisode=baseSelected?.let { Tmdb.query(it)?.episode!=null }==true
                val kind=if(!landscape)"poster" else if(hasEpisode)"episode" else "fanart"
                val cache=prefs.getBoolean("cache",true)
                for(source in ArtworkPriority.chosen(context,kind)){
                    val bitmap=when(source){
                        "epg" -> ImageStore.load(context,urls,cache,landscape=landscape)
                        "tmdb" -> if(allowed && tmdbInfo!=null){
                            val data=tmdbInfo
                            val candidates=if(landscape)listOfNotNull(
                                data.still.takeIf { hasEpisode && tmdbSettings.on("still") },
                                data.fanart.takeIf { tmdbSettings.on("fanart") })
                            else listOfNotNull(data.poster.takeIf { tmdbSettings.on("poster") })
                            ImageStore.load(context,candidates,cache,landscape=landscape)
                        }else null
                        "trakt" -> if(allowed && traktInfo!=null){
                            val data=traktInfo
                            val candidates=if(landscape){
                                data.still.takeIf { hasEpisode && traktSettings.on("still") }.orEmpty()+
                                    data.fanart.takeIf { traktSettings.on("fanart") }.orEmpty()
                            }else {
                                data.seasonPosters.takeIf { hasEpisode && traktSettings.on("season") }.orEmpty()+
                                    data.poster.takeIf { traktSettings.on("poster") }.orEmpty()
                            }
                            TraktArtwork.load(context,candidates,landscape)
                        }else null
                        "tvdb" -> if(allowed)TvdbArtwork.load(context,selected,landscape,hasEpisode && landscape,match.id) else null
                        "local" -> if(allowed)ImageStore.load(context,listOf(if(landscape)match.fanart else match.poster),cache,landscape=landscape) else null
                        else -> null
                    }
                    if(bitmap!=null){value=Artwork(bitmap,true);break}
                }
                if(value==null && allowed && hasEpisode && landscape && ArtworkPriority.fallback(context) && "tvdb" in ArtworkPriority.chosen(context,"fanart")){
                    TvdbArtwork.load(context,selected,true,false,match.id)?.let { value=Artwork(it,true) }
                }
                if(value==null && prefs.getBoolean("fallback",true)){
                    value=when(val broadcast=selectedGroup?.preferred){
                        is Broadcast.Terrestrial -> logos.load(
                            LogoKey(Medium.TDT,broadcast.channel.input,broadcast.channel.id.toString()),
                            one.tv.domain.models.Station("",broadcast.name),darkBackground=true)
                        is Broadcast.Internet -> logos.load(
                            LogoKey(Medium.IPTV,broadcast.entry.source,broadcast.entry.channel.id),
                            broadcast.entry.channel,darkBackground=true)
                        null -> null
                    }?.let { Artwork(it,false) }
                }
            }
            }
        }

        val accent=Highlight.current
        val group=selectedGroup
        val compact=mode==null && !columns && isDenseGuide(currentProgrammes)
        val nextAnchor=selected?.end ?: cursor
        val upcoming=if(compact)nextDenseEntries(currentProgrammes,nextAnchor) else emptyList()
        val extra by key(group?.key,nextAnchor,compact,upcoming.size,cacheRevision) {
            produceState<List<GridProgramme>>(emptyList()){
                if(compact && group!=null && upcoming.size<2){
                    try{
                        value=repository.guideRow(group,nextAnchor,nextAnchor+30*60_000L)
                    }catch(_:android.database.SQLException){ }
                }
            }
        }
        val displayUpcoming=if(compact)nextDenseEntries(upcoming+extra,nextAnchor) else emptyList()
        if(details && selected!=null && group!=null){
            val allowLogo=prefs.getBoolean("images",true) && prefs.getBoolean("epg",true) && Tmdb.allowsGuideField(context,group,if(landscape)4 else 2)
            ProgrammeDetail(selected,group,image,now,accent,levels,
                tmdbInfo?.logo?.takeIf { allowLogo && tmdbSettings.on("logo") }.orEmpty(),
                traktInfo?.logo?.takeIf { allowLogo && traktSettings.on("logo") }.orEmpty())
            return
        }
        var windowOrigin by remember { mutableStateOf(Offset.Zero) }
        var videoBounds by remember { mutableStateOf<Rect?>(null) }
        Box(Modifier.fillMaxSize()){
        Column(Modifier.fillMaxSize()
            .onGloballyPositioned { windowOrigin=it.positionInWindow() }
            .drawBehind {
                val slot=videoBounds
                if(slot==null) drawRect(Color.Black)
                else clipRect(
                    slot.left-windowOrigin.x,slot.top-windowOrigin.y,
                    slot.right-windowOrigin.x,slot.bottom-windowOrigin.y,ClipOp.Difference
                ){ drawRect(Color.Black) }
            }
            .padding(horizontal=20.dp,vertical=10.dp)){
            Row(Modifier.fillMaxWidth().height(174.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f).fillMaxHeight().background(background).padding(start=10.dp,top=4.dp,end=16.dp),
                    verticalArrangement=Arrangement.spacedBy(4.dp)){
                    if(compact && group!=null){
                        DenseProgrammeHeading(selected,group.name,displayUpcoming,now)
                    }else if(selected!=null){
                        ProgrammeHeading(selected,group?.name.orEmpty(),now,false,levels)
                    }else{
                        Label(group?.name ?: "Guía TV",26,Paper,true)
                        Label(when {
                            failed -> "No se pudo leer la programación"
                            group==null || currentRows.getOrNull(index-first)==null -> "Cargando programación…"
                            else -> "Sin programación disponible a esta hora"
                        },14,Muted)
                    }
                }
                Box(Modifier.width(if(landscape) 176.dp else 108.dp).fillMaxHeight().background(background).padding(7.dp),
                    contentAlignment=Alignment.Center){
                    image?.let { Image(it.bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
                }
                Column(Modifier.width(258.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    val playingBroadcast=allGroups.firstNotNullOfOrNull { it.broadcasts.firstOrNull(playing) }
                    val liveChannel=playingBroadcast?.name.orEmpty()
                    Label(if(playingBroadcast==null)"VISTA PREVIA" else "EN DIRECTO · $liveChannel",11,Muted,true)
                    if(playingBroadcast==null){
                        Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).background(Color.Black),contentAlignment=Alignment.Center){ Label("Selecciona un canal para verlo",12,Muted) }
                    } else if(tdtPreview!=null){
                        val frame by produceState<Bitmap?>(null,tdtPreview){
                            while(true){
                                val image=tdtPreview.frame()
                                value=image
                                delay(if(image==null)1000 else 150)
                            }
                        }
                        Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).background(Color.Black),
                            contentAlignment=Alignment.Center){
                            val image=frame
                            if(image!=null)Image(image.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                            else Column(horizontalAlignment=Alignment.CenterHorizontally){
                                if(playingBroadcast!=null)Logo(playingBroadcast)
                                Label("Vista previa no disponible",12,Muted)
                            }
                        }
                    } else {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).onGloballyPositioned { coordinates ->
                        val position=coordinates.positionInWindow()
                        val left=position.x.roundToInt()
                        val top=position.y.roundToInt()
                        val bounds=Rect(left,top,left+coordinates.size.width,top+coordinates.size.height)
                        if(videoBounds!=bounds){
                            videoBounds=bounds
                            preview(bounds)
                        }
                    })
                    }
                }
                DisposableEffect(Unit){ onDispose { preview(null) } }
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(background)){
                if(columns)Columns(batch,now,accent)
                else Timeline(batch,now,accent)
            }
        }
        val hint=when(mode){
            GuideBatch.Visibility -> "Visibilidad · OK Mostrar u ocultar · Atrás Finalizar"
            GuideBatch.Favourites -> "Favoritos · OK Añadir o quitar · Atrás Finalizar"
            GuideBatch.Epg -> if(batchRequest==null)"EPG por lotes · OK Buscar · Atrás Finalizar" else "Buscando EPG…"
            GuideBatch.Order -> if(heldChannel)"↑ ↓ Mover · OK Soltar · Atrás Finalizar" else "Reordenar · OK Coger canal · Atrás Finalizar"
            GuideBatch.Move -> "↑ ↓ Mover canal · OK Guardar · Atrás Cancelar"
            null -> if(filterNoGuide){
                if(missingGuide==null)"Comprobando EPG…" else "Solo canales sin EPG · Mantén OK para opciones"
            }else ""
        }
        if(hint.isNotEmpty()){
            Box(Modifier.align(Alignment.BottomEnd).padding(10.dp).background(Color.Black).padding(8.dp)){
                Label(hint,13,Paper)
            }
        }
        editor.Content()
        }
    }

    @Composable private fun ProgrammeBackdrop(artwork:Artwork?,full:Boolean){
        if(artwork==null)return
        Box(Modifier.fillMaxSize()){
            if(artwork.programme){
                Image(artwork.bitmap.asImageBitmap(),null,Modifier.fillMaxHeight().fillMaxWidth(.70f)
                    .align(Alignment.CenterEnd),contentScale=ContentScale.Fit)
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                    0f to background,.30f to background,.54f to background.copy(alpha=.78f),
                    .82f to background.copy(alpha=.12f),1f to Color.Transparent)))
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    if(full) .45f to Color.Transparent else .72f to Color.Transparent,1f to background)))
            }else{
                Image(artwork.bitmap.asImageBitmap(),null,Modifier.size(if(full)230.dp else 148.dp,
                    if(full)112.dp else 72.dp).align(Alignment.CenterEnd).padding(end=20.dp),
                    contentScale=ContentScale.Fit)
            }
        }
    }

    /** Compact detail area for channels with many short programmes. The timeline
     * remains unchanged; DPAD left/right still selects individual events. */
    @Composable private fun DenseProgrammeHeading(show:GridProgramme?,name:String,upcoming:List<GridProgramme>,now:Long){
        val live=show!=null && now in show.start until show.end
        Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            if(live)Box(Modifier.size(7.dp).background(nowRed,CircleShape))
            Label(if(live)"EN DIRECTO · "+name else name,12,if(live)Highlight.current else Muted,true)
        }
        if(show!=null){
            Label(show.title,20,Paper,true,2)
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                Label(clock(show.start)+" – "+clock(show.end),12,Muted)
                if(live){
                    val fraction=((now-show.start).toFloat()/(show.end-show.start).coerceAtLeast(1)).coerceIn(0f,1f)
                    Box(Modifier.width(90.dp).height(4.dp).background(Color.White.copy(alpha=.20f),CircleShape)){
                        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Paper,CircleShape))
                    }
                    Label("Quedan "+((show.end-now+59999)/60000)+" min",12,Muted)
                }
            }
        }else Label("Sin programa a esta hora",19,Paper,true)
        if(upcoming.isNotEmpty()){
            Label("A continuación",11,Muted,true)
            upcoming.forEach { next ->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Top,
                    horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    Label(clock(next.start),12,Muted)
                    Box(Modifier.weight(1f)){Label(next.title,13,Paper,false,2)}
                }
            }
        }
        }
    }

    @Composable private fun ProgrammeHeading(show:GridProgramme,name:String,now:Long,full:Boolean,levels:List<Advisory>){
        val live=now in show.start until show.end
        val heading=if(live) listOf("EN DIRECTO",name).filter(String::isNotBlank).joinToString(" · ") else name
        if(heading.isNotBlank()){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                if(live)Box(Modifier.size(7.dp).background(nowRed,CircleShape))
                Label(heading,12,if(live)Highlight.current else Muted,true)
            }
        }
        val programmeHeading=cinemaHeading(show,Tmdb.query(show)?.type)
        Label(programmeHeading.title,if(full)37 else 26,Paper,true,if(full)2 else 1)
        if(programmeHeading.episodeLine.isNotBlank())Label(programmeHeading.episodeLine,if(full)18 else 14,Muted)
        val metadata=listOf(show.genre,show.year,"${(show.end-show.start)/60000} min",show.country)
            .filter(String::isNotBlank).joinToString(" · ")
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Label(metadata,13,Muted)
            Score(show.score)
            if(show.metadataTvdb)Image(androidx.compose.ui.res.painterResource(R.drawable.tvdb_brand_dark),
                "TheTVDB.com",Modifier.size(46.dp,20.dp),contentScale=ContentScale.Fit)
        }
        if(show.providerScores.isNotBlank())Label(show.providerScores,12,Muted,false,if(full)2 else 1)
        Metadata(show,full,levels)
        if(show.description.isNotBlank())Label(show.description,if(full)16 else 14,Muted,false,if(full)Int.MAX_VALUE else 2)
        if(full && show.credits.isNotBlank())Label(show.credits,14,Muted,false,6)
        Progress(show,now)
    }

    @Composable private fun Progress(show:GridProgramme,now:Long){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Label(clock(show.start),12,Muted)
            if(now in show.start until show.end){
                val fraction=((now-show.start).toFloat()/(show.end-show.start).coerceAtLeast(1)).coerceIn(0f,1f)
                Box(Modifier.width(180.dp).height(4.dp).background(Color.White.copy(alpha=.20f),CircleShape)){
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Paper,CircleShape))
                }
            }else Label("–",12,Muted)
            Label(clock(show.end),12,Muted)
            if(now in show.start until show.end)
                Label("Quedan ${(show.end-now+59999)/60000} min",12,Muted)
        }
    }

    @Composable private fun ProgrammeDetail(show:GridProgramme,group:ChannelGroup,artwork:Artwork?,now:Long,accent:Color,levels:List<Advisory>,tmdbLogo:String="",traktLogos:List<String> = emptyList()){
        val scroll=key(group.key,show.start){rememberScrollState()}
        DisposableEffect(scroll){
            detailScroll=scroll
            onDispose { if(detailScroll===scroll)detailScroll=null }
        }
        val upcoming by produceState<List<GridProgramme>>(emptyList(),group,show.end){
            value=emptyList()
            try {
                value=repository.guideRows(listOf(group),show.end,show.end+12*60*60000L)
                    .single().filter { it.start>=show.end }.take(3)
            }catch(_:android.database.SQLException){ }
        }
        Box(Modifier.fillMaxSize().background(background)){
            ProgrammeBackdrop(artwork,full=true)
            Column(Modifier.fillMaxSize().padding(horizontal=38.dp,vertical=26.dp)){
                Column(Modifier.weight(1f).fillMaxWidth(.61f).verticalScroll(scroll).padding(end=12.dp),
                    verticalArrangement=Arrangement.spacedBy(9.dp)){
                    Box(Modifier.height(36.dp),contentAlignment=Alignment.CenterStart){Logo(group.preferred)}
                    val titleLogo by key(show,tmdbLogo,traktLogos){
                        produceState<Bitmap?>(null){
                            for(source in ArtworkPriority.chosen(context,"logo")){
                                value=when(source){
                                    "tmdb"->if(tmdbLogo.isNotBlank())ImageStore.load(context,listOf(tmdbLogo),true) else null
                                    "trakt"->TraktArtwork.load(context,traktLogos)
                                    "tvdb"->if(OnePreferences.sources(context).getBoolean("images",true) && Tmdb.allowsGuideField(context,group,2))TvdbArtwork.load(context,show,true,logo=true) else null
                                    else->null
                                }
                                if(value!=null)break
                            }
                        }
                    }
                    titleLogo?.let { Image(it.asImageBitmap(),"Logotipo del programa",Modifier.widthIn(max=220.dp).height(44.dp),contentScale=ContentScale.Fit) }
                    ProgrammeHeading(show,group.name,now,true,levels)
                }
                val live=now in show.start until show.end
                val shape=RoundedCornerShape(8.dp)
                Box(Modifier.padding(top=10.dp,bottom=14.dp).clip(shape).background(accent)
                    .border(1.dp,Paper,shape).clickable(onClick=::activateDetail)
                    .padding(horizontal=22.dp,vertical=10.dp)){
                    Label(if(live)"▶  Ver ahora" else "Volver a la guía",17,Color.Black,true)
                }
                if(upcoming.isNotEmpty()){
                    Label("A continuación",14,Muted,true)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        upcoming.forEach { next ->
                            Row(Modifier.weight(1f).height(48.dp).background(block,shape).padding(horizontal=10.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                                Label(clock(next.start),13,Muted)
                                Box(Modifier.weight(1f)){Label(next.title,14,Paper,false,2)}
                                if(next.age.isNotBlank())AgeBadge(next.age)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable private fun Timeline(batch:List<ChannelGroup>,now:Long,accent:Color){
        Row(Modifier.fillMaxWidth()){
            Column(Modifier.width(channelWidth).padding(end=5.dp)){
                val date=remember(start){DateFormat.getDateInstance(DateFormat.SHORT).format(Date(start))}
                Box(Modifier.height(30.dp),contentAlignment=Alignment.CenterStart){Label(date,12,Muted)}
                batch.forEachIndexed { row,group ->
                    key(group.key){
                        val broadcast=group.preferred
                        val number=(broadcast as? Broadcast.Terrestrial)?.channel?.number.orEmpty()
                        Row(Modifier.fillMaxWidth().height(rowHeight).padding(vertical=2.dp)
                            .background(block,RoundedCornerShape(6.dp))
                            .then(if(row+first==index)Modifier.border(1.dp,accent,RoundedCornerShape(6.dp)) else Modifier)
                            .padding(horizontal=6.dp),
                            verticalAlignment=Alignment.CenterVertically){
                            Box(Modifier.width(25.dp)){Label(number.ifBlank { (first+row+1).toString() },12,Muted)}
                            Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Logo(broadcast)}
                            val mark=when(mode){
                                GuideBatch.Visibility -> if(group.key in marksDraft)"×" else "✓"
                                GuideBatch.Favourites -> if(group.key in marksDraft)"★" else "☆"
                                GuideBatch.Epg -> when(mappedRows[group.key]){true -> "✓";false -> "–";null -> ""}
                                GuideBatch.Order,GuideBatch.Move -> if(heldChannel && row+first==index)"↕" else ""
                                null -> if(group.key in savedFavourites)"★" else ""
                            }
                            if(mark.isNotEmpty())Label(mark,13,accent,true)
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.weight(1f)){
                val width=maxWidth
                fun x(time:Long)=width*((time-start).toFloat()/duration).coerceIn(0f,1f)
                Column{
                    Box(Modifier.fillMaxWidth().height(30.dp)){
                        for(tick in 0 until tickCount){
                            val time=start+tick*halfHour
                            Box(Modifier.offset(x=x(time)+5.dp).padding(top=3.dp)){Label(clock(time),12,Muted)}
                        }
                    }
                    batch.forEachIndexed { row,_ ->
                        Box(Modifier.fillMaxWidth().height(rowHeight)){
                            val programmes=currentRows.getOrNull(row).orEmpty()
                            val compactRow=isDenseGuide(programmes)
                            if(programmes.isEmpty()){
                                val focus=row+first==index
                                Box(Modifier.fillMaxWidth().padding(vertical=2.dp).fillMaxHeight()
                                    .background(Surface,RoundedCornerShape(6.dp))
                                    .then(if(focus)Modifier.border(1.dp,accent,RoundedCornerShape(6.dp)) else Modifier)
                                    .padding(horizontal=10.dp),contentAlignment=Alignment.CenterStart){
                                    Label(if(currentRows.getOrNull(row)==null && !failed)"Cargando…" else "Sin programación disponible",14,Muted)
                                }
                            }
                            programmes.forEach { show ->
                                val focus=row+first==index && show==selected
                                val shape=RoundedCornerShape(6.dp)
                                val x0=x(show.start)
                                val cell=(x(show.end)-x0-3.dp).coerceAtLeast(0.dp)
                                if(cell>2.dp){
                                    Box(Modifier.offset(x=x0).width(cell).fillMaxHeight().padding(vertical=2.dp)
                                        .background(if(now in show.start until show.end)liveBlock else block,shape)
                                        .then(if(focus)Modifier.border(1.dp,accent,shape) else Modifier)
                                         .padding(horizontal=if(cell<65.dp)3.dp else 7.dp),contentAlignment=Alignment.CenterStart){
                                        val ink=if(!focus && show.end<=now)Muted else Paper
                                        // Tiny cells show their real duration and focus border only.
                                        // The selected event and next two titles are readable above.
                                        if(cell>=(if(compactRow)65.dp else 40.dp))Label(show.title,13,ink,focus,2)
                                        else if(!compactRow && cell>=15.dp)Label("…",12,Muted)
                                    }
                                }
                            }
                        }
                    }
                }
                if(now in start until start+duration && batch.isNotEmpty()){
                    val currentX=x(now)
                    Box(Modifier.offset(x=currentX).padding(top=24.dp).width(1.dp)
                        .height(rowHeight*batch.size+6.dp).background(nowRed.copy(alpha=.85f)))
                    Box(Modifier.offset(x=(currentX-22.dp).coerceIn(0.dp,(width-44.dp).coerceAtLeast(0.dp)))
                        .width(44.dp).height(21.dp).background(nowRed,RoundedCornerShape(5.dp)),
                        contentAlignment=Alignment.Center){
                        Label(clock(now),11,Paper,true)
                    }
                }
            }
        }
    }

    @Composable private fun Columns(batch:List<ChannelGroup>,now:Long,accent:Color){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
            batch.forEachIndexed { row,group ->
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Box(Modifier.fillMaxWidth().height(40.dp),contentAlignment=Alignment.Center){Logo(group.preferred)}
                    val shows=currentRows.getOrNull(row).orEmpty()
                    if(shows.isEmpty())Label(if(currentRows.getOrNull(row)==null && !failed) "Cargando…" else "Sin programación disponible",14,Muted)
                    val selectedIndex=shows.indexOfFirst { cursor in it.start until it.end }
                    val offset=if(row+first==index)(selectedIndex-1).coerceAtLeast(0) else
                        shows.indexOfFirst { it.end>now }.coerceAtLeast(0)
                    shows.drop(offset).take(5).forEach { show ->
                        val focused=row+first==index && show==selected
                        val shape=RoundedCornerShape(6.dp)
                        Column(Modifier.fillMaxWidth().background(if(now in show.start until show.end)Color(0xff1d353f) else Surface,shape)
                            .then(if(focused)Modifier.border(1.dp,accent,shape) else Modifier).padding(8.dp)){
                            Label(clock(show.start),12,Muted)
                            Label(show.title,15,Paper,focused,2)
                        }
                    }
                }
            }
        }
    }

    @Composable private fun Logo(channel:Broadcast){
        when(channel){
            is Broadcast.Terrestrial -> ChannelBadge(logos,channel.channel,guide=true,revision=editRevision)
            is Broadcast.Internet -> {
                val entry=channel.entry
                ChannelBadge(logos,LogoKey(Medium.IPTV,entry.source,entry.channel.id),entry.channel,guide=true,revision=editRevision)
            }
        }
    }


    @Composable private fun Score(raw:String){
        if(raw.isBlank())return
        val parts=raw.split('/').map { it.trim().replace(',','.').toFloatOrNull() }
        val value=parts.firstOrNull()
        val maximum=parts.getOrNull(1)
        if(parts.size==2 && value!=null && maximum!=null && maximum>0 && value in 0f..maximum){
            val stars=kotlin.math.round(value/maximum*5f).toInt().coerceIn(0,5)
            Label("★".repeat(stars)+"☆".repeat(5-stars)+"  "+raw,13,amber)
        }else Label("★ $raw",13,amber)
    }

    private fun ageKey(age:String)=age.trim().lowercase(Locale.ROOT).replace("+","")
    private fun supportedAge(age:String)=ageKey(age).takeIf { it in setOf("0","7","12","16","18","tp","x","infantil") }

    @Composable private fun AgeBadge(age:String){
        val icon=supportedAge(age)
        if(icon!=null)RatingCard(Advisory("edad-"+icon,age),false) else Badge(age,null)
    }

    @Composable private fun Metadata(show:GridProgramme,full:Boolean,levels:List<Advisory>){
        val warnings=remember(show.descriptors,levels,full){Ratings.combine(show.descriptors,levels,full)}
        val quality=show.quality.uppercase(Locale.ROOT)
        val audio=show.audio.lowercase(Locale.ROOT)
        val hasTechnical=quality.isNotBlank() || audio.isNotBlank() || show.accessibility.isNotBlank()
        if(full){
            val age=supportedAge(show.age)
            val note=when(age){
                "0","tp" -> "Todos los públicos"
                "infantil" -> "Infantil"
                "x" -> "Clasificación X"
                else -> "Desde $age años"
            }
            val cards=if(age==null)warnings else listOf(Advisory("edad-"+age,note))+warnings
            if(age==null && show.age.isNotBlank())AgeBadge(show.age)
            cards.chunked(5).forEach { line ->
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){line.forEach { RatingCard(it,true) }}
            }
            if(age in listOf("7","12","16","18"))Label("No recomendado para menores de $age años",13,Muted)
            if(levels.isNotEmpty()){
                Label("OneTV-Ratings · IMDb"+(if(levels.any { it.icon=="drogas" })" · Sustancias incluye alcohol, drogas y tabaco" else ""),12,Muted,false,2)
                if(levels.any { it.conflict })Label("* Las fuentes discrepan. Se muestra la guía detallada.",12,Muted,false,2)
            }
        }
        if(hasTechnical || (!full && (show.age.isNotBlank() || warnings.isNotEmpty()))){
            Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically){
                if(!full && show.age.isNotBlank())AgeBadge(show.age)
                if(!full)warnings.take(5).forEach { RatingCard(it,false) }
                if(quality.isNotBlank())Badge(quality,if(quality in setOf("4K","UHD","2160P"))"tecnicos/minimalista/resolucion/4k.svg" else null)
                if(audio.isNotBlank())Badge(show.audio,when {
                    "atmos" in audio -> "tecnicos/minimalista/audio/dolby-atmos.svg"
                    "dolby" in audio -> "tecnicos/minimalista/audio/dolby-audio.svg"
                    else -> null
                })
                if("SUB" in show.accessibility)Badge("SUB","accesibilidad/subtitles-svgrepo-com.svg")
                if("SIGN" in show.accessibility)Badge("LSE","accesibilidad/lengua-de-signos.svg")
                if("AD" in show.accessibility.split(','))Badge("AD",null)
            }
        }
    }

    @Composable private fun Badge(label:String,path:String?){
        val bitmap by produceState<Bitmap?>(null,path){
            value=null
            if(path!=null)value=ImageStore.load(context,listOf("https://raw.githubusercontent.com/Ayanabyte/OneTV-Assets/main/$path"),true)
        }
        val icon=bitmap
        if(icon!=null) Image(icon.asImageBitmap(),label,Modifier.widthIn(max=55.dp).height(18.dp))
        else Box(Modifier.border(1.dp,Muted,RoundedCornerShape(4.dp)).padding(horizontal=4.dp,vertical=1.dp)){
            Label(label,12)
        }
    }

    private fun clock(time:Long)=java.text.SimpleDateFormat("HH:mm",Locale.getDefault()).format(Date(time))
}
