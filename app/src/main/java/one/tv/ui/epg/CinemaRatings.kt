package one.tv

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil.*
import coil.decode.SvgDecoder
import coil.request.*
import kotlinx.coroutines.*
import one.tv.CinemaDesign as D
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

internal object CinemaRatings {
    data class Tag(val name:String,val color:Color,val file:String)
    data class Age(val name:String,val color:Color,val phrase:String,val foot:String)
    val ages=mapOf(
        "tp" to Age("TODOS LOS PÚBLICOS",Color(0xFF00CD2E),"APTO PARA TODAS LAS EDADES","Autorizado para todos los públicos"),
        "0" to Age("INFANTIL 0+",Color(0xFF00CD2E),"RECOMENDADA PARA LA PRIMERA INFANCIA","Especialmente recomendada para niños de 0 a 3 años"),
        "infantil" to Age("INFANTIL",Color(0xFFFF0080),"ESPECIALMENTE RECOMENDADA PARA LA INFANCIA","Contenido apto para público infantil y familiar"),
        "7" to Age("MAYORES DE 7 AÑOS",Color(0xFF00BDEB),"NO RECOMENDADA PARA MENORES DE 7 AÑOS","Se sugiere supervisión o acompañamiento parental"),
        "12" to Age("MAYORES DE 12 AÑOS",Color(0xFFFFDA00),"NO RECOMENDADA PARA MENORES DE 12 AÑOS","Algunos materiales pueden no ser adecuados para menores"),
        "16" to Age("MAYORES DE 16 AÑOS",Color(0xFFFF6200),"NO RECOMENDADA PARA MENORES DE 16 AÑOS","No recomendada para menores de 16 años por temática"),
        "18" to Age("MAYORES DE 18 AÑOS",Color(0xFFEF0000),"NO RECOMENDADA PARA MENORES DE 18 AÑOS","Exclusivo para mayores de 18 años / Contenido adulto"),
        "x" to Age("CONTENIDO X",Color(0xFFEF0000),"PROHIBIDA PARA MENORES DE 18 AÑOS","Contenido pornográfico o de extrema violencia")
    )
    val tags=listOf(
        Tag("VIOLENCIA",Color(0xFFF05555),"violencia"),Tag("SEXO",Color(0xFFF26AA7),"sexo"),
        Tag("ANGUSTIA",Color(0xFFAA83F2),"miedo"),Tag("LENGUAJE",Color(0xFFF7C451),"lenguaje"),
        Tag("SUSTANCIAS TÓXICAS",Color(0xFF8AD64B),"drogas"),
        Tag("DISCRIMINACIÓN",Color(0xFF61A5FA),"discriminacion"),
        Tag("CONDUCTAS IMITABLES",Color(0xFF64D6D1),"conductas-imitables")
    ).associateBy { it.file }
    data class Level(val name:String,val color:Color,val count:Int,val key:String)
    val levels=listOf(Level("NINGUNO",Color(0xFF404B5D),0,"0"),Level("LEVE",Color(0xFF00B4CF),1,"1"),
        Level("MODERADO",Color(0xFFFF9D16),2,"2"),Level("GRAVE",Color(0xFFED3048),3,"3"),
        Level("SIN DATOS",Color(0xFF404B5D),0,"sd"))
    fun level(n:Int?)=levels.getOrNull(n ?: -1) ?: levels.last()
    fun age(raw:String)=raw.lowercase().replace("+","").trim().let { if(it=="inf")"infantil" else it }
    fun group(items:List<Advisory>):List<Pair<Tag,Level>>{
        val by=items.filterNot { it.severity==0 }.groupBy { when(it.icon){
            "desnudez"->"sexo"
            "alcohol","tabaco"->"drogas"
            "apuestas"->"conductas-imitables"
            else->it.icon
        } }
        return tags.mapNotNull { (k,t)->by[k]?.let { values->t to level(values.mapNotNull { it.severity }.maxOrNull()) } }
    }
    const val pinned="e10f9f6f444e650e55f84332c7ff62221a69c2e8"
    const val root="https://cdn.jsdelivr.net/gh/Ayanabyte/OneTV-Assets@"
    val files=ages.keys.map { "edad-$it" }+tags.keys+levels.map { "intensidad-"+it.key }
    val scoreIcons=listOf("imdb","metacritic","rt-fresh","rt-rotten","rt-certified","rt-hot","rt-stale","rt-verified")
    suspend fun version():String=withContext(Dispatchers.IO){
        runCatching {
            val conn=URL("https://api.github.com/repos/Ayanabyte/OneTV-Assets/commits/main").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout=2400
                conn.readTimeout=3000
                conn.setRequestProperty("Accept","application/vnd.github.sha")
                val raw=conn.inputStream.bufferedReader().use { it.readText().trim() }
                (if(raw.startsWith("{"))JSONObject(raw).getString("sha") else raw)
                    .takeIf { it.matches(Regex("[a-f0-9]{40}")) } ?: pinned
            } finally { conn.disconnect() }
        }.getOrDefault(pinned)
    }
}

