package one.tv

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import kotlinx.coroutines.*
import one.tv.data.cache.ImageStore
import one.tv.system.preferences.OnePreferences
import one.tv.CinemaDesign as D

/** Keep the format selected in the guide settings; never stretch the wrong orientation. */
internal fun cinemaGridLandscape(format:String?)=format=="fanart"

/** Reserve space only after an actual bitmap of the chosen orientation has been decoded. */
internal fun cinemaThumbnailWidth(blockWidth:Float,imageWidth:Int,imageHeight:Int,landscape:Boolean=true):Float {
    if(blockWidth<D.thumbAt || !ImageStore.matchesArtworkFormat(imageWidth,imageHeight,landscape))return 0f
    return (D.rowH*imageWidth.toFloat()/imageHeight).coerceIn(1f,D.rowH*16f/9f)
}

/** The grid and selected programme use the same provider priorities, matching and
 * byte-bounded cache as the dashboard. The selected card has its own single slot. */
@Composable internal fun CinemaThumbnail(p:GridProgramme,group:ChannelGroup,revision:Int,repo:CatalogRepository,
    landscape:Boolean=true,detail:Boolean=false):Bitmap?{
    val c=LocalContext.current.applicationContext
    if(LocalInspectionMode.current)return null
    val prefs=OnePreferences.sources(c)
    val enabled=prefs.getBoolean("images",true) && prefs.getBoolean("epg",true) &&
        Tmdb.allowsGuideField(c,group,if(landscape)4 else 2)
    if(!enabled)return null
    val stable=DashboardArtwork.visualKey(group,p,landscape)
    val bitmap by key(stable,revision,detail,p.image,p.imageAlternatives,p.episode,p.subtitle){
        val initial=remember { DashboardArtwork.peek(group,p,landscape,grid=!detail) }
        produceState<Bitmap?>(initial){
            // Briefly debounce selection changes so fast DPAD movement doesn't
            // start remote searches for every focused programme.
            delay(if(detail)150L else 250L)
            try {
                value=DashboardArtwork.load(c,repo,group,p,landscape,detail,grid=!detail) ?: value
            }catch(e:CancellationException){throw e}
            catch(_:Exception){ /* Leave the title visible if no image can be obtained. */ }
        }
    }
    return bitmap
}
