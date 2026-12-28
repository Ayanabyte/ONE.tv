package one.tv

import android.graphics.Rect
import android.view.KeyEvent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.tv.material3.Text
import kotlinx.coroutines.*
import one.tv.data.cache.ImageStore
import one.tv.system.preferences.OnePreferences
import one.tv.CinemaDesign as D
import kotlin.math.roundToInt

internal const val cinemaChoice="Cinematográfica"

@Composable internal fun CinemaText(value:String,size:Int,color:Color,modifier:Modifier=Modifier,bold:Boolean=false,
    center:Boolean=false,lines:Int=1){
    Text(value,modifier,color=color,fontFamily=D.font,fontWeight=if(bold)FontWeight.Bold else FontWeight.Normal,
        fontSize=size.typeSize,lineHeight=(size*0.57f).sp,maxLines=lines,overflow=TextOverflow.Ellipsis,
        textAlign=if(center)TextAlign.Center else TextAlign.Start)
}

// Condensed labels share a baseline even with all seven categories present.
@Composable internal fun CinemaFit(value:String,size:Int,modifier:Modifier,color:Color,bold:Boolean=true){
    val fontSize=size.typeSize
    val paint=remember(bold){android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
        typeface=android.graphics.Typeface.create("sans-serif-condensed",if(bold)1 else 0)
    }}
    Canvas(modifier.height((size+3).px)){
        paint.color=color.toArgb()
        paint.textSize=fontSize.toPx()
        paint.textScaleX=1f
        paint.textScaleX=minOf(1f,(this.size.width-2).coerceAtLeast(1f)/paint.measureText(value).coerceAtLeast(1f))
        drawContext.canvas.nativeCanvas.drawText(value,(this.size.width-paint.measureText(value))/2,
            (this.size.height-paint.ascent()-paint.descent())/2,paint)
    }
}

