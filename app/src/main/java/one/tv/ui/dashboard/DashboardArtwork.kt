package one.tv

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import one.tv.data.cache.ImageStore
import one.tv.system.preferences.OnePreferences
import java.util.concurrent.TimeUnit

/** All programme widgets use the same prioritized artwork pipeline. Only visible cards invoke it. */
internal object DashboardArtwork {
    private const val TAG="OneTvArtwork"
    private val slot=Semaphore(1)
    private val detailSlot=Semaphore(1)
    internal data class VisualKey(val group:String,val start:Long,val title:String,val landscape:Boolean)
    private data class Key(val visual:VisualKey,val revision:Long,val order:List<String>,val fallback:Boolean,val settings:List<Any>,val content:List<Any>)
    private data class Cached(val key:Key,val at:Long,val bitmap:Bitmap?,val source:String,val success:Boolean)
    // Keep a small, byte-bounded UI cache independent of lazy card lifetime. Disk
    // caching still follows the user preference, and only visible cards decode.
    private val budget=(Runtime.getRuntime().maxMemory()/12).coerceIn(6L*1024*1024,18L*1024*1024).toInt()
    private val results=object:LruCache<VisualKey,Cached>(budget){
        override fun sizeOf(key:VisualKey,value:Cached)=512+(value.bitmap?.allocationByteCount ?: 0)
    }
    // Small grid images survive scrolling independently of full-sized widget/poster artwork.
    private val gridResults=object:LruCache<VisualKey,Cached>((Runtime.getRuntime().maxMemory()/20).coerceIn(5L*1024*1024,10L*1024*1024).toInt()){
        override fun sizeOf(key:VisualKey,value:Cached)=512+(value.bitmap?.allocationByteCount ?: 0)
    }
    fun visualKey(group:ChannelGroup,show:GridProgramme,landscape:Boolean)=
        VisualKey(group.key,show.start,show.title.trim(),landscape)
    fun peek(group:ChannelGroup,show:GridProgramme,landscape:Boolean,grid:Boolean=false):Bitmap? =
        (if(grid)gridResults else results).get(visualKey(group,show,landscape))?.bitmap
    internal fun thumbnailSize(width:Int,height:Int,landscape:Boolean,grid:Boolean=false):Pair<Int,Int>{
        val maxWidth=if(grid){if(landscape)192 else 120}else if(landscape)432 else 240
        val maxHeight=if(grid){if(landscape)120 else 180}else if(landscape)270 else 360
        val scale=minOf(1f,maxWidth.toFloat()/width.coerceAtLeast(1),maxHeight.toFloat()/height.coerceAtLeast(1))
        return (width*scale).toInt().coerceAtLeast(1) to (height*scale).toInt().coerceAtLeast(1)
    }
    private fun thumbnail(bitmap:Bitmap,landscape:Boolean,grid:Boolean):Bitmap{
        val (w,h)=thumbnailSize(bitmap.width,bitmap.height,landscape,grid)
        return if(w==bitmap.width && h==bitmap.height)bitmap else Bitmap.createScaledBitmap(bitmap,w,h,true)
    }

    private data class EvidenceKey(val group:String,val start:Long,val end:Long,val title:String,val revision:Long)
    private val evidence=LruCache<EvidenceKey,List<String>>(96)
    private val traces=linkedMapOf<String,MutableList<String>>()
    @Synchronized private fun trace(key:String,message:String){
        val entries=traces.remove(key) ?: mutableListOf()
        entries.add(message.take(180))
        if(entries.size>18)entries.removeAt(0)
        traces[key]=entries
        if(traces.size>24)traces.remove(traces.keys.first())
    }
    @Synchronized fun recentDiagnostics():List<Pair<String,List<String>>> =
        traces.entries.reversed().map { it.key to it.value.toList() }
    fun clear(){results.evictAll();gridResults.evictAll();evidence.evictAll()}

