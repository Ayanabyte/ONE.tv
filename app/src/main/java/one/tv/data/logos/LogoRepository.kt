package one.tv.data.logos

import android.content.Context
import android.net.Uri
import one.tv.domain.models.Programme
import one.tv.system.preferences.OnePreferences
import one.tv.data.cache.ImageStore

enum class Origin { MANUAL, CUSTOM, GUIDE, PLAYLIST, ASSETS }
enum class Medium { TDT, IPTV, RADIO_TDT, RADIO_IPTV }
data class LogoKey(val medium:Medium,val list:String,val channel:String){
    internal fun pref()="logo/${medium.name}/${Uri.encode(list)}/${Uri.encode(channel)}"
}
data class LogoSources(val playlist:String="",val guide:String="",val assetPath:String="",val custom:String="") {
    fun candidates(manual:String,priority:List<Origin>):List<String>{
        val asset=assetPath.takeIf {
            it.isNotBlank() && it.split('/').none { part -> part.isEmpty() || part==".." || part=="." } &&
                it.substringAfterLast('.').lowercase() in setOf("svg","png","webp","jpg","jpeg")
        }?.let { "https://raw.githubusercontent.com/Ayanabyte/OneTV-Assets/main/"+Uri.encode(it,"/") }.orEmpty()
        return priority.map { when(it){
            Origin.MANUAL -> manual
            Origin.CUSTOM -> custom
            Origin.GUIDE -> guide
            Origin.PLAYLIST -> playlist
            Origin.ASSETS -> asset
        } }.filter { it.isNotBlank() }.distinct()
    }
}
class LogoRepository(context:Context){
    private val app=context.applicationContext
    private val prefs=OnePreferences.sources(app)
    fun assign(key:LogoKey,uri:String?) {
        require(uri==null || uri.startsWith("content://") || uri.startsWith("https://"))
        prefs.edit().putString(key.pref(),uri).apply()
    }
    fun priority(order:List<Origin>){
        require(order.size==Origin.entries.size && order.toSet()==Origin.entries.toSet())
        prefs.edit().putString("logo_order",order.joinToString(","){it.name}).apply()
    }
    fun order():List<Origin>{
        val saved=prefs.getString("logo_order","").orEmpty().split(",").mapNotNull { name ->
            Origin.entries.firstOrNull { it.name==name }
        }
        return (saved+Origin.entries).distinct()
    }
    var fallbackEnabled:Boolean
        get()=prefs.getBoolean("logo_fallback",true)
        set(value){prefs.edit().putBoolean("logo_fallback",value).apply()}
    fun active():List<Origin>{
        val order=order()
        if(fallbackEnabled)return order
        val primary=order.first { it!=Origin.MANUAL && it!=Origin.CUSTOM }
        return order.filter { it==primary || it==Origin.MANUAL || it==Origin.CUSTOM }
    }
    fun candidates(key:LogoKey,values:LogoSources):List<String>{
        return values.candidates(prefs.getString(key.pref(),"").orEmpty(),active())
    }
    internal suspend fun single(key:LogoKey,origin:Origin,values:LogoSources)=ImageStore.load(app,
        values.candidates(if(origin==Origin.MANUAL)prefs.getString(key.pref(),"").orEmpty() else "",listOf(origin)),
        prefs.getBoolean("cache",true))
    internal fun playerFallback()=prefs.getBoolean("images",true) && prefs.getBoolean("player",true) && prefs.getBoolean("fallback",true)
    suspend fun logo(key:LogoKey,values:LogoSources)=ImageStore.load(app,candidates(key,values),prefs.getBoolean("cache",true))
    suspend fun programme(key:LogoKey,values:LogoSources,show:Programme,screen:String):android.graphics.Bitmap? {
        if(!prefs.getBoolean("images",true)||!prefs.getBoolean(screen,true))return null
        val fallback=if(prefs.getBoolean("fallback",true)) candidates(key,values) else emptyList()
        return ImageStore.load(app,listOf(show.thumbnail)+fallback,prefs.getBoolean("cache",true))
    }
}