@Composable internal fun CinemaArtwork(p:GridProgramme,wide:Boolean,modifier:Modifier){
    val context=LocalContext.current
    val urls=(listOf(p.image)+p.imageAlternatives).filter(String::isNotBlank)
    val image by key(urls,wide){
        produceState<android.graphics.Bitmap?>(null){
            if(urls.isEmpty())return@produceState
            val prefs=OnePreferences.sources(context)
            if(prefs.getBoolean("images",true) && prefs.getBoolean("epg",true)){
                val cache=prefs.getBoolean("cache",true)
                for(url in urls){
                    val bitmap=if(Trakt.imageUrl(url).isNotBlank())TraktArtwork.load(context,listOf(url),wide)
                        else ImageStore.load(context,listOf(url),cache,landscape=wide)
                    if(bitmap!=null){value=bitmap;break}
                }
            }
        }
    }
    Box(modifier.background(D.station),contentAlignment=Alignment.Center){
        val b=image
        if(b!=null)Image(b.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        else if(!wide)CinemaText(p.title,20,D.muted,Modifier.padding(10.px),center=true,lines=4)
    }
}

internal data class CinemaDetail(val show:GridProgramme,val warnings:List<Advisory>,val kind:String?=null)

@Composable private fun Details(s:CinemaState,repo:CatalogRepository):CinemaDetail?{
    val c=LocalContext.current
    val base=s.selected
    val group=s.group
    val info by produceState<CinemaDetail?>(null,base,group,s.revision){
        delay(150)
        if(base==null || group==null){value=null;return@produceState}
        val initial=base.copy(image="",imageAlternatives=emptyList())
        value=CinemaDetail(initial,Ratings.combine(base.descriptors,emptyList(),true))
        try {
            val posters=repo.readGuide {
                group.broadcasts.firstNotNullOfOrNull {
                    val (list,ch)=it.guideStation()
                    guideResolver().grid(list,ch,base.start,base.end,false)
                        .firstOrNull { it.start==base.start && it.title==base.title }
                }
            }
            val urls=posters?.let { listOf(it.image)+it.imageAlternatives }.orEmpty().filter(String::isNotBlank)
            val poster=initial.copy(image=urls.firstOrNull().orEmpty(),imageAlternatives=urls.drop(1))
            val lookup=base.copy(year=base.year.ifBlank { posters?.year.orEmpty() },
                image=poster.image, imageAlternatives=(urls.drop(1)+listOf(base.image)+base.imageAlternatives).filter(String::isNotBlank).distinct())
            val local=Ratings.resolve(c,lookup,null,null)
            Ratings.report(c,lookup,local,null,null)
            value=CinemaDetail(poster.copy(age=poster.age.ifBlank { local.age }),Ratings.combine(base.descriptors,local.levels,true))
            val tm=TmdbSettings(c)
            val tr=TraktSettings(c)
            val t=if(tm.enabled)Tmdb.lookup(c,lookup) else null
            val k=if(tr.enabled)Trakt.lookup(c,lookup,t) else null
            val resolved=Ratings.resolve(c,lookup,t,k)
            val match=if(resolved.id.isBlank() && t?.imdbId.isNullOrBlank() && k?.metadata?.imdbId.isNullOrBlank())local else resolved
            Ratings.report(c,lookup,match,t,k)
            val desc=Tmdb.allowsGuideField(c,group,1)
            val enriched=MetadataPriority.enrich(c,poster,t,k,desc)
            val allowed=Tmdb.allowsGuideField(c,group,2)
            val images=buildList<String>{
                for(source in ArtworkPriority.chosen(c,"poster")){
                    when(source){
                        "epg"->addAll(urls)
                        "tmdb"->if(allowed && tm.on("poster"))add(t?.poster.orEmpty())
                        "trakt"->if(allowed && k!=null){
                            if(tr.on("season") && Tmdb.query(base)?.episode!=null)addAll(k.seasonPosters)
                            if(tr.on("poster"))addAll(k.poster)
                        }
                    }
                }
                if(allowed && ArtworkPriority.fallback(c))add(match.poster)
            }.filter(String::isNotBlank).distinct()
            val show=enriched.copy(image=images.firstOrNull().orEmpty(),imageAlternatives=images.drop(1),
                age=enriched.age.ifBlank { match.age })
            val warnings=Ratings.combine(base.descriptors,match.levels,true)
            value=CinemaDetail(show,warnings,t?.mediaType ?: k?.mediaType)
            val id=match.id.ifBlank { t?.imdbId ?: k?.metadata?.imdbId.orEmpty() }
            if(id.isNotBlank()){
                val scores=OnlineRatings.fetch(c,id)
                if(scores.isNotBlank())value=value?.copy(show=show.copy(providerScores=scores))
            }
        }catch(e:CancellationException){throw e}
        catch(_:Exception){ /* Keep the last complete local metadata. */ }
    }
    return info
}

@Composable private fun CinemaInfo(info:CinemaDetail,now:Long){
    val p=info.show
    val q=Tmdb.query(p)
    val kind=when(info.kind ?: q?.type){"movie"->"PELÍCULA";"tv","show"->"SERIE";else->""}
    val scores=p.providerScores.split('·').mapNotNull { item->
        val name=listOf("IMDb","Rotten Tomatoes","Metacritic").firstOrNull { item.trim().startsWith("$it ") }
        if(name==null)null else name to item.trim().removePrefix(name).trim().substringBefore('/')
    }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.SpaceBetween){
        if(kind.isNotEmpty())CinemaText(kind,15,D.label)
        CinemaText(listOf(p.title,p.subtitle).filter(String::isNotBlank).distinct().joinToString(" · "),D.title,Color.White,bold=true)
        CinemaText(listOfNotNull(p.year,p.genre.replace(" / "," · "),q?.season?.let{"T$it"},q?.episode?.let{"E$it"},
            p.episode.takeIf { q?.episode==null },D.duration((p.end-p.start)/60000))
            .filter { it.isNotBlank() && it!="null" }.joinToString(" · "),D.meta,D.amber,bold=true)
        if(scores.isNotEmpty())Row(horizontalArrangement=Arrangement.spacedBy(12.px)){
            for((name,note) in scores)Row(Modifier.height(34.px).background(D.chip,RoundedCornerShape(6.px)).padding(horizontal=9.px),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.px)){
                val icon=CinemaIcons.current[name]
                if(icon!=null)Image(icon.asImageBitmap(),name,Modifier.size(if(name=="IMDb")56.px else 28.px,26.px))
                else CinemaText(name,16,Color.White)
                CinemaText(note.replace('.',','),20,D.description)
            }
        }
        if(p.description.isNotBlank())CinemaText(p.description,D.synopsis,D.description,lines=3)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.px)){
            CinemaText(D.time(p.start)+" – "+D.time(p.end),D.meta,D.amber,bold=true)
            Box(Modifier.size(D.progress.px,D.progressH.px).background(D.progressTrack)){
                val fraction=((now-p.start).toFloat()/(p.end-p.start).coerceAtLeast(1)).coerceIn(0f,1f)
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(D.cyan))
            }
            CinemaText(when{
                now>=p.end->"Finalizado"
                now<p.start->"Empieza en "+D.duration((p.start-now+59999)/60000)
                else->"Quedan "+D.duration((p.end-now+59999)/60000)
            },18,D.muted)
        }
    }
}

