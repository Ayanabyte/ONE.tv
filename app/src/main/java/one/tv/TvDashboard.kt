package one.tv

import androidx.compose.foundation.text.BasicTextField
import one.tv.domain.models.SourceKind
import one.tv.data.logos.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import one.tv.ui.components.Sheet
import android.content.SharedPreferences
import android.graphics.Typeface
import android.view.View
import android.widget.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView

import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

import one.tv.ui.theme.*

internal class TvDashboard(
    private val host:MainActivity,
    private val prefs:SharedPreferences,
    private val current:String,
    private val channels:List<Channels.Channel>,
    private val index:Int,
    private val settingsFocus:Boolean,
    private val empty:String,
    private val loading:Boolean
) {
    private val catalog by lazy { CatalogRepository(host) }
    private val badges by lazy { ChannelLogos(host) }
    private fun flag(key:String,default:Boolean=true)=prefs.getBoolean(key,default)
    private fun value(key:String,default:String)=prefs.getString(key,default) ?: default
    private val tabs=(value("tabs","TV,Música,Películas,Series").split(",")+listOf("TV"))
        .filter { it != "Inicio" && it.isNotBlank() && (it=="TV" || flag("tab."+it)) }.distinct()
    private var searching by mutableStateOf(false)
    private val last=index.takeIf { it in channels.indices }
    private val accent=if(value("accent","Celeste")=="Blanco") Paper else Accent

    fun view():View=ComposeView(host).apply {
        setContent {
            OneTheme {
                    if(searching) SearchSheet()
                    val initial=remember { FocusRequester() }
                    val body=remember { FocusRequester() }
                    Column(Modifier.fillMaxSize().background(Color.Black).padding(horizontal=Margin)) {
                        Header(initial)
                        when(current){
                            "TV" -> Television(body)
                            else -> Library(body)
                        }
                    }
                    LaunchedEffect(Unit){
                        withFrameNanos { }
                        if(settingsFocus) initial.requestFocus()
                        else if(current!="TV") body.requestFocus()
                    }
            }
        }
    }

    @Composable private fun IconButton(icon:TvArtwork.Icon,title:String,mod:Modifier=Modifier,action:()->Unit) {
        Target(mod.size(39.dp).semantics { contentDescription=title },action,true){ _,focused ->
            AndroidView(factory={ ImageView(it) },modifier=Modifier.size(20.dp),update={
                it.setImageDrawable(TvArtwork.icon(icon,if(focused) android.graphics.Color.BLACK else Paper.toArgb(),48))
            })
        }
    }

    @Composable private fun Header(gear:FocusRequester){
        val indicator=value("indicator","Línea")
        val normal=value("menuSize","Compacto")=="Normal"
        val centered=value("alignment","Centrado")=="Centrado"
        Row(Modifier.fillMaxWidth().height(78.dp),verticalAlignment=Alignment.CenterVertically){
            if(flag("logo")){
                Text(buildAnnotatedString {
                    append("One")
                    withStyle(SpanStyle(color=accent)){append(".")}
                    append("tv")
                },fontSize=21.sp,fontWeight=FontWeight.Bold,color=Paper)
                Spacer(Modifier.width(20.dp))
            }
            Row(Modifier.weight(1f).focusGroup(),horizontalArrangement=if(centered) Arrangement.Center else Arrangement.Start){
                tabs.forEach { tab ->
                    Column(horizontalAlignment=Alignment.CenterHorizontally) {
                        Target(Modifier.height(36.dp).semantics { selected=tab==current },
                            { if(current!=tab) host.dashboardTab(tab) },true){ ink,focused ->
                            Box(Modifier.background(if(!focused && current==tab && indicator=="Fondo") Surface else Color.Transparent,RoundedCornerShape(6.dp)).padding(11.dp,4.dp)){
                                Label(tab,if(normal)17 else 16,if(!focused && tab==current && indicator=="Texto")accent else if(focused||tab==current) ink else Muted,tab==current)
                            }
                        }
                        Box(Modifier.width(26.dp).height(2.dp).background(if(current==tab && indicator=="Línea") accent else Color.Transparent))
                    }
                }
            }
            if(flag("clock",false)){
                AndroidView(factory={ c -> TextClock(c).apply {
                    format24Hour="HH:mm";format12Hour="HH:mm"
                    setTextColor(Paper.toArgb())
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,host.resources.displayMetrics.widthPixels/48f)
                    typeface=Typeface.DEFAULT_BOLD
                }})
                Spacer(Modifier.width(10.dp))
            }
            IconButton(TvArtwork.Icon.SEARCH,"Buscar canales TDT"){searching=true}
            IconButton(TvArtwork.Icon.GEAR,"Ajustes",Modifier.focusRequester(gear)){host.dashboardSettings()}
        }
    }

    @Composable private fun SearchSheet(){
        var query by remember { mutableStateOf("") }
        val request=remember { FocusRequester() }
        val labels=remember(channels){channels.map { Catalog.norm(it.label()) }}
        val results=remember(query,labels){
            val q=Catalog.norm(query)
            labels.indices.filter { labels[it].contains(q) }
        }
        Sheet("Buscar en la TDT",{searching=false}){
            Label("Nombre o número",14,Muted)
            BasicTextField(query,{query=it},Modifier.fillMaxWidth().focusRequester(request)
                .border(1.dp,accent).padding(10.dp),textStyle=TextStyle(color=Paper,fontSize=18.sp),
                singleLine=true,cursorBrush=androidx.compose.ui.graphics.SolidColor(Paper))
            if(results.isEmpty())Label("Sin coincidencias",16,Muted)
            LazyColumn(Modifier.heightIn(max=232.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                items(results){i->
                    Target(Modifier.fillMaxWidth().height(40.dp),{searching=false;host.dashboardTune(i)}){
                        ink,_->Label(channels[i].label(),16,ink)
                    }
                }
            }
        }
        LaunchedEffect(Unit){request.requestFocus()}
    }

    @Composable private fun Action(title:String,mod:Modifier=Modifier,action:()->Unit){
        Target(mod.height(44.dp),action){ ink,_ ->
            Box(Modifier.padding(horizontal=21.dp)){Label(title,16,ink,true)}
        }
    }

    @Composable private fun Signal(number:String){
        Box(Modifier.fillMaxHeight().fillMaxWidth(.39f),contentAlignment=Alignment.Center){
            Canvas(Modifier.fillMaxSize()){
                val radius=size.minDimension*.31f
                repeat(6){ i ->
                    drawCircle(accent.copy(alpha=.32f-i*.046f),radius*(1+i*.265f),center,style=Stroke(1.dp.toPx()))
                }
                drawCircle(accent,4.dp.toPx(),Offset(center.x+radius,center.y))
            }
            Label(number,if(number.length>3) 36 else 58,Paper,true)
        }
    }

    @Composable private fun Home(focus:FocusRequester){
        val showRow=flag("channels") && channels.isNotEmpty()
        val first=showRow && value("rowOrder","Destacado primero")=="Canales primero"
        val banner=value("banner","Compacto")
        val resume=last?.takeIf { flag("continue") }
        val action={ if(resume!=null) host.dashboardTune(resume) else host.dashboardTab("TV") }
        val caption=if(resume!=null)"Continuar viendo" else "Ver TV"
        val target=if(first) Modifier else Modifier.focusRequester(focus)
        if(first) Strip(focus)
        if(flag("featured") && banner!="Sin banner"){
            Row(Modifier.fillMaxWidth().height(if(banner=="Grande") 242.dp else 218.dp)
                .clip(RoundedCornerShape(18.dp)).background(Color(0xFF101012)),
                verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f).padding(start=30.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Label(if(resume!=null)"ÚLTIMO CANAL   /   TDT" else "TELEVISIÓN   /   TDT",12,accent,true)
                    Label(if(resume!=null)channels[resume].name else "TV en directo",36,Paper,true)
                    Action(caption,target,action)
                }
                Signal(resume?.let {channels[it].number.ifBlank {"TV"}} ?: "TV")
            }
        } else Action(caption,target,action)
        if(showRow && !first) Strip(null)
    }

    @Composable private fun Strip(focus:FocusRequester?){
        val width=when(value("cards","Mediano")){"Pequeño"->121;"Grande"->184;else->150}
        val start=last ?: 0
        val list=rememberLazyListState(start)
        Column(Modifier.fillMaxWidth().height(182.dp).padding(top=14.dp)){
            Label("Canales",20,Paper,true)
            LazyRow(state=list,modifier=Modifier.fillMaxWidth().focusGroup(),
                contentPadding=PaddingValues(5.dp,10.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                itemsIndexed(channels){ i,c ->
                    val mod=if(focus!=null && i==start)Modifier.focusRequester(focus) else Modifier
                    Target(mod.width(width.dp).height(102.dp),{host.dashboardTune(i)}){ ink,on ->
                        Column(Modifier.fillMaxSize().padding(13.dp),verticalArrangement=Arrangement.SpaceBetween){
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Box(Modifier.weight(1f)){Label(c.number,14,if(on)ink else accent,true)}
                                ChannelBadge(badges,c)
                            }
                            Label(c.name,15,ink,true,2)
                        }
                    }
                }
            }
        }
    }

    @Composable private fun Television(focus:FocusRequester){
        var failed by remember { mutableStateOf(false) }
        val groups by produceState<List<ChannelGroup>?>(null,channels){
            val online=try {
                catalog.entries(SourceKind.TV)
            } catch(_:android.database.SQLException){
                failed=true
                emptyList()
            }
            value=withContext(Dispatchers.Default){ unifyChannels(channels,online,one.tv.system.preferences.OnePreferences.sources(host)) }
        }
        val results=groups.orEmpty()
        Row(Modifier.fillMaxWidth().height(64.dp),verticalAlignment=Alignment.CenterVertically){
            Label("TV en directo",28,Paper,true)
            Spacer(Modifier.width(15.dp))
            if(groups!=null)Label("${results.size} canales",15,Muted)
        }
        if(results.isEmpty()){
            Spacer(Modifier.height(38.dp))
            Label(when {
                groups==null -> "Cargando canales…"
                failed -> "No se pudieron leer las listas IPTV"
                else -> empty
            },18,Muted,false,3)
            if(groups!=null && !loading){
                Spacer(Modifier.height(20.dp))
                Action("Actualizar canales",Modifier.focusRequester(focus)){host.dashboardReload()}
                LaunchedEffect(Unit){if(!settingsFocus) focus.requestFocus()}
            }
            return
        }
        val start=results.indexOfFirst { group ->
            group.broadcasts.any { it is Broadcast.Terrestrial && it.index==last }
        }.coerceAtLeast(0)
        val list=rememberLazyListState(start)
        LazyColumn(state=list,modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp,10.dp,18.dp,32.dp),
            verticalArrangement=Arrangement.spacedBy(7.dp)){
            itemsIndexed(results,key={ _,group -> group.key }) { i,group ->
                val broadcast=group.preferred
                val terrestrial=broadcast as? Broadcast.Terrestrial
                val internet=broadcast as? Broadcast.Internet
                val mod=if(i==start)Modifier.focusRequester(focus) else Modifier
                Target(mod.fillMaxWidth().height(when(value("cards","Mediano")){"Pequeño"->46;"Grande"->68;else->55}.dp),{
                    when(broadcast){
                        is Broadcast.Terrestrial -> host.dashboardTune(broadcast.index)
                        is Broadcast.Internet -> StreamActivity.openChannel(host,broadcast.entry)
                    }
                }){ ink,on ->
                    Row(Modifier.fillMaxSize().padding(horizontal=20.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.width(76.dp)){
                            Label(terrestrial?.channel?.number ?: "IPTV",17,if(on)ink else accent,true)
                        }
                        if(terrestrial!=null) ChannelBadge(badges,terrestrial.channel)
                        if(internet!=null){
                            val entry=internet.entry
                            ChannelBadge(badges,LogoKey(Medium.IPTV,entry.source,entry.channel.id),entry.channel)
                        }
                        Box(Modifier.weight(1f)){Label(group.name,18,ink,true)}
                        if(flag("continue") && i==start && last!=null && group.broadcasts.any { it is Broadcast.Terrestrial && it.index==last })
                            Label("Último canal",14,if(on)ink else Muted)
                    }
                }
                if(i==start)LaunchedEffect(Unit){
                    if(!settingsFocus) focus.requestFocus()
                }
            }
        }
    }

    @Composable private fun Library(focus:FocusRequester){
        val radio=current=="Música"
        Column(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(18.dp))
            .background(Surface).padding(32.dp),verticalArrangement=Arrangement.Center){
            Label(current,38,Paper,true)
            Spacer(Modifier.height(18.dp))
            Action(if(radio)"Radio IPTV" else "Abrir vídeo local",Modifier.focusRequester(focus)){
                StreamActivity.open(host,current)
            }
        }
    }
}
