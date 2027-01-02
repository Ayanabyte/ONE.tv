package one.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import java.time.*
import one.tv.domain.models.Entry
import one.tv.domain.models.Station

internal fun cinemaSample():CinemaState {
    val start=LocalDate.of(2026,12,23).atTime(22,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    fun show(a:Int,b:Int,title:String)=GridProgramme(start+a*60000L,start+b*60000L,title,"","","","","","","")
    val channels=listOf("La 1","La 2","Antena 3","Cuatro","Telecinco","laSexta").mapIndexed { i,name->
        val id=(i+1).toString()
        ChannelGroup(id,listOf(Broadcast.Internet(Entry("demo","",Station(id,name),""))))
    }
    val movie=show(0,148,"Origen").copy(year="2010",genre="Ciencia ficción / Thriller",age="12",
        description="Dom Cobb roba secretos del subconsciente mientras sus víctimas sueñan. Para recuperar su vida deberá implantar una idea en la mente de otra persona.",
        descriptors="violencia:2|miedo:2|lenguaje:1|drogas:1",
        providerScores="IMDb 8.8/10 · Rotten Tomatoes 87% · Popcornmeter 91% · Metacritic 74/100")
    return CinemaState(now=start+45*60000L,start=start,channels=channels,focus=3,live=channels[3].preferred,rows=mapOf(
        "1" to listOf(show(0,60,"La Revuelta"),show(60,150,"Cine · Campeones")),
        "2" to listOf(show(0,30,"Cifras y letras"),show(30,90,"Documentos TV"),show(90,150,"La noche temática")),
        "3" to listOf(show(0,60,"El Hormiguero"),show(60,150,"Tu cara me suena")),
        "4" to listOf(movie,show(148,185,"Avance")),
        "5" to listOf(show(0,150,"La isla de las tentaciones")),
        "6" to listOf(show(0,30,"El intermedio"),show(30,90,"Lo de Évole"),show(90,150,"El Objetivo"))))
}

@Preview(name="ONE.tv · 22:45",widthDp=960,heightDp=540,showBackground=true,backgroundColor=0xFF000000)
@Composable internal fun CinemaPreview(){
    val c=LocalContext.current
    val s=remember { cinemaSample() }
    val p=requireNotNull(s.selected)
    val icons=remember {
        (CinemaRatings.files+CinemaRatings.scoreIcons).associateWith { id->
            val bitmap=android.graphics.Bitmap.createBitmap(160,160,android.graphics.Bitmap.Config.ARGB_8888)
            c.assets.open(if(id in CinemaRatings.scoreIcons)"cinema/scores/$id.svg" else "cinema/$id.svg").use {
                com.caverock.androidsvg.SVG.getFromInputStream(it).renderToCanvas(android.graphics.Canvas(bitmap))
            }
            bitmap
        }
    }
    CompositionLocalProvider(CinemaIcons provides icons){
        CinemaScreen(s,CinemaDetail(p,Ratings.combine(p.descriptors,emptyList(),true),"movie"),ChannelLogos(c)){
            Box(Modifier.fillMaxSize().background(CinemaDesign.station))
        }
    }
}
