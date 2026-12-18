package one.tv

import android.content.Context
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import one.tv.data.cache.ImageStore
import one.tv.data.logos.*
import one.tv.system.preferences.OnePreferences
import one.tv.ui.theme.*
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal class FullGuide(
    private val context: Context,
    private val repository: CatalogRepository,
    private val logos: ChannelLogos,
    private val playing: (Broadcast)->Boolean,
    private val tune: (Broadcast)->Unit,
    private val dismiss: ()->Unit
){
    private val halfHour=30*60000L
    private val tickCount=4
    private val duration=tickCount*halfHour
    private val rowHeight=39.dp
    private val opened=System.currentTimeMillis()
    private var start by mutableLongStateOf(opened/halfHour*halfHour)
    private var cursor by mutableLongStateOf(opened)
    private var index by mutableIntStateOf(0)
    private var first by mutableIntStateOf(0)
    private var details by mutableStateOf(false)
    private var columns by mutableStateOf(false)
    private var groups by mutableStateOf(emptyList<ChannelGroup>())
    private data class RowKey(val start:Long,val channel:String)
    private val rows=mutableStateMapOf<RowKey,List<GridProgramme>>()
    private val rowOrder=LinkedHashSet<RowKey>()
    private var failed by mutableStateOf(false)
    private val visibleCount get()=if(columns)4 else 8
    private val visible get()=groups.drop(first).take(visibleCount)
    private val currentRows get()=visible.map { rows[RowKey(start,it.key)] }
    private val currentProgrammes get()=currentRows.getOrNull(index-first).orEmpty()
    private val selected get()=currentProgrammes.firstOrNull { cursor in it.start until it.end }
    private val selectedGroup get()=groups.getOrNull(index)

    fun setChannels(value:List<ChannelGroup>){
        groups=value
        index=value.indexOfFirst { it.broadcasts.any(playing) }.coerceAtLeast(0)
        first=index.coerceAtMost((value.size-visibleCount).coerceAtLeast(0))
    }

    private fun channel(step:Int){
        index=(index+step).coerceIn(0,groups.lastIndex.coerceAtLeast(0))
        first=first.coerceIn((index-visibleCount+1).coerceAtLeast(0),index)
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
        val code=event.keyCode
        if(code !in setOf(KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_GUIDE,KeyEvent.KEYCODE_INFO,KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_CHANNEL_UP,KeyEvent.KEYCODE_CHANNEL_DOWN))return false
        if(event.action!=KeyEvent.ACTION_DOWN)return true
        if(details){
            if(event.repeatCount==0)when(code){
                KeyEvent.KEYCODE_BACK -> details=false
                KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER -> {
                    val group=selectedGroup
                    val show=selected
                    if(group!=null && show!=null && System.currentTimeMillis() in show.start until show.end){
                        dismiss()
                        if(group.broadcasts.none(playing))tune(group.preferred)
                    }else details=false
                }
            }
            return true
        }
        when(code){
            KeyEvent.KEYCODE_BACK -> if(event.repeatCount==0)dismiss()
            KeyEvent.KEYCODE_DPAD_UP -> if(columns)time(-1) else channel(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if(columns)time(1) else channel(1)
            KeyEvent.KEYCODE_DPAD_LEFT -> if(columns)channel(-1) else time(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if(columns)channel(1) else time(1)
            KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER -> if(event.repeatCount==0 && selected!=null)details=true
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

    @Composable fun Screen(){
        val batch=visible
        val from=start
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit){
            while(true){delay(15000); now=System.currentTimeMillis()}
        }
        val prefetch=groups.drop((first-4).coerceAtLeast(0))
            .take(visibleCount+4+minOf(first,4))
        LaunchedEffect(batch,from,prefetch){
            failed=false
            val requested=(listOfNotNull(selectedGroup)+batch+prefetch).distinctBy { it.key }
            try {
                for(group in requested){
                    val key=RowKey(from,group.key)
                    if(key !in rows){
                        rows[key]=repository.guideRows(listOf(group),from,from+duration).single()
                        rowOrder.add(key)
                    }
                }
                while(rowOrder.size>256){
                    val oldest=rowOrder.firstOrNull { it.start!=from || requested.none { group -> group.key==it.channel } }
                        ?: break
                    rowOrder.remove(oldest)
                    rows.remove(oldest)
                }
            } catch(_:android.database.SQLException){failed=true}
        }
        val selected=selected
        val image by produceState<Bitmap?>(null,selected,selectedGroup){
            value=null
            val url=selected?.image.orEmpty()
            val prefs=OnePreferences.sources(context)
            if(selected!=null && prefs.getBoolean("images",true) && prefs.getBoolean("epg",true)){
                if(url.isNotBlank())value=ImageStore.load(context,listOf(url),prefs.getBoolean("cache",true))
                if(value==null && prefs.getBoolean("fallback",true)){
                    value=when(val broadcast=selectedGroup?.preferred){
                        is Broadcast.Terrestrial -> logos.load(
                            LogoKey(Medium.TDT,broadcast.channel.input,broadcast.channel.id.toString()),
                            one.tv.domain.models.Station("",broadcast.name),darkBackground=true)
                        is Broadcast.Internet -> logos.load(
                            LogoKey(Medium.IPTV,broadcast.entry.source,broadcast.entry.channel.id),
                            broadcast.entry.channel,darkBackground=true)
                        null -> null
                    }
                }
            }
        }
        val accent=Highlight.current
        Box(Modifier.fillMaxSize().background(Color.Black)){
            image?.let {
                Image(it.asImageBitmap(),null,Modifier.fillMaxWidth().height(220.dp),contentScale=ContentScale.Crop,alpha=0.25f)
                Box(Modifier.fillMaxWidth().height(220.dp).background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black))))
            }
            Column(Modifier.fillMaxSize().padding(horizontal=28.dp,vertical=14.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    Label("Guía TV",18)
                    Label(clock(now),16)
                }
                Row(Modifier.fillMaxWidth().height(130.dp).padding(top=8.dp,bottom=8.dp),
                    horizontalArrangement=Arrangement.spacedBy(24.dp)){
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){
                        Label(selected?.title ?: selectedGroup?.preferred?.name ?: "Cargando canales…",27,Paper,true)
                        val subtitle=selected?.let { "${selectedGroup?.preferred?.name.orEmpty()}  ·  ${clock(it.start)}–${clock(it.end)}" }
                        if(subtitle!=null)Label(subtitle,15,Muted)
                        if(!selected?.description.isNullOrBlank())Label(selected?.description.orEmpty(),15,Paper,false,2)
                        if(selected!=null) Metadata(selected)
                        else if(failed)Label("No se pudo leer la programación",15,Muted)
                    }
                    image?.let { Image(it.asImageBitmap(),null,Modifier.width(214.dp).fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp)),contentScale=ContentScale.Crop) }
                }
                if(columns)Columns(batch,now,accent)
                else Timeline(batch,now,accent)
            }
            if(details && selected!=null){
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.65f)),contentAlignment=Alignment.Center){
                    Column(Modifier.width(480.dp).background(Surface,RoundedCornerShape(12.dp)).padding(24.dp),
                        verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Label(selected.title,24,Paper,true,2)
                        Label("${clock(selected.start)}–${clock(selected.end)}",16,Muted)
                        Label(selected.description.ifBlank { "Sin sinopsis disponible" },16,Paper,false,8)
                        Metadata(selected)
                        Label(if(now in selected.start until selected.end)"OK · Ver en directo" else "OK · Cerrar ficha",16,accent,true)
                    }
                }
            }
        }
    }

    @Composable private fun Timeline(batch:List<ChannelGroup>,now:Long,accent:Color){
        Row(Modifier.fillMaxWidth()){
            Column(Modifier.width(66.dp)){
                val date=remember(start){DateFormat.getDateInstance(DateFormat.SHORT).format(Date(start))}
                Box(Modifier.height(30.dp),contentAlignment=Alignment.CenterStart){Label(date,12,Muted)}
                batch.forEach { group ->
                    Box(Modifier.fillMaxWidth().height(rowHeight),contentAlignment=Alignment.Center){
                        Logo(group.preferred)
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
                            Box(Modifier.offset(x=x(time))){Label(clock(time),13,Muted)}
                        }
                    }
                    batch.forEachIndexed { row,_ ->
                        Box(Modifier.fillMaxWidth().height(50.dp)){
                            val programmes=currentRows.getOrNull(row).orEmpty()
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
                                        .background(if(now in show.start until show.end)Color(0xff1d353f) else Surface,shape)
                                        .then(if(focus)Modifier.border(1.dp,accent,shape) else Modifier)
                                         .padding(horizontal=if(cell<65.dp)3.dp else 7.dp),contentAlignment=Alignment.CenterStart){
                                        if(cell>=40.dp)Label(show.title,13,Paper,focus,2)
                                        else if(cell>=15.dp)Label("…",12,Muted)
                                    }
                                }
                            }
                        }
                    }
                }
                if(now in start until start+duration && batch.isNotEmpty()){
                    Box(Modifier.offset(x=x(now)).padding(top=27.dp).width(1.dp)
                        .height(rowHeight*batch.size).background(accent.copy(alpha=.75f)))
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
            is Broadcast.Terrestrial -> ChannelBadge(logos,channel.channel,guide=true)
            is Broadcast.Internet -> {
                val entry=channel.entry
                ChannelBadge(logos,LogoKey(Medium.IPTV,entry.source,entry.channel.id),entry.channel,guide=true)
            }
        }
    }

    @Composable private fun Metadata(show:GridProgramme){
        val age=show.age.trim().lowercase(Locale.ROOT).replace("+","")
        val ageIcon=age.takeIf { it in setOf("0","7","12","16","18","tp","x","infantil") }
        val quality=show.quality.uppercase(Locale.ROOT)
        val audio=show.audio.lowercase(Locale.ROOT)
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp),verticalAlignment=Alignment.CenterVertically){
            if(ageIcon!=null) Badge(age.uppercase(Locale.ROOT),"clasificaciones/es/series-tv/alternativas/04-edades-colores-boe/$ageIcon.svg")
            else if(age.isNotBlank())Badge(age,null)
            if(show.score.isNotBlank())Label("★ ${show.score}",14)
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

    private fun clock(time:Long)=DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(time))
}
