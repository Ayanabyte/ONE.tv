package one.tv

import android.app.AlertDialog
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

private val Paper=Color(0xFFF6F6F7)
private val Muted=Color(0xFFB6B7BD)
private val Panel=Color(0xFF171719)
private val Highlight=staticCompositionLocalOf { Color(0xFF8EDAFF) }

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
    private fun flag(key:String,default:Boolean=true)=prefs.getBoolean(key,default)
    private fun value(key:String,default:String)=prefs.getString(key,default) ?: default
    private val tabs=listOf("Inicio")+value("tabs","TV,Música,Películas,Series").split(",")
        .filter { it.isNotBlank() && flag("tab."+it) }.distinct()
    private val last=index.takeIf { it in channels.indices }
    private val accent=if(value("accent","Celeste")=="Blanco") Paper else Color(TvTheme.CYAN)

    fun view():View=ComposeView(host).apply {
        setContent {
            val scale=value("scale","100 %").substringBefore("%").trim().toFloatOrNull() ?: 100f
            val metrics=resources.displayMetrics
            val density=minOf(metrics.widthPixels/960f,metrics.heightPixels/540f)
            CompositionLocalProvider(LocalDensity provides Density(density,scale.coerceIn(80f,120f)/100f),
                Highlight provides accent) {
                MaterialTheme {
                    val initial=remember { FocusRequester() }
                    val body=remember { FocusRequester() }
                    Column(Modifier.fillMaxSize().background(Color.Black).padding(horizontal=36.dp)) {
                        Header(initial)
                        when(current){
                            "Inicio" -> Home(body)
                            "TV" -> Television(body)
                            else -> Library(body)
                        }
                    }
                    LaunchedEffect(Unit){
                        withFrameNanos { }
                        if(settingsFocus) initial.requestFocus()
                        else body.requestFocus()
                    }
                }
            }
        }
    }

    @Composable private fun Label(s:String,size:Int,color:Color=Paper,bold:Boolean=false,lines:Int=1){
        Text(s,color=color,fontSize=size.sp,lineHeight=(size*1.22f).sp,
            fontWeight=if(bold) FontWeight.SemiBold else FontWeight.Normal,
            maxLines=lines,overflow=TextOverflow.Ellipsis)
    }

    @Composable private fun Target(mod:Modifier,action:()->Unit,flat:Boolean=false,content:@Composable (Color,Boolean)->Unit){
        var focused by remember { mutableStateOf(false) }
        val zoom by animateFloatAsState(if(focused && !flat) 1.035f else 1f,tween(120),label="focus")
        val shape=RoundedCornerShape(if(flat) 7.dp else 12.dp)
        Box(mod.onFocusChanged { focused=it.isFocused }.scale(zoom).clip(shape)
            .background(if(focused) Paper else if(flat) Color.Transparent else Panel)
            .clickable(role=Role.Button,onClick=action),contentAlignment=Alignment.Center){
            content(if(focused) Color.Black else Paper,focused)
        }
    }

    @Composable private fun IconButton(icon:TvArtwork.Icon,title:String,mod:Modifier=Modifier,action:()->Unit) {
        Target(mod.size(39.dp).semantics { contentDescription=title },action,true){ _,focused ->
            AndroidView(factory={ ImageView(it) },modifier=Modifier.size(20.dp),update={
                it.setImageDrawable(TvArtwork.icon(icon,if(focused) android.graphics.Color.BLACK else TvTheme.TEXT,48))
            })
        }
    }

    @Composable private fun Header(gear:FocusRequester){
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
                            Box(Modifier.padding(horizontal=11.dp)){
                                Label(tab,16,if(focused||tab==current) ink else Muted,tab==current)
                            }
                        }
                        Box(Modifier.width(26.dp).height(2.dp).background(if(current==tab) accent else Color.Transparent))
                    }
                }
            }
            if(flag("clock",false)){
                AndroidView(factory={ c -> TextClock(c).apply {
                    format24Hour="HH:mm";format12Hour="HH:mm"
                    setTextColor(TvTheme.TEXT)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,host.resources.displayMetrics.widthPixels/48f)
                    typeface=Typeface.DEFAULT_BOLD
                }})
                Spacer(Modifier.width(10.dp))
            }
            IconButton(TvArtwork.Icon.SEARCH,"Buscar canales TDT"){search()}
            IconButton(TvArtwork.Icon.GEAR,"Ajustes",Modifier.focusRequester(gear)){host.dashboardSettings()}
        }
    }

    private fun search(){
        val edit=EditText(host).apply { hint="Nombre o número"; setSingleLine() }
        val results=ListView(host)
        val column=LinearLayout(host).apply {
            orientation=LinearLayout.VERTICAL
            addView(edit)
            addView(results,LinearLayout.LayoutParams(-1,0,1f))
        }
        val dialog=AlertDialog.Builder(host).setTitle("Buscar en la TDT").setView(column)
            .setNegativeButton("Cerrar",null).create()
        fun filter(query:String){
            val q=Catalog.norm(query)
            val hits=channels.indices.filter { Catalog.norm(channels[it].label()).contains(q) }
            results.adapter=ArrayAdapter(host,android.R.layout.simple_list_item_1,hits.map { channels[it].label() })
            results.setOnItemClickListener { _,_,i,_ -> dialog.dismiss();host.dashboardTune(hits[i]) }
            edit.setOnEditorActionListener { _,_,_ -> results.requestFocus();true }
        }
        edit.doAfterTextChanged { filter(it.toString()) }
        filter("")
        dialog.show()
        dialog.window?.setLayout(host.resources.displayMetrics.widthPixels*2/3,host.resources.displayMetrics.heightPixels*4/5)
        edit.requestFocus()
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
                            Label(c.number,14,if(on)ink else accent,true)
                            Label(c.name,15,ink,true,2)
                        }
                    }
                }
            }
        }
    }

    @Composable private fun Television(focus:FocusRequester){
        val start=last ?: 0
        val list=rememberLazyListState(start)
        Row(Modifier.fillMaxWidth().height(64.dp),verticalAlignment=Alignment.CenterVertically){
            Label("TV en directo",28,Paper,true)
            Spacer(Modifier.width(15.dp))
            Label("${channels.size} canales TDT",15,Muted)
            Spacer(Modifier.weight(1f))
            Action("IPTV",if(channels.isEmpty())Modifier.focusRequester(focus) else Modifier){StreamActivity.open(host,"TV")}
        }
        if(channels.isEmpty()){
            Spacer(Modifier.height(38.dp))
            Label(empty,18,Muted,false,3)
            Spacer(Modifier.height(20.dp))
            if(!loading) Action("Actualizar canales"){host.dashboardReload()}
            return
        }
        LazyColumn(state=list,modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp,10.dp,18.dp,32.dp),
            verticalArrangement=Arrangement.spacedBy(7.dp)){
            itemsIndexed(channels){i,c->
                val mod=if(i==start)Modifier.focusRequester(focus) else Modifier
                Target(mod.fillMaxWidth().height(55.dp),{host.dashboardTune(i)}){ ink,on ->
                    Row(Modifier.fillMaxSize().padding(horizontal=20.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.width(76.dp)){Label(c.number,17,if(on)ink else accent,true)}
                        Box(Modifier.weight(1f)){Label(c.name,18,ink,true)}
                        if(last==i)Label("Último canal",14,if(on)ink else Muted)
                    }
                }
            }
        }
    }

    @Composable private fun Library(focus:FocusRequester){
        val radio=current=="Música"
        Column(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(18.dp))
            .background(Panel).padding(32.dp),verticalArrangement=Arrangement.Center){
            Label(current,38,Paper,true)
            Spacer(Modifier.height(18.dp))
            Action(if(radio)"Radio IPTV" else "Abrir vídeo local",Modifier.focusRequester(focus)){
                StreamActivity.open(host,current)
            }
        }
    }
}