    suspend fun load(context:Context,repo:CatalogRepository,group:ChannelGroup,show:GridProgramme,
        landscape:Boolean,detail:Boolean=false,grid:Boolean=false):Bitmap?=withContext(Dispatchers.IO){
            val memory=if(grid)gridResults else results
            val app=context.applicationContext
            val sources=OnePreferences.sources(app)
            val field=if(landscape)4 else 2
            val tag="${group.name.take(65)} / ${show.title.take(100)} / ${if(landscape)"fanart" else "poster"}"
                .replace(Regex("[\\r\\n]")," ")
            fun log(message:String){val safe=message.replace(Regex("[\\r\\n]")," ").take(550);Log.d(TAG,"$tag: $safe");trace(tag,safe)}
            if(!sources.getBoolean("images",true) || !Tmdb.allowsGuideField(app,group,field)){
                log("Imágenes desactivadas para este canal/formato")
                return@withContext null
            }
            val tm=TmdbSettings(app)
            val tr=TraktSettings(app)
            val tvdb=TvdbSettings(app)
            val cache=sources.getBoolean("cache",true)
            val fallback=ArtworkPriority.fallback(app)
            val identity=ProgrammeIdentity.of(show)
            val revision=GuideRowsCache.revision.value
            val configuredOrder=if(landscape)ArtworkPriority.chosen(app,"fanart")+listOf("|")+ArtworkPriority.chosen(app,"episode") else ArtworkPriority.chosen(app,"poster")
            val visual=visualKey(group,show,landscape)
            val key=Key(visual,revision,configuredOrder,fallback,
                listOf(tm.enabled,tm.language,tm.on("poster"),tm.on("fanart"),tm.on("still"),
                    tr.enabled,tr.language,tr.on("poster"),tr.on("fanart"),tr.on("still"),tr.on("season"),Ratings.installed(app),tvdb.enabled,tvdb.preferEpisode,TvdbArtwork.revision),
                listOf(show.end,show.episode,show.subtitle,show.image,show.imageAlternatives,group.broadcasts.map { it.guideStation() }))
            fun hit():Cached?=memory.get(visual)?.takeIf {
                // A background EIT import for another channel must not reload
                // already decoded, unchanged grid pictures. Failed lookups retry on revision.
                val age=System.currentTimeMillis()-it.at
                val same=it.key==key || (grid && it.success && age<10*60000L && it.key.copy(revision=revision)==key)
                same && age < (if(it.success)30*60000L else 90000L)
            }
            // A memory hit never waits behind a slow provider or another card.
            hit()?.let { log("Caché · "+it.source);return@withContext it.bitmap }
            (if(detail)detailSlot else slot).withPermit {
            hit()?.let { log("Caché · "+it.source);return@withPermit it.bitmap }
            val evidenceKey=EvidenceKey(group.key,show.start,show.end,show.title,revision)
            val previous=if(cache)evidence.get(evidenceKey).orEmpty() else emptyList()
            var lookup=try { withTimeoutOrNull(2200L){repo.programmeArtwork(group,show,landscape)} }catch(e:CancellationException){throw e}catch(e:Exception){log("EPG: "+e.javaClass.simpleName);null}
            // Keep the poster as identity evidence even when the requested picture is landscape.
            // Never stretch the poster or disable the user's per-format selection.
            val posterEvidence=if(landscape && fallback && previous.isEmpty() && lookup?.identityUrls.orEmpty().isEmpty() &&
                Tmdb.allowsGuideField(app,group,2))try { withTimeoutOrNull(1500L){repo.programmeArtwork(group,show,false)} }catch(e:CancellationException){throw e}catch(_:Exception){null} else null
            val known=(previous+lookup?.identityUrls.orEmpty()+posterEvidence?.identityUrls.orEmpty()+
                listOf(show.image)+show.imageAlternatives).filter(String::isNotBlank).distinct().take(32)
            if(cache && known.isNotEmpty())evidence.put(evidenceKey,known)
            val other=lookup?.episode ?: posterEvidence?.episode
            val resolved=(if(other!=null && ProgrammeIdentity.compatible(identity,other))
                show.copy(episode="T${other.season} E${other.episode}",subtitle=show.subtitle.ifBlank { other.subtitle }) else show)
                .copy(imageAlternatives=known)
            log("Identidad: "+(Tmdb.query(resolved)?.title ?: ProgrammeIdentity.of(resolved).title)+" · evidencias: "+known.size)
            val resolvedIdentity=ProgrammeIdentity.of(resolved)
            val episode=resolvedIdentity.hasEpisode
            val kind=if(!landscape)"poster" else if(episode)"episode" else "fanart"
            val order=ArtworkPriority.chosen(app,kind)
            var chosenSource="Sin imagen"
            var tmdb:TmdbInfo?=null
            var trakt:TraktInfo?=null
            var localMatch:CatalogMatch?=null
            suspend fun loadUrl(candidate:GuideArtworkCandidate):Bitmap?{
                for((index,url) in ProgrammeArtworkUrls.variants(candidate.url).withIndex()){
                    var attempted=false
                    val bitmap=withTimeoutOrNull(3000L){
                        ImageStore.load(app,listOf(url),cache,landscape=landscape,diagnostic={
                            attempted=true
                            log(candidate.source+(if(index>0)" (original)" else "")+" · "+it)
                        })
                    }
                    if(bitmap==null && !attempted)log(candidate.source+" · Sin respuesta a tiempo")
                    if(bitmap!=null){chosenSource=candidate.source;return bitmap}
                }
                return null
            }
            suspend fun tryUrls(urls:List<GuideArtworkCandidate>,budget:Long):Bitmap?=withTimeoutOrNull(budget){
                for(candidate in urls.distinctBy { it.url }.take(16)){
                    ensureActive()
                    loadUrl(candidate)?.let { return@withTimeoutOrNull it }
                }
                null
            }
            suspend fun epg():Bitmap?=withTimeoutOrNull(8500L){
                // An XMLTV images-only source can work even if another source supplied the schedule,
                // or the full guide's separate thumbnail switch is turned off.
                val result=lookup ?: repo.programmeArtwork(group,show,landscape).also { lookup=it }
                result.diagnostics.forEach { log(it) }
                val attached=(listOf(show.image)+show.imageAlternatives).filter(String::isNotBlank)
                    .map { GuideArtworkCandidate(it,"EPG de la programación") }
                val candidates=(result.candidates+attached).distinctBy { it.url }
                if(candidates.isEmpty())log("EPG: sin candidatos")
                tryUrls(candidates,7500L)
            }
            suspend fun fromTmdb():Bitmap? {
                if(!tm.enabled){log("TMDB desactivado");return null}
                if(if(landscape)!tm.on("fanart") && !(episode && tm.on("still")) else !tm.on("poster"))return null
                tmdb=Tmdb.lookupArtwork(app,resolved)
                val data=tmdb ?: run { log("TMDB: sin coincidencia o respuesta");return null }
                val urls=if(landscape)listOf(data.still.takeIf { episode && tm.on("still") }.orEmpty(),
                    data.fanart.takeIf { tm.on("fanart") }.orEmpty()) else listOf(data.poster)
                return tryUrls(urls.filter(String::isNotBlank).map { GuideArtworkCandidate(it,"TMDB") },5500)
            }
            suspend fun fromTrakt():Bitmap? {
                if(!tr.enabled){log("Trakt desactivado");return null}
                if(if(landscape)!tr.on("fanart") && !(episode && tr.on("still")) else !tr.on("poster") && !(episode && tr.on("season")))return null
                trakt=Trakt.lookupArtwork(app,resolved,tmdb)
                val data=trakt ?: run { log("Trakt: sin coincidencia o respuesta");return null }
                val urls=if(landscape)data.still.takeIf { episode && tr.on("still") }.orEmpty()+
                    data.fanart.takeIf { tr.on("fanart") }.orEmpty()
                else data.seasonPosters.takeIf { episode && tr.on("season") }.orEmpty()+
                    data.poster.takeIf { tr.on("poster") }.orEmpty()
                val image=TraktArtwork.load(app,urls.take(6),landscape,
                    deadlineNanos=System.nanoTime()+TimeUnit.SECONDS.toNanos(5),maxPixels=640)
                if(image!=null)chosenSource="Trakt"
                log(if(image!=null)"Trakt · Imagen válida ${image.width}x${image.height}" else "Trakt: sin imagen compatible")
                return image
            }
            suspend fun local():Bitmap? {
                if(!Ratings.installed(app))return null
                val match=localMatch ?: Ratings.resolve(app,resolved,tmdb,trakt).also { localMatch=it }
                val url=if(landscape)match.fanart else match.poster
                if(url.isBlank()){log("Base local: sin imagen");return null}
                return loadUrl(GuideArtworkCandidate(url,"Base local IMDb"))
            }
            suspend fun fromTvdb(episodeOnly:Boolean):Bitmap? {
                if(!tvdb.enabled){log("TheTVDB desactivado o sin configurar");return null}
                val kind=Tmdb.query(resolved)?.type
                if(Tmdb.query(resolved)==null)return null
                val imdb=if(kind=="movie"){
                    val direct=listOfNotNull(tmdb?.imdbId,trakt?.metadata?.imdbId).filter(String::isNotBlank).distinct().singleOrNull()
                    direct ?: if(Ratings.installed(app))withTimeoutOrNull(1400L){
                        (localMatch ?: Ratings.resolve(app,resolved,tmdb,trakt).also { localMatch=it }).id
                    }.orEmpty() else ""
                }else ""
                val image=try { TvdbArtwork.load(app,resolved,landscape,episodeOnly,imdb) }
                    catch(e:CancellationException){throw e} catch(_:Exception){null}
                if(image!=null){chosenSource="TheTVDB";log("TheTVDB · Imagen válida ${image.width}x${image.height}")}
                else log("TheTVDB: sin imagen compatible")
                return image
            }
            // Per-provider budgets: a slow provider must not consume the entire search and
            // permanently prevent later configured providers (including TheTVDB) from running.
            suspend fun attempt(source:String,limit:Long,block:suspend ()->Bitmap?):Bitmap? {
                ensureActive()
                return try {
                    withTimeoutOrNull(limit){block()}
                }catch(e:CancellationException){throw e}
                catch(e:Exception){log("$source: "+e.javaClass.simpleName);null}
            }
            suspend fun search():Bitmap? {
                for(source in order){
                    val image=when(source){
                        "epg"->attempt(source,9000L){epg()}
                        "tmdb"->attempt(source,11000L){fromTmdb()}
                        "trakt"->attempt(source,11000L){fromTrakt()}
                        "tvdb"->attempt(source,12500L){fromTvdb(episode && landscape && tvdb.preferEpisode)}
                        "local"->attempt(source,5000L){local()}
                        else->null
                    }
                    if(image!=null)return image
                }
                // A missing exact episode picture may use general fanart in its own configured order.
                if(fallback && episode && landscape){
                    for(source in ArtworkPriority.chosen(app,"fanart")){
                        val image=when(source){
                            "tvdb"->attempt(source,12500L){fromTvdb(false)}
                            else->null // Already tried EPG, TMDB, Trakt and local above.
                        }
                        if(image!=null)return image
                    }
                }
                return null
            }
            val bitmap=search()?.let { thumbnail(it,landscape,grid) }
            if(bitmap==null)log("Sin imagen válida (o tiempo de búsqueda agotado)")
            ensureActive()
            val old=memory.get(visual)
            val retained=bitmap ?: old?.bitmap
            memory.put(visual,Cached(key,System.currentTimeMillis(),retained,if(bitmap!=null)chosenSource else old?.source ?: chosenSource,bitmap!=null))
            retained
        }
    }
}