internal val CinemaIcons=staticCompositionLocalOf<Map<String,Bitmap>> { emptyMap() }
@Composable internal fun CinemaResources(scoreOnly:Boolean=false,content:@Composable ()->Unit){
    val app=LocalContext.current.applicationContext
    val icons=remember { mutableStateMapOf<String,Bitmap>() }
    LaunchedEffect(app,scoreOnly){
        val loader=ImageLoader.Builder(app).components { add(SvgDecoder.Factory()) }.build()
        try {
            suspend fun load(id:String,url:String){
                val result=loader.execute(ImageRequest.Builder(app).data(url).size(192,192).allowHardware(false)
                    .diskCachePolicy(CachePolicy.ENABLED).build())
                if(result is SuccessResult)icons[id]=result.drawable.toBitmap()
            }
            for(id in CinemaRatings.scoreIcons)load(id,"file:///android_asset/cinema/scores/$id.svg")
            if(scoreOnly)return@LaunchedEffect
            val version=async { CinemaRatings.version() }
            for(id in CinemaRatings.files)load(id,"file:///android_asset/cinema/$id.svg")
            val prefix=CinemaRatings.root+version.await()+"/"
            val paths=CinemaRatings.files.associateWith { "clasificaciones/one/epg/$it.svg" }
            for(batch in paths.entries.chunked(4))coroutineScope {
                batch.forEach { (id,path)->launch { load(id,prefix+path) } }
            }
        }finally{loader.shutdown()}
    }
    CompositionLocalProvider(CinemaIcons provides icons,content=content)
}

@Composable private fun Symbol(id:String,fallback:String,modifier:Modifier,color:Color){
    val b=CinemaIcons.current[id]
    Box(modifier,contentAlignment=Alignment.Center){
        if(b!=null)Image(b.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
        else CinemaText(fallback,14,color,bold=true)
    }
}

// Fixed widths at the guide's reference density. Even all seven advisories fit.
internal fun ageCaption(key:String):Pair<String,String> = when(key){
    "tp" -> "TODOS LOS" to "PÚBLICOS"
    "0" -> "PRIMERA" to "INFANCIA"
    "infantil" -> "PÚBLICO" to "INFANTIL"
    "x" -> "CONTENIDO" to "X"
    else -> "MAYORES" to "DE $key AÑOS"
}
internal fun ageMark(key:String)=when(key){
    "tp"->"TP"
    "0"->"0+"
    "infantil"->"INF"
    "x"->"X"
    else->"+$key"
}
private fun descriptorLines(tag:CinemaRatings.Tag):Pair<String,String?> = when(tag.file){
    "drogas" -> "SUSTANCIAS" to "TÓXICAS"
    "conductas-imitables" -> "CONDUCTAS" to "IMITABLES"
    else -> tag.name to null
}

@Composable internal fun CinemaLabels(age:String,advisories:List<Advisory>){
    val key=CinemaRatings.age(age)
    val rating=CinemaRatings.ages[key]
    val tags=CinemaRatings.group(advisories)
    Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(D.cardGap.px),
        verticalAlignment=Alignment.CenterVertically){
        if(rating!=null)Row(Modifier.fillMaxHeight().width(D.ageCardW.px).testTag("cinema-age").padding(5.px),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.px)){
            val mark=ageMark(key)
            Box(Modifier.size(50.px).background(rating.color,RoundedCornerShape(4.px))
                .semantics { contentDescription=mark },contentAlignment=Alignment.Center){
                CinemaFit(mark,if(mark.length>2)24 else 29,Modifier.fillMaxWidth().padding(horizontal=3.px),
                    if(key in setOf("7","12","tp","0"))D.ink else Color.White)
            }
            val (first,second)=ageCaption(key)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(1.px)){
                CinemaFit(first,17,Modifier.fillMaxWidth(),Color.White)
                CinemaFit(second,17,Modifier.fillMaxWidth(),Color.White)
            }
        }
        for((tag,lvl) in tags)Row(Modifier.fillMaxHeight().width(D.descriptorCardW.px).testTag("cinema-descriptor-"+tag.file).semantics { contentDescription=tag.name }.padding(horizontal=5.px,vertical=2.px),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.px)){
            Symbol(tag.file,tag.name.take(1),Modifier.size(46.px).background(tag.color),D.navy)
            Column(Modifier.weight(1f).fillMaxHeight(),verticalArrangement=Arrangement.Center){
                val (first,second)=descriptorLines(tag)
                Column(Modifier.fillMaxWidth().height(34.px),verticalArrangement=Arrangement.Center){
                    CinemaFit(first,if(second==null)18 else 14,Modifier.fillMaxWidth(),tag.color)
                    if(second!=null)CinemaFit(second,14,Modifier.fillMaxWidth(),tag.color)
                }
                CinemaFit(if(lvl.key=="sd")lvl.name else lvl.key+" · "+lvl.name,16,
                    Modifier.fillMaxWidth(),if(lvl.key=="sd")D.description else lvl.color)
                Row(Modifier.fillMaxWidth().height(7.px),horizontalArrangement=Arrangement.spacedBy(3.px)){
                    repeat(D.segments){ index->
                        Box(Modifier.weight(1f).fillMaxHeight().then(if(index<lvl.count)Modifier.background(lvl.color)
                            else Modifier.border(1.px,D.cardBorder)))
                    }
                }
            }
        }
    }
}

