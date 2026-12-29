package one.tv

import android.content.SharedPreferences

/** TV widgets use independent settings; legacy menu settings remain intact. */
internal enum class TvWidget(val title:String,val defaultEnabled:Boolean) {
    LIVE("Último canal y siguiente",true),
    RECENT("Canales recientes",true),
    OTHER_CHANNELS("Ahora en otros canales",true),
    CONTINUE("Continuar viendo",true),
    HIGHLIGHTS("Destacados en TV",true),
    FAVOURITES("Canales favoritos",false),
    NOW("Ahora en emisión",false),
    NEXT("Próximas emisiones",false),
    MOVIES("Películas de hoy",false),
    SERIES("Series de hoy",false),
    SPORTS("Deportes en directo",false),
    TONIGHT("Programación de esta noche",false),
    REMINDERS("Próximos recordatorios",false)
}

internal object TvWidgetSettings {
    fun order(prefs:SharedPreferences):List<TvWidget> =
        order(prefs.getString("tv.widgets.order","").orEmpty())
    internal fun order(saved:String):List<TvWidget> {
        val restored=saved.split('|').mapNotNull { name -> TvWidget.values().firstOrNull { it.name==name } }.distinct().toMutableList()
        // Upgrades from the embedded list get the new independent widget just after recent channels.
        if(restored.isNotEmpty() && TvWidget.OTHER_CHANNELS !in restored){
            val anchor=restored.indexOf(TvWidget.RECENT).takeIf { it>=0 } ?: restored.indexOf(TvWidget.LIVE)
            if(anchor>=0)restored.add(anchor+1,TvWidget.OTHER_CHANNELS)
        }
        return (restored+TvWidget.values()).distinct()
    }
    fun enabled(prefs:SharedPreferences,widget:TvWidget)=prefs.getBoolean("tv.widget.${widget.name}",
        if(widget==TvWidget.LIVE)prefs.getBoolean("continue",true) else widget.defaultEnabled)
    fun size(prefs:SharedPreferences,widget:TvWidget)=prefs.getString("tv.widget.size.${widget.name}","Mediano").orEmpty()
    fun height(prefs:SharedPreferences,widget:TvWidget,small:Int,medium:Int,large:Int)=
        when(size(prefs,widget)){"Pequeño"->small;"Grande"->large;else->medium}
    fun move(prefs:SharedPreferences,widget:TvWidget,delta:Int){
        val items=order(prefs).toMutableList()
        val at=items.indexOf(widget)
        if(at+delta !in items.indices)return
        java.util.Collections.swap(items,at,at+delta)
        prefs.edit().putString("tv.widgets.order",items.joinToString("|"){it.name}).apply()
    }
    fun reset(prefs:SharedPreferences){
        val edit=prefs.edit()
        prefs.all.keys.filter { it.startsWith("tv.widget") }.forEach { edit.remove(it) }
        edit.putBoolean("continue",true).apply()
    }
    fun tabs(prefs:SharedPreferences):List<String>{
        val base=prefs.getString("tabs","TV,EPG,Música,Series,Películas").orEmpty().split(',')
            .filter { it in listOf("TV","EPG","Música","Series","Películas") }.distinct().toMutableList()
        if("TV" !in base)base.add(0,"TV")
        if("EPG" !in base)base.add(base.indexOf("TV")+1,"EPG")
        return base
    }
}
