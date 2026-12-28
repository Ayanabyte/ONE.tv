package one.tv

import android.content.SharedPreferences
import android.util.LruCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Short time windows only. The imported programmes remain in SQLite. */
internal object GuideRowsCache {
    data class Key(val channels:List<List<String>>,val start:Long,val end:Long,val revision:Long,val landscape:Boolean?=null)

    private val cache=object:LruCache<Key,List<GridProgramme>>(6*1024*1024){
        override fun sizeOf(key:Key,value:List<GridProgramme>):Int = 4096+value.sumOf {
            288+2*(it.title.length+it.description.length+it.image.length+it.imageAlternatives.sumOf { url -> url.length+24 }+it.age.length+it.score.length+
                it.quality.length+it.audio.length+it.accessibility.length+it.subtitle.length+
                it.episode.length+it.genre.length+it.year.length+it.country.length+it.credits.length+it.descriptors.length)
        }
    }
    private val version=MutableStateFlow(0L)
    val revision=version.asStateFlow()

    private val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        if(key==null || key=="images" || key=="epg" || key=="epg_artwork" || key.startsWith("fanart") || key.startsWith("on") ||
            key.startsWith("map/") || key.startsWith("guide") || key.startsWith("thumb") ||
            key.startsWith("fill") || key.startsWith("auto") || key.startsWith("2rank") ||
            (key.length>2 && key[0] in '0'..'4' && key[1]=='/')) invalidate()
    }
    private var observed:SharedPreferences?=null
    @Synchronized fun observe(prefs:SharedPreferences){
        if(observed===prefs)return
        observed?.unregisterOnSharedPreferenceChangeListener(listener)
        observed=prefs
        prefs.registerOnSharedPreferenceChangeListener(listener)
        invalidate()
    }

    @JvmStatic fun invalidate(){
        version.update { it+1 }
        cache.evictAll()
    }

    fun key(group:ChannelGroup,start:Long,end:Long,landscape:Boolean?=null)=Key(group.broadcasts.map {
        val (list,station)=it.guideStation()
        listOf(list)+station.take(3)
    },start,end,revision.value,landscape)

    operator fun get(key:Key)=cache.get(key)

    fun put(key:Key,rows:List<GridProgramme>){
        if(rows.isNotEmpty() && key.revision==revision.value)cache.put(key,rows)
    }
}