/** Right-hand ratings panel. All seven descriptors fit without covering the timeline. */
@Composable internal fun CinemaRatingsPanel(age:String,advisories:List<Advisory>,now:Long,showClock:Boolean){
    val key=CinemaRatings.age(age)
    val rating=CinemaRatings.ages[key]
    val tags=CinemaRatings.group(advisories)
    val compact=tags.size>5
    val height=if(compact)36 else if(tags.size==5)52 else 64
    val iconSize=if(compact)32 else 48
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(3.px)){
        Row(Modifier.fillMaxWidth().height(62.px),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(10.px)){
            if(rating!=null){
                Row(Modifier.weight(1f).testTag("cinema-age"),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(10.px)){
                    val mark=ageMark(key)
                    Box(Modifier.size(63.px,48.px).background(rating.color,RoundedCornerShape(7.px))
                        .semantics { contentDescription=mark },contentAlignment=Alignment.Center){
                        CinemaFit(mark,29,Modifier.fillMaxWidth(),if(key in setOf("7","12","tp","0"))D.ink else Color.White)
                    }
                    CinemaText(rating.name.lowercase().replaceFirstChar { it.uppercase() },23,Color.White,Modifier.weight(1f),bold=true,lines=2)
                }
            }else Spacer(Modifier.weight(1f))
            if(showClock){
                val date=java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault())
                Column(horizontalAlignment=Alignment.End){
                    CinemaText(D.time(now),42,Color.White,Modifier.testTag("cinema-clock"),bold=true)
                    CinemaText(date.format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM")),20,D.description)
                }
            }
        }
        for((tag,lvl) in tags){
            Row(Modifier.fillMaxWidth().height(height.px).testTag("cinema-descriptor-"+tag.file)
                .semantics { contentDescription=tag.name },verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(12.px)){
                Symbol(tag.file,tag.name.take(1),Modifier.size((iconSize+10).px,iconSize.px)
                    .background(tag.color,RoundedCornerShape(7.px)),D.navy)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.Center){
                    CinemaText(tag.name,if(compact)16 else 22,tag.color,bold=true)
                    CinemaText(if(lvl.key=="sd")lvl.name else lvl.key+" · "+lvl.name,if(compact)16 else 21,
                        if(lvl.key=="sd")D.description else lvl.color,bold=true)
                }
                Row(Modifier.width(216.px).height(8.px),horizontalArrangement=Arrangement.spacedBy(5.px)){
                    repeat(D.segments){index->
                        Box(Modifier.weight(1f).fillMaxHeight().background(if(index<lvl.count)lvl.color else D.progressTrack,RoundedCornerShape(5.px)))
                    }
                }
            }
        }
    }
}

/** Equal badge dimensions and original, unmodified source logos. */
@Composable internal fun ProviderScoreBadges(raw:String){
    val scores=ProviderScores.parse(raw)
    if(scores.isEmpty())return
    BoxWithConstraints(Modifier.fillMaxWidth()){
    val badgeWidth=minOf(138f,((maxWidth.value*2f)-12f*(scores.size-1)-(if(raw.split('·').any { it.trim()=="MDBList" })110f else 0f))/scores.size).coerceAtLeast(58f)
    Row(horizontalArrangement=Arrangement.spacedBy(12.px),verticalAlignment=Alignment.CenterVertically){
        for(score in scores){
            val color=when(score.source){"IMDb"->Color(0xFFF6C700);"Metacritic"->Color(0xFFFFCC33);else->Color(0xFFF5F5F5)}
            Row(Modifier.size(badgeWidth.px,36.px).background(color,RoundedCornerShape(5.px))
                .testTag("score-"+score.icon).semantics { contentDescription=score.description+" "+score.note }.padding(horizontal=6.px),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.px)){
                Symbol(score.icon,score.short,Modifier.size((badgeWidth*.44f).px,30.px),Color.Black)
                Box(Modifier.width(1.px).height(22.px).background(Color.Black.copy(alpha=.30f)))
                CinemaFit(score.note.replace('.',','),23,Modifier.weight(1f),Color.Black)
            }
        }
        if(raw.split('·').any { it.trim()=="MDBList" })CinemaText("MDBList",15,D.muted)
    }
}
}
