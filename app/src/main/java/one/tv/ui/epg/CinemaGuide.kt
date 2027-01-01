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

@Composable internal fun CinemaArtwork(p:GridProgramme,group:ChannelGroup?,revision:Int,repo:CatalogRepository,modifier:Modifier){
    val image=group?.let { CinemaThumbnail(p,it,revision,repo,landscape=false,detail=true) }
    Box(modifier.background(D.station),contentAlignment=Alignment.Center){
        if(image!=null)Image(image.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        else CinemaText(p.title,20,D.muted,Modifier.padding(10.px),center=true,lines=4)
    }
}

internal data class CinemaDetail(val show:GridProgramme,val warnings:List<Advisory>,val kind:String?=null)

@Composable private fun Details(s:CinemaState,repo:CatalogRepository):CinemaDetail?{
    val c=LocalContext.current
    val base=s.selected
    val group=s.group
    val info by produceState<CinemaDetail?>(null,base,group,s.revision){
        if(base==null || group==null){value=null;return@produceState}
        val initial=base.copy(image="",imageAlternatives=emptyList())
        value=CinemaDetail(initial,Ratings.combine(base.descriptors,emptyList(),true))
        delay(150)
        try {
            val posters=try { repo.readGuide {
                group.broadcasts.firstNotNullOfOrNull {
                    val (list,ch)=it.guideStation()
                    guideResolver().grid(list,ch,base.start,base.end,false)
                        .firstOrNull { it.start==base.start && it.title==base.title }
                }
            } }catch(e:CancellationException){throw e}catch(_:Exception){null}
            val urls=posters?.let { listOf(it.image)+it.imageAlternatives }.orEmpty().filter(String::isNotBlank)
            val poster=initial.copy(image=urls.firstOrNull().orEmpty(),imageAlternatives=urls.drop(1),
                description=base.description.ifBlank { posters?.description.orEmpty() },
                descriptors=base.descriptors.ifBlank { posters?.descriptors.orEmpty() },year=base.year.ifBlank { posters?.year.orEmpty() })
            val lookup=poster.copy(
                image=poster.image, imageAlternatives=(urls.drop(1)+listOf(base.image)+base.imageAlternatives).filter(String::isNotBlank).distinct())
            val local=Ratings.resolve(c,lookup,null,null)
            Ratings.report(c,lookup,local,null,null)
            value=CinemaDetail(poster.copy(age=poster.age.ifBlank { local.age }),Ratings.combine(poster.descriptors,local.levels,true))
            val tm=TmdbSettings(c)
            val tr=TraktSettings(c)
            val tvdbTask=async { TvdbArtwork.lookupMetadata(c,lookup) }
            val t=if(tm.enabled)Tmdb.lookup(c,lookup) else null
            val k=if(tr.enabled)Trakt.lookup(c,lookup,t) else null
            val resolved=Ratings.resolve(c,lookup,t,k)
            val match=if(resolved.levels.isEmpty() && local.levels.isNotEmpty() || resolved.id.isBlank() && t?.imdbId.isNullOrBlank() && k?.metadata?.imdbId.isNullOrBlank())local else resolved
            Ratings.report(c,lookup,match,t,k)
            val desc=Tmdb.allowsGuideField(c,group,1)
            val warnings=Ratings.combine(poster.descriptors,match.levels,true)
            val preliminary=MetadataPriority.enrich(c,poster,t,k,desc,local=match)
            value=CinemaDetail(preliminary.copy(age=preliminary.age.ifBlank { match.age }),warnings,t?.mediaType ?: k?.mediaType)
            val tvdb=tvdbTask.await()
            val tvdbMatch=if(tvdb?.imdbId.isNullOrBlank())match else Ratings.resolve(c,lookup,t,k,tvdb).let { if(it.id.isBlank() || it.levels.isEmpty() && match.levels.isNotEmpty())match else it }
            val enriched=MetadataPriority.enrich(c,poster,t,k,desc,tvdb,tvdbMatch)
            val show=enriched.copy(age=enriched.age.ifBlank { tvdbMatch.age })
            value=CinemaDetail(show,Ratings.combine(poster.descriptors,tvdbMatch.levels,true),t?.mediaType ?: k?.mediaType ?: tvdb?.mediaType)
            val id=tvdbMatch.id.ifBlank { t?.imdbId ?: k?.metadata?.imdbId.orEmpty() }
            if(id.isNotBlank()){
                val scores=OnlineRatings.fetch(c,id)
                if(scores.isNotBlank())value=value?.copy(show=show.copy(providerScores=scores))
            }
        }catch(e:CancellationException){throw e}
        catch(_:Exception){ /* Keep the last complete local metadata. */ }
    }
    return info
}

internal data class CinemaHeading(val title:String,val episodeLine:String)

/** Keep display metadata separate from the programme's identity and search keys. */
internal fun cinemaHeading(p:GridProgramme,kind:String?=null):CinemaHeading {
    fun norm(value:String)=ProgrammeIdentity.normalize(value)
    val categories=p.genre.split(Regex("[,;/·|]")).map(::norm).filter(String::isNotBlank).toSet()
    val generic=setOf("serie","series","serial","pelicula","peliculas","cine","programa","programas","tv","television")
    fun category(value:String):Boolean {
        val parts=value.split(Regex("[,;/]")).map(::norm).filter(String::isNotBlank)
        return parts.isEmpty() || norm(value)==norm(p.genre) || parts.all { it in categories || it in generic }
    }
    fun technical(value:String):Boolean {
        val raw=value.trim()
        val normalized=norm(raw)
        return raw.matches(Regex("[⓪⑦⑫⑯⑱]")) ||
            raw.matches(Regex("(?:19|20)\\d{2}")) ||
            normalized in setOf("tp","apta","todos los publicos","sin clasificar","nr","tv g","tv pg","tv 14","tv ma") ||
            raw.matches(Regex("(?i)(?:\\+\\s*)?(?:0|7|12|13|16|18)\\s*\\+?")) ||
            raw.matches(Regex("(?i)(?:[★⭐]\\s*)?\\d{1,2}(?:[.,]\\d+)?\\s*/\\s*10"))
    }
    fun metadata(value:String):Boolean {
        if(category(value) || value.trim().matches(Regex("[⓪⑦⑫⑯⑱]")))return true
        // Native/XMLTV subtitles can be a composite metadata banner, not an episode:
        // genre | production year | age classification | provider score.
        val fields=value.split(Regex("[|·]")).filter(String::isNotBlank)
        return fields.size>1 && fields.all { category(it) || technical(it) }
    }
    fun cleanChapter(value:String):String {
        val cleaned=value.replace(Regex("[⓪⑦⑫⑯⑱]"), "").trim()
        val fields=cleaned.split('|').map(String::trim)
        return if(fields.size>1 && fields.any(::technical))
            fields.filterNot { category(it) || technical(it) }.joinToString(" · ") else cleaned
    }
    val identity=ProgrammeIdentity.of(p)
    val rawIdentity=ProgrammeIdentity.parse(p.title,p.episode)
    val movie=kind=="movie"
    // A genuine film title may itself contain a colon or an episode number.
    var title=if(movie)p.title.trim() else identity.title.ifBlank { p.title.trim() }
    // Some XMLTV providers append category labels after a middle dot.
    val segments=title.split(" · ").toMutableList()
    while(segments.size>1 && metadata(segments.last()))segments.removeAt(segments.lastIndex)
    title=segments.joinToString(" · ").ifBlank { p.title.trim() }
    fun chapterText(raw:String):String {
        val value=cleanChapter(raw.trim())
        if(metadata(value) || norm(value)==norm(title) || norm(value)==norm(p.title))return ""
        val marked=ProgrammeIdentity.parse("Contenido "+value)
        val text=(if(marked.isSeries && marked.title=="Contenido")marked.subtitle else value).trim()
        return text.takeUnless { metadata(it) || norm(it)==norm(title) || norm(it)==norm(p.title) }.orEmpty()
    }
    if(movie)return CinemaHeading(title,"")
    val subtitleIdentity=ProgrammeIdentity.parse("Contenido "+p.subtitle)
    val season=if(identity.conflict)null else identity.season ?: subtitleIdentity.season
    val episode=if(identity.conflict)null else identity.episode ?: subtitleIdentity.episode
    val chapter=listOf(p.subtitle,rawIdentity.subtitle,identity.subtitle).map(::chapterText).firstOrNull(String::isNotBlank).orEmpty()
    return CinemaHeading(title,listOfNotNull(season?.let { "Temporada $it" },episode?.let { "Episodio $it" },
        chapter.takeIf(String::isNotBlank)).joinToString(" · "))
}

@Composable private fun CinemaInfo(info:CinemaDetail,now:Long){
    val p=info.show
    val q=Tmdb.query(p)
    val heading=cinemaHeading(p,info.kind ?: q?.type)
    val kind=when(info.kind ?: q?.type){"movie"->"PELÍCULA";"tv","show"->"SERIE";else->""}
    val scores=p.providerScores.split('·').mapNotNull { item->
        val name=listOf("IMDb","Rotten Tomatoes","Metacritic").firstOrNull { item.trim().startsWith("$it ") }
        if(name==null)null else name to item.trim().removePrefix(name).trim().substringBefore('/')
    }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.SpaceBetween){
        if(kind.isNotEmpty())CinemaText(kind,15,D.label)
        CinemaText(heading.title,D.title,Color.White,bold=true)
        if(heading.episodeLine.isNotBlank())CinemaText(heading.episodeLine,26,Color.White,lines=2)
        CinemaText(listOfNotNull(p.year,p.genre.replace(" / "," · "),D.duration((p.end-p.start)/60000))
            .filter { it.isNotBlank() && it!="null" }.joinToString(" · "),D.meta,D.amber,bold=true)
        if(scores.isNotEmpty())Row(horizontalArrangement=Arrangement.spacedBy(12.px)){
            for((name,note) in scores){
                if(name=="IMDb")Row(Modifier.height(34.px).background(Color(0xFFF5C518),RoundedCornerShape(5.px)).padding(horizontal=6.px),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.px)){
                    val icon=CinemaIcons.current[name]
                    if(icon!=null)Image(icon.asImageBitmap(),name,Modifier.size(56.px,26.px))
                    else CinemaText(name,20,Color.Black,bold=true)
                    Box(Modifier.width(1.px).height(21.px).background(Color.Black.copy(alpha=.30f)))
                    CinemaFit(note.replace('.',','),23,Modifier.width(37.px),Color.Black)
                }else Row(Modifier.height(34.px).background(D.chip,RoundedCornerShape(6.px)).padding(horizontal=9.px),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.px)){
                    val icon=CinemaIcons.current[name]
                    if(icon!=null)Image(icon.asImageBitmap(),name,Modifier.size(28.px,26.px))
                    else CinemaText(name,16,Color.White)
                    CinemaText(note.replace('.',','),20,D.description)
                }
            }
        }
        if(p.description.isNotBlank())CinemaText(p.description,D.synopsis,D.description,lines=if(heading.episodeLine.isBlank())3 else 2)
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
            if(p.metadataTvdb)Image(androidx.compose.ui.res.painterResource(R.drawable.tvdb_brand_dark),
                "TheTVDB.com",Modifier.size(86.px,32.px),contentScale=ContentScale.Fit)
        }
    }
}

