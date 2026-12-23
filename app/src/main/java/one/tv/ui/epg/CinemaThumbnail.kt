package one.tv

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import one.tv.data.cache.ImageStore
import one.tv.system.preferences.OnePreferences
import one.tv.CinemaDesign as D

/** Reserve space only after an actual bitmap has been decoded. */
internal fun cinemaThumbnailWidth(blockWidth:Float,imageWidth:Int,imageHeight:Int):Float {
    if(blockWidth<D.thumbAt || imageWidth<=0 || imageHeight<=0)return 0f
    return (D.rowH*imageWidth.toFloat()/imageHeight).coerceIn(1f,D.rowH*16f/9f)
}

// Do not launch an unbounded number of requests when the guide opens.
private val thumbnailSlots=Semaphore(3)

@Composable internal fun CinemaThumbnail(p:GridProgramme,group:ChannelGroup,repo:CatalogRepository?,revision:Int):Bitmap?{
    val c=LocalContext.current.applicationContext
    if(LocalInspectionMode.current)return null
    val bitmap by key(p,group.key,revision){
        produceState<Bitmap?>(null){
            val prefs=OnePreferences.sources(c)
            if(!prefs.getBoolean("images",true) || !prefs.getBoolean("epg",true))return@produceState
            try {
                value=thumbnailSlots.withPermit {
                    loadCinemaThumbnail(c,repo,p,group)
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){ /* No image: keep the full cell available for the title. */ }
        }
    }
    return bitmap
}

private suspend fun loadCinemaThumbnail(c:Context,repo:CatalogRepository?,p:GridProgramme,g:ChannelGroup):Bitmap?{
    val prefs=OnePreferences.sources(c)
    val cache=prefs.getBoolean("cache",true)
    val wideAllowed=Tmdb.allowsGuideField(c,g,4)
    val posterAllowed=Tmdb.allowsGuideField(c,g,2)
    val sources=ArtworkPriority.chosen(c,if(Tmdb.query(p)?.episode!=null)"episode" else "fanart")
    val fallback=ArtworkPriority.fallback(c)
    val urls=(listOf(p.image)+p.imageAlternatives).filter(String::isNotBlank).distinct()
    val tm=TmdbSettings(c)
    val tr=TraktSettings(c)
    val episode=Tmdb.query(p)?.episode!=null
    var movie:TmdbInfo?=null
    var trakt:TraktInfo?=null
    var tmTried=false
    var trTried=false
    suspend fun tmInfo():TmdbInfo?{
        if(!tmTried){
            tmTried=true
            if(tm.enabled)movie=withTimeoutOrNull(10000L){Tmdb.lookup(c,p)}
        }
        return movie
    }
    suspend fun trInfo():TraktInfo?{
        if(!trTried){
            trTried=true
            if(tr.enabled)trakt=withTimeoutOrNull(10000L){Trakt.lookup(c,p,movie)}
        }
        return trakt
    }
    suspend fun images(list:List<String>,wide:Boolean):Bitmap?{
        for(url in list.filter(String::isNotBlank).distinct().take(8)){
            val loaded=withTimeoutOrNull(8000L){
                if(Trakt.imageUrl(url).isNotBlank())TraktArtwork.load(c,listOf(url),wide)
                else ImageStore.load(c,listOf(url),cache,landscape=wide)
            }
            if(loaded!=null){
                return withContext(Dispatchers.Default){
                    val ratio=minOf(1f,256f/maxOf(loaded.width,loaded.height))
                    if(ratio==1f)loaded else Bitmap.createScaledBitmap(loaded,
                        (loaded.width*ratio).toInt().coerceAtLeast(1),(loaded.height*ratio).toInt().coerceAtLeast(1),true)
                }
            }
        }
        return null
    }
    if(wideAllowed){
        for(source in sources){
            val bitmap=when(source){
                "epg"->images(urls,true)
                "tmdb"->tmInfo()?.let { data->images(listOf(
                    data.still.takeIf { episode && tm.on("still") }.orEmpty(),
                    data.fanart.takeIf { tm.on("fanart") }.orEmpty()),true) }
                "trakt"->trInfo()?.let { data->images(
                    data.still.takeIf { episode && tr.on("still") }.orEmpty()+
                        data.fanart.takeIf { tr.on("fanart") }.orEmpty(),true) }
                else->null
            }
            if(bitmap!=null)return bitmap
        }
        if(fallback){
            val match=Ratings.resolve(c,p,movie,trakt)
            images(listOf(match.fanart),true)?.let { return it }
        }
    }
    // A real poster is preferable to a blank thumbnail when fallback is enabled.
    // Preserve its portrait aspect ratio and use the programme's configured poster source.
    if(!fallback || !posterAllowed)return null
    for(source in ArtworkPriority.chosen(c,"poster")){
        val bitmap=when(source){
            "epg"->{
                val poster=repo?.readGuide {
                    g.broadcasts.firstNotNullOfOrNull {
                        val (id,ch)=it.guideStation()
                        guideResolver().grid(id,ch,p.start,p.end,false)
                            .firstOrNull { it.start==p.start && it.title==p.title }
                    }
                }
                images(poster?.let { listOf(it.image)+it.imageAlternatives }.orEmpty(),false)
            }
            "tmdb"->tmInfo()?.let { if(tm.on("poster"))images(listOf(it.poster),false) else null }
            "trakt"->trInfo()?.let {
                images(it.seasonPosters.takeIf { episode && tr.on("season") }.orEmpty()+
                    it.poster.takeIf { tr.on("poster") }.orEmpty(),false)
            }
            else->null
        }
        if(bitmap!=null)return bitmap
    }
    return images(listOf(Ratings.resolve(c,p,movie,trakt).poster),false)
}
