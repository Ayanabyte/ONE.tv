package one.tv

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import one.tv.data.cache.ImageStore
import one.tv.system.preferences.OnePreferences

/** Resolve the selected programme, respecting the configured source priority and artwork shape. */
internal object DashboardArtwork {
    suspend fun load(context:Context,repo:CatalogRepository,group:ChannelGroup,show:GridProgramme,
        landscape:Boolean,allowAlternate:Boolean):Bitmap?{
        val sources=OnePreferences.sources(context)
        val tm=TmdbSettings(context)
        val tr=TraktSettings(context)
        val cache=sources.getBoolean("cache",true)
        val episode=Tmdb.query(show)?.episode!=null
        var t:TmdbInfo?=null
        var k:TraktInfo?=null
        var triedTmdb=false
        var triedTrakt=false
        var triedRating=false
        var match:CatalogMatch?=null
        suspend fun tmdb():TmdbInfo? {
            if(!triedTmdb){triedTmdb=true;if(tm.enabled)t=Tmdb.lookup(context,show)}
            return t
        }
        suspend fun trakt():TraktInfo? {
            if(!triedTrakt){triedTrakt=true;if(tr.enabled)k=Trakt.lookup(context,show,tmdb())}
            return k
        }
        suspend fun epg(wide:Boolean):List<String>{
            // The dashboard row is always a fanart row. A poster request needs the portrait
            // role (including its manual image source/mapping), not the horizontal candidates.
            val selected=if(wide)show else try {
                repo.guideRow(group,show.start,show.end,false)
                    .firstOrNull { DashboardProgrammes.sameProgramme(show,it) }
            }catch(e:CancellationException){throw e}
            catch(_:RuntimeException){null}
            return selected?.let { listOf(it.image)+it.imageAlternatives }.orEmpty().filter(String::isNotBlank)
        }
        suspend fun shape(wide:Boolean):Bitmap? {
            if(!Tmdb.allowsGuideField(context,group,if(wide)4 else 2))return null
            val order=ArtworkPriority.chosen(context,if(!wide)"poster" else if(episode)"episode" else "fanart")
            for(source in order){
                val image=when(source){
                    "epg"->ImageStore.load(context,epg(wide),cache,landscape=wide)
                    "tmdb"->if(tm.enabled){
                        val m=tmdb()
                        val urls=if(wide)listOfNotNull(m?.still?.takeIf { episode && tm.on("still") },
                            m?.fanart?.takeIf { tm.on("fanart") })
                        else listOfNotNull(m?.poster?.takeIf { tm.on("poster") })
                        ImageStore.load(context,urls,cache,landscape=wide)
                    }else null
                    "trakt"->if(tr.enabled){
                        val m=trakt()
                        val urls=if(wide)m?.still?.takeIf { episode && tr.on("still") }.orEmpty()+
                            m?.fanart?.takeIf { tr.on("fanart") }.orEmpty()
                        else m?.seasonPosters?.takeIf { episode && tr.on("season") }.orEmpty()+
                            m?.poster?.takeIf { tr.on("poster") }.orEmpty()
                        TraktArtwork.load(context,urls,wide)
                    }else null
                    else->null
                }
                if(image!=null)return image
            }
            if(ArtworkPriority.fallback(context) && Ratings.installed(context)){
                if(!triedRating){triedRating=true;match=Ratings.resolve(context,show,t,k)}
                val url=if(wide)match?.fanart else match?.poster
                if(!url.isNullOrBlank())return ImageStore.load(context,listOf(url),cache,landscape=wide)
            }
            return null
        }
        return try{
            shape(landscape) ?: if(allowAlternate && ArtworkPriority.fallback(context))shape(!landscape) else null
        }catch(e:CancellationException){throw e}
        catch(_:RuntimeException){null}
    }
}
