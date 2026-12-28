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
    private val tabs=TvWidgetSettings.tabs(prefs).filter { it=="TV" || flag("tab."+it) }
    private var searching by mutableStateOf(false)
    private val last=index.takeIf { it in channels.indices }
    private val accent=when(value("accent","Amarillo")){"Blanco"->Paper;"Celeste"->Accent;else->TvGold}

    fun view():View=ComposeView(host).apply {
        setContent {
            OneTheme {
                    if(searching) SearchSheet()
                    val initial=remember { FocusRequester() }
                    val body=remember { FocusRequester() }
                    Column(Modifier.fillMaxSize().background(Color.Black).padding(horizontal=if(current=="TV")16.dp else Margin)) {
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
        Row(Modifier.fillMaxWidth().height(if(current=="TV")68.dp else 78.dp),verticalAlignment=Alignment.CenterVertically){
            if(flag("logo")){
                AndroidView(factory={ c -> ImageView(c).apply {
                    scaleType=ImageView.ScaleType.FIT_CENTER
                    setImageResource(R.drawable.one_dashboard_logo)
                }},modifier=Modifier.size(115.dp,47.dp))
                Spacer(Modifier.width(14.dp))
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
                        Box(Modifier.width(60.dp).height(3.dp).background(if(current==tab && indicator=="Línea") accent else Color.Transparent))
                    }
                }
            }
            IconButton(TvArtwork.Icon.SEARCH,"Buscar canales"){searching=true}
            IconButton(TvArtwork.Icon.GEAR,"Ajustes",Modifier.focusRequester(gear)){host.dashboardSettings()}
            if(flag("clock",true)){
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment=Alignment.End){
                    AndroidView(factory={ c -> TextClock(c).apply {
                        format24Hour="HH:mm";format12Hour="HH:mm"
                        setTextColor(Paper.toArgb())
                        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,host.resources.displayMetrics.widthPixels/49f)
                        typeface=Typeface.DEFAULT_BOLD
                    }})
                    AndroidView(factory={ c -> TextClock(c).apply {
                        format24Hour="EEE, d MMM";format12Hour="EEE, d MMM"
                        setTextColor(Muted.toArgb())
                        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,host.resources.displayMetrics.widthPixels/94f)
                    }})
                }
            }
        }
    }

    @Composable private fun SearchSheet(){
        var query by remember { mutableStateOf("") }
        val request=remember { FocusRequester() }
        val groups by produceState<List<ChannelGroup>>(emptyList(),channels){
            val online=try { catalog.entries(SourceKind.TV) }catch(_:android.database.SQLException){emptyList()}
            value=withContext(Dispatchers.Default){unifyChannels(channels,online,one.tv.system.preferences.OnePreferences.sources(host))}
        }
        val results=remember(query,groups){
            val q=Catalog.norm(query)
            groups.filter { g->Catalog.norm(g.name).contains(q) || g.broadcasts.any { b->
                b is Broadcast.Terrestrial && b.channel.number.contains(query)
            } }
        }
        Sheet("Buscar canales",{searching=false}){
            Label("Nombre o número",14,Muted)
            BasicTextField(query,{query=it},Modifier.fillMaxWidth().focusRequester(request)
                .border(1.dp,accent).padding(10.dp),textStyle=TextStyle(color=Paper,fontSize=18.sp),
                singleLine=true,cursorBrush=androidx.compose.ui.graphics.SolidColor(Paper))
            if(results.isEmpty())Label("Sin coincidencias",16,Muted)
            LazyColumn(Modifier.heightIn(max=232.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                items(results,key={it.key}){g->
                    Target(Modifier.fillMaxWidth().height(40.dp),{
                        searching=false
                        when(val b=g.preferred){
                            is Broadcast.Terrestrial->host.dashboardTune(b.index)
                            is Broadcast.Internet->StreamActivity.openChannel(host,b.entry)
                        }
                    }){ ink,_->Label(g.name,16,ink) }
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

    @Composable private fun Television(focus:FocusRequester){
        val widgets=remember { TvWidgets(host,prefs,channels,last,empty,loading,settingsFocus,accent) }
        widgets.Screen(focus)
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