@Composable internal fun CinemaScreen(s:CinemaState,info:CinemaDetail?,logos:ChannelLogos,management:CinemaManagementUi=CinemaManagementUi(),
    video:@Composable BoxScope.()->Unit){
    BoxWithConstraints(Modifier.fillMaxSize()){
        val scale=minOf(constraints.maxWidth/960f,constraints.maxHeight/540f)
        CompositionLocalProvider(LocalDensity provides Density(scale,1f)){
            Box(Modifier.size(960.dp,540.dp).align(Alignment.Center).drawBehind {
                val window=Path().apply { addRoundRect(RoundRect(androidx.compose.ui.geometry.Rect(
                    D.videoX.px.toPx(),D.top.px.toPx(),(D.width-D.margin).px.toPx(),(D.top+D.videoH).px.toPx()),
                    CornerRadius(D.radius.px.toPx()))) }
                clipPath(window,ClipOp.Difference){ drawRect(Color.Black) }
            }){
                val poster=Modifier.offset(D.margin.px,D.top.px).size(D.poster.px,D.posterH.px).clip(RoundedCornerShape(D.radius.px))
                if(info!=null)CinemaArtwork(info.show,false,poster) else Box(poster.background(D.station))
                Box(Modifier.offset(D.info.px,D.top.px).size((D.videoX-D.info-40).px,D.videoH.px)){
                    if(info!=null)CinemaInfo(info,s.now)
                    else CinemaText(if(s.channels.isEmpty())"Guía TV" else "Sin programación disponible",32,D.muted)
                }
                Box(Modifier.offset(D.videoX.px,D.top.px).size(D.videoW.px,D.videoH.px).clip(RoundedCornerShape(D.radius.px))){
                    video()
                    Row(Modifier.padding(12.px).background(D.red,RoundedCornerShape(15.px)).padding(horizontal=10.px,vertical=4.px),
                        verticalAlignment=Alignment.CenterVertically){
                        CinemaText(if(s.live!=null)"●  EN DIRECTO" else "VISTA PREVIA",15,Color.White,bold=true)
                    }
                    s.live?.let { b->Box(Modifier.align(Alignment.TopEnd).padding(10.px).size(83.px,45.px)){
                        CinemaLogo(logos,b,s.revision)
                    } }
                }
                if(info!=null)Box(Modifier.offset(D.info.px,D.labels.px).size((D.width-D.margin-D.info).px,D.labelH.px)){
                    CinemaLabels(info.show.age,info.warnings)
                }
                Box(Modifier.offset(D.margin.px,D.grid.px)){
                    CinemaTimeline(s,logos,management)
                }
                if(management.hint.isNotBlank()){
                    Box(Modifier.offset(D.margin.px,0.px).width((D.width-2*D.margin).px).height(D.top.px),
                        contentAlignment=Alignment.Center){
                        CinemaText(management.hint,22,Color.White,bold=true)
                    }
                }
            }
        }
    }
}

