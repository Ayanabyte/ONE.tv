package one.tv

import android.content.Context
import android.media.tv.TvContract
import android.view.KeyEvent
import androidx.compose.foundation.background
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
    private val dismiss: () -> Unit
) {
    private val repository = CatalogRepository(context)
    private val logos = ChannelLogos(context)
    private var groups by mutableStateOf(emptyList<ChannelGroup>())
    private var index by mutableIntStateOf(0)

    fun view() = ComposeView(context).apply { setContent { Content() } }

    fun key(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code !in setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK)) return false
        if (event.action == KeyEvent.ACTION_DOWN) when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> index = (index - 1).coerceAtLeast(0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (index < groups.lastIndex) index++
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if(event.repeatCount==0) {
                val group = groups.getOrNull(index)
                if(group!=null){
                    dismiss()
                    if(group.broadcasts.none(playing)) tune(group.preferred)
                }
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_DOWN -> if(event.repeatCount==0) dismiss()
        }
        return true
    }

    private data class Show(val title:String,val description:String,val start:Long,val end:Long)
    private data class Window(val previous:Show?,val current:Show?,val next:Show?)

    private suspend fun schedule(channel:Broadcast,now:Long):Window? = when(channel){
        is Broadcast.Internet -> repository.io {
            fun at(time:Long): Show? {
                val entry = channel.entry
                val data = current(entry.source,entry.channel.columns(),time)
                return Show(data[2],data[3],data[0].toLongOrNull() ?: return null,
                    data[1].toLongOrNull() ?: return null)
            }
            at(now)?.let { Window(at(it.start-1),it,at(it.end)) }
        }
        is Broadcast.Terrestrial -> withContext(Dispatchers.IO){
            val uri = TvContract.buildProgramsUriForChannel(channel.channel.id,now-43200000,now+43200000)
            val columns = arrayOf(TvContract.Programs.COLUMN_TITLE,TvContract.Programs.COLUMN_SHORT_DESCRIPTION,
                TvContract.Programs.COLUMN_START_TIME_UTC_MILLIS,TvContract.Programs.COLUMN_END_TIME_UTC_MILLIS)
            val shows = context.contentResolver.query(uri,columns,null,null,null)?.use { cursor ->
                buildList {
                    while(cursor.moveToNext()) add(Show(cursor.getString(0).orEmpty(),cursor.getString(1).orEmpty(),
                        cursor.getLong(2),cursor.getLong(3)))
                }.sortedBy { it.start }
            }.orEmpty()
            val active = shows.lastOrNull { now in it.start until it.end }
            Window(shows.lastOrNull { it.end <= (active?.start ?: now) },active,
                shows.firstOrNull { it.start >= (active?.end ?: now) })
        }
    }

    @Composable fun Content(){
        LaunchedEffect(this){
            val online = try { repository.entries(one.tv.domain.models.SourceKind.TV) }
                catch(_:android.database.SQLException){ emptyList() }
            val local = terrestrial()
            val result = withContext(Dispatchers.Default){ unifyChannels(local,online) }
            index = result.indexOfFirst { it.broadcasts.any(playing) }.coerceAtLeast(0)
            groups = result
        }
        val group = groups.getOrNull(index)
        val channel = group?.broadcasts?.firstOrNull(playing) ?: group?.preferred
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        val schedule by produceState<Window?>(null,channel){
            value=null
            if(channel!=null) while(isActive){
                now=System.currentTimeMillis()
                value=try { schedule(channel,now) }
                    catch(_:SecurityException){ null }
                    catch(_:android.database.SQLException){ null }
                    catch(_:IllegalArgumentException){ null }
                delay(30000)
            }
        }
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.BottomCenter){
            Column(Modifier.fillMaxWidth().background(Color(0xf21a1a1e)).padding(horizontal=34.dp,vertical=18.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    val label=if(group?.broadcasts?.any(playing)==true) "REPRODUCIENDO" else "GUÍA EN DIRECTO"
                    Label(label,13,Accent,true)
                    Spacer(Modifier.weight(1f))
                    Label("← → Canales     OK Ver     ↓ Cerrar",13,Muted)
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    for(i in maxOf(0,index-2)..minOf(groups.lastIndex,index+2)){
                        val item=groups[i].preferred
                        Row(Modifier.weight(1f).background(if(i==index)Color(0xff303840) else Color(0xff222226))
                            .padding(8.dp),verticalAlignment=Alignment.CenterVertically){
                            when(item){
                                is Broadcast.Terrestrial -> ChannelBadge(logos,item.channel)
                                is Broadcast.Internet -> {
                                    val entry=item.entry
                                    ChannelBadge(logos,LogoKey(Medium.IPTV,entry.source,entry.channel.id),entry.channel)
                                }
                            }
                            Label(item.name,14,if(i==index)Accent else Paper,true)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp)){
                    Programme("Anterior",schedule?.previous,Modifier.weight(1f))
                    Column(Modifier.weight(2f)){
                        Programme("Ahora",schedule?.current,Modifier.fillMaxWidth())
                        schedule?.current?.let { show ->
                            val progress=((now-show.start).toFloat()/(show.end-show.start).coerceAtLeast(1L)).coerceIn(0f,1f)
                            Box(Modifier.padding(top=6.dp).fillMaxWidth().height(3.dp).background(Color.DarkGray)){
                                Box(Modifier.fillMaxWidth(progress).height(3.dp).background(Accent))
                            }
                            if(show.description.isNotBlank()) Box(Modifier.padding(top=8.dp)){
                                Label(show.description,15,Paper,false,2)
                            }
                        }
                    }
                    Programme("Siguiente",schedule?.next,Modifier.weight(1f))
                }
            }
        }
    }

    @Composable private fun Programme(label:String,show:Show?,modifier:Modifier){
        Column(modifier){
            Label(label,13,Muted)
            Label(show?.title ?: "Sin programación disponible",17,Paper,true,2)
            if(show!=null){
                val time=remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
                Label("${time.format(java.util.Date(show.start))} – ${time.format(java.util.Date(show.end))}",14,Muted)
            }
        }
    }

    companion object {
        @JvmStatic fun forTdt(host:MainActivity,channels:List<Channels.Channel>,index:Int):PlaybackGuide =
            PlaybackGuide(host,{channels},{ it is Broadcast.Terrestrial && it.index==index },
                { when(it){
                    is Broadcast.Terrestrial -> host.dashboardTune(it.index)
                    is Broadcast.Internet -> StreamActivity.openChannel(host,it.entry)
                } },host::closePlaybackGuide)
    }
}
