package one.tv

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import one.tv.data.cache.ImageStore
import one.tv.system.preferences.OnePreferences

/** Dashboard artwork is deliberately lightweight: serialized EPG images, no metadata searches. */
internal object DashboardArtwork {
    private val slot=Semaphore(1)

    suspend fun load(context:Context,repo:CatalogRepository,group:ChannelGroup,show:GridProgramme,
        landscape:Boolean,allowAlternate:Boolean):Bitmap?=slot.withPermit {
        withTimeoutOrNull(8000){
            val sources=OnePreferences.sources(context)
            val cache=sources.getBoolean("cache",true)
            suspend fun shape(wide:Boolean):Bitmap? {
                if(!Tmdb.allowsGuideField(context,group,if(wide)4 else 2))return null
                val selected=if(wide)show else repo.guideRow(group,show.start,show.end,false)
                    .firstOrNull { DashboardProgrammes.sameProgramme(show,it) }
                val urls=selected?.let { listOf(it.image)+it.imageAlternatives }.orEmpty()
                    .filter(String::isNotBlank).distinct().take(3)
                return ImageStore.load(context,urls,cache,landscape=wide)
            }
            try {
                shape(landscape) ?: if(allowAlternate && ArtworkPriority.fallback(context))shape(!landscape) else null
            }catch(e:CancellationException){throw e}
            catch(_:RuntimeException){null}
        }
    }
}