internal class CinemaGuide(private val context:android.content.Context,private val repo:CatalogRepository,
    private val logos:ChannelLogos,private val playing:(Broadcast)->Boolean,private val tune:(Broadcast)->Unit,
    private val dismiss:()->Unit,private val preview:(Rect?)->Unit,private val edited:(Broadcast)->Unit){
    private val store=androidx.lifecycle.ViewModelStore()
    private val model=androidx.lifecycle.ViewModelProvider(store,object:androidx.lifecycle.ViewModelProvider.Factory{
        @Suppress("UNCHECKED_CAST")
        override fun <T:androidx.lifecycle.ViewModel> create(modelClass:Class<T>):T=CinemaGuideViewModel(repo) as T
    })[CinemaGuideViewModel::class.java]
    private var held=false
    private var detail:CinemaDetail?=null
    private var scope:CoroutineScope?=null
    private val management=CinemaChannelManagement(context,repo,model,edited){
        model.state.value.selected?.let { cinemaDialog(context,detail?.show?.takeIf { show->show.start==it.start && show.title==it.title } ?: it) }
    }
    fun setChannels(groups:List<ChannelGroup>,changed:Broadcast?=null){
        if(changed!=null)logos.invalidateLogos()
        management.setChannels(groups,groups.firstNotNullOfOrNull { it.broadcasts.firstOrNull(playing) },changed)
    }
    fun key(e:KeyEvent):Boolean{
        if(management.editor.open){
            if(e.action==KeyEvent.ACTION_UP)held=false
            return management.editor.key(e)
        }
        if(management.batchActive)return management.batchKey(e)
        val s=model.state.value
        val code=e.keyCode
        if(code==KeyEvent.KEYCODE_ENTER || code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_NUMPAD_ENTER){
            if(e.action==KeyEvent.ACTION_DOWN){
                if(e.repeatCount==0)held=true
                else if(held && e.eventTime-e.downTime>=500L){
                    held=false
                    management.openMenu()
                }
            }
            if(e.action==KeyEvent.ACTION_UP && held){
                held=false
                if(e.isCanceled)return true
                if(e.eventTime-e.downTime>=500){management.openMenu();return true}
                val g=s.group ?: return true
                val p=s.selected
                if(p==null || System.currentTimeMillis() in p.start until p.end){
                    dismiss()
                    if(g.broadcasts.none(playing))tune(g.preferred)
                }else scope?.launch { cinemaAction(context,repo,g,p,detail?.takeIf { it.show.start==p.start && it.show.title==p.title }?.show ?: p,dismiss) }
            }
            return true
        }
        if(e.action!=KeyEvent.ACTION_DOWN)return true
        when(code){
            KeyEvent.KEYCODE_BACK->dismiss()
            KeyEvent.KEYCODE_DPAD_LEFT->model.horizontal(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT->model.horizontal(1)
            KeyEvent.KEYCODE_DPAD_UP->model.vertical(-1)
            KeyEvent.KEYCODE_DPAD_DOWN->model.vertical(1)
            KeyEvent.KEYCODE_GUIDE->model.home()
            KeyEvent.KEYCODE_MENU->if(e.repeatCount==0)management.openMenu()
            KeyEvent.KEYCODE_INFO->s.selected?.let { cinemaDialog(context,it) }
            else->return false
        }
        return true
    }
    @Composable fun Screen(){
        val s by model.state.collectAsState()
        NativeProviderGuide.Watch(context,s.group?.broadcasts.orEmpty().filterIsInstance<Broadcast.Terrestrial>().map { it.channel })
        val coroutineScope=rememberCoroutineScope()
        DisposableEffect(this){scope=coroutineScope;onDispose {scope=null;preview(null);store.clear()}}
        val info=Details(s,repo)
        SideEffect { detail=info }
        CinemaResources {
            CinemaScreen(s,info,logos,management.ui(s)){
                var last by remember { mutableStateOf<Rect?>(null) }
                Box(Modifier.fillMaxSize().onGloballyPositioned {
                    val origin=it.positionInWindow()
                    val x=origin.x.roundToInt()
                    val y=origin.y.roundToInt()
                    val rect=Rect(x,y,x+it.size.width,y+it.size.height)
                    if(last!=rect){ last=rect;preview(rect) }
                })
            }
        }
        management.Content()
    }
}