@Composable internal fun CinemaScreen(s:CinemaState,info:CinemaDetail?,logos:ChannelLogos,management:CinemaManagementUi=CinemaManagementUi(),
    video:@Composable BoxScope.()->Unit){
    val context=LocalContext.current.applicationContext
    val artworkRepo=remember(context){CatalogRepository(context)}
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
                if(s.selected!=null)CinemaArtwork(s.selected!!,s.group,s.revision,artworkRepo,poster) else Box(poster.background(D.station))
                Box(Modifier.offset(D.info.px,D.top.px).size((D.videoX-D.info-40).px,D.videoH.px)){
                    if(info!=null)CinemaInfo(info,s.now)
                    else CinemaText(if(s.channels.isEmpty())"Guía TV" else "Sin programación disponible",32,D.muted)
                }
                Box(Modifier.offset(D.videoX.px,D.top.px).size(D.videoW.px,D.videoH.px).clip(RoundedCornerShape(D.radius.px))){
                    video()
                    // No live TV session: do not expose the dashboard through the preview hole.
                    if(s.live==null){
                        Box(Modifier.fillMaxSize().background(Color.Black))
                        if(OnePreferences.home(context).getBoolean("clock",true)){
                            val date=java.time.Instant.ofEpochMilli(s.now).atZone(java.time.ZoneId.systemDefault())
                            Column(Modifier.align(Alignment.TopEnd).padding(top=8.px,end=18.px)
                                .width(210.px),horizontalAlignment=Alignment.End){
                                CinemaFit(D.time(s.now),43,Modifier.fillMaxWidth(),Color.White)
                                CinemaFit(date.format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM")),20,
                                    Modifier.fillMaxWidth(),D.description,false)
                            }
                        }
                    }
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
                    CinemaTimeline(s,logos,artworkRepo,management)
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
