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
    private data class Key(val group:String,val start:Long,val end:Long,val title:String,val episode:String,
        val landscape:Boolean,val revision:Long,val order:List<String>,val fallback:Boolean,val settings:List<Any>)
    private data class Cached(val at:Long,val bitmap:Bitmap?,val source:String)
    // A small bounded cache also deduplicates Directo, Otros canales and Destacados showing the same programme.
    private val results=object:LruCache<Key,Cached>(6*1024*1024){
        override fun sizeOf(key:Key,value:Cached)=512+(value.bitmap?.allocationByteCount ?: 0)
    }

    fun clear(){results.evictAll()}

    suspend fun load(context:Context,repo:CatalogRepository,group:ChannelGroup,show:GridProgramme,
        landscape:Boolean):Bitmap?=slot.withPermit {
        withContext(Dispatchers.IO){
            val app=context.applicationContext
            val sources=OnePreferences.sources(app)
            val field=if(landscape)4 else 2
            val tag="${group.name.take(65)} / ${show.title.take(100)} / ${if(landscape)"fanart" else "poster"}"
                .replace(Regex("[\\r\\n]")," ")
            fun log(message:String){Log.d(TAG,"$tag: ${message.replace(Regex("[\\r\\n]")," ").take(550)}")}
            if(!sources.getBoolean("images",true) || !Tmdb.allowsGuideField(app,group,field)){
                log("Imágenes desactivadas para este canal/formato")
                return@withContext null
            }
            val tm=TmdbSettings(app)
            val tr=TraktSettings(app)
            val tvdb=TvdbSettings(app)
            val cache=sources.getBoolean("cache",true)
            var lookup:GuideArtworkLookup?=null
            val identity=ProgrammeIdentity.of(show)
            // Enrich a season-only schedule using a matching, overlapping artwork-feed transmission.
            if(identity.isSeries && !identity.hasEpisode && !identity.conflict){
                lookup=withTimeoutOrNull(2500L){repo.programmeArtwork(group,show,landscape)}
            }
            val other=lookup?.episode
            val resolved=if(other!=null && ProgrammeIdentity.compatible(identity,other))
                show.copy(episode="T${other.season} E${other.episode}",subtitle=show.subtitle.ifBlank { other.subtitle }) else show
            val resolvedIdentity=ProgrammeIdentity.of(resolved)
            val episode=resolvedIdentity.hasEpisode
            val kind=if(!landscape)"poster" else if(episode)"episode" else "fanart"
            val order=ArtworkPriority.chosen(app,kind)
            val fallback=ArtworkPriority.fallback(app)
            val key=Key(group.key,show.start,show.end,show.title,resolved.episode+"|"+resolved.subtitle,landscape,GuideRowsCache.revision.value,order,fallback,
                listOf(tm.enabled,tm.language,tm.on("poster"),tm.on("fanart"),tm.on("still"),
                    tr.enabled,tr.language,tr.on("poster"),tr.on("fanart"),tr.on("still"),tr.on("season"),Ratings.installed(app),tvdb.enabled,tvdb.preferEpisode,TvdbArtwork.revision))
            if(cache)results.get(key)?.let {
                val duration=if(it.bitmap==null)90000L else 30*60000L
                if(System.currentTimeMillis()-it.at<duration){log("Caché · "+it.source);return@withContext it.bitmap}
            }
            var chosenSource="Sin imagen"
            var tmdb:TmdbInfo?=null
            var trakt:TraktInfo?=null
            suspend fun loadUrl(candidate:GuideArtworkCandidate):Bitmap?{
                var attempted=false
                val bitmap=withTimeoutOrNull(4200){
                    ImageStore.load(app,listOf(candidate.url),cache,landscape=landscape,diagnostic={
                        attempted=true
                        log(candidate.source+" · "+it)
                    })
                }
                if(bitmap==null && !attempted)log(candidate.source+" · Sin respuesta a tiempo")
                if(bitmap!=null)chosenSource=candidate.source
                return bitmap
            }
            suspend fun tryUrls(urls:List<GuideArtworkCandidate>,budget:Long):Bitmap?=withTimeoutOrNull(budget){
                for(candidate in urls.distinctBy { it.url }.take(16)){
                    ensureActive()
                    loadUrl(candidate)?.let { return@withTimeoutOrNull it }
                }
                null
            }
            suspend fun epg():Bitmap?=withTimeoutOrNull(12500){
                // An XMLTV images-only source can work even if another source supplied the schedule,
                // or the full guide's separate thumbnail switch is turned off.
                val result=lookup ?: repo.programmeArtwork(group,show,landscape).also { lookup=it }
                result.diagnostics.forEach { log(it) }
                val attached=if(landscape)(listOf(show.image)+show.imageAlternatives).filter(String::isNotBlank)
                    .map { GuideArtworkCandidate(it,"EPG de la programación") } else emptyList()
                val candidates=(result.candidates+attached).distinctBy { it.url }
                if(candidates.isEmpty())log("EPG: sin candidatos")
                tryUrls(candidates,11500)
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
                if(!fallback || !Ratings.installed(app))return null
                val match=Ratings.resolve(app,show,tmdb,trakt)
                val url=if(landscape)match.fanart else match.poster
                if(url.isBlank()){log("Base local: sin imagen");return null}
                return loadUrl(GuideArtworkCandidate(url,"Base local IMDb"))
            }
            suspend fun fromTvdb(episodeOnly:Boolean):Bitmap? {
                if(!tvdb.enabled || Tmdb.query(resolved)?.type!="tv")return null
                val image=try { TvdbArtwork.load(app,resolved,landscape,episodeOnly) }
                    catch(e:CancellationException){throw e} catch(_:Exception){null}
                if(image!=null){chosenSource="TheTVDB";log("TheTVDB · Imagen válida ${image.width}x${image.height}")}
                return image
            }
            val bitmap=withTimeoutOrNull(28000){
                // Optional exact-episode preference; never use an arbitrary still for an unknown episode.
                if(fallback && landscape && tvdb.preferEpisode && (episode || resolvedIdentity.subtitle.isNotBlank())){
                    fromTvdb(true)?.let { return@withTimeoutOrNull it }
                }
                for(source in order){
                    ensureActive()
                    val image=try{
                        when(source){"epg"->epg();"tmdb"->fromTmdb();"trakt"->fromTrakt();else->null}
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){log("$source: "+e.javaClass.simpleName);null}
                    if(image!=null)return@withTimeoutOrNull image
                }
                if(fallback){fromTvdb(false)?.let { return@withTimeoutOrNull it }}
                try{local()}catch(e:CancellationException){throw e}
                catch(e:Exception){log("Base local: "+e.javaClass.simpleName);null}
            }
            if(bitmap==null)log("Sin imagen válida (o tiempo de búsqueda agotado)")
            ensureActive()
            if(cache)results.put(key,Cached(System.currentTimeMillis(),bitmap,chosenSource))
            bitmap
        }
    }
}
