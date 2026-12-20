package one.tv

import android.content.SharedPreferences

internal enum class GuideBatch { Visibility, Epg, Order, Favourites, Move }

internal object GuideChannelSettings {
    fun hidden(prefs:SharedPreferences?)=prefs?.getStringSet("editor.hidden",emptySet()).orEmpty()
    fun favourites(prefs:SharedPreferences?)=prefs?.getStringSet("editor.favourites",emptySet()).orEmpty()
    fun order(prefs:SharedPreferences?,keys:List<String>){
        prefs?.edit()?.putString("editor.order",keys.joinToString("|"))?.apply()
    }
    fun toggle(set:Set<String>,key:String)=if(key in set)set-key else set+key

    fun mapping(broadcast:Broadcast,source:String):String{
        val (list,station)=broadcast.guideStation()
        return "map/$list/$source/${station[0]}"
    }

    fun blocked(broadcast:Broadcast):String{
        val (list,station)=broadcast.guideStation()
        return "map/block/$list/${station[0]}"
    }

    fun assignment(group:ChannelGroup,hit:GuideSearchHit):Map<String,String?> =
        group.broadcasts.associate { blocked(it) to null }.toMutableMap<String,String?>().apply {
            put(mapping(group.preferred,hit.source),hit.id)
            val (list,station)=group.preferred.guideStation()
            put("map/primary/$list/${station[0]}",hit.source)
        }

    fun automatic(prefs:SharedPreferences,group:ChannelGroup):Map<String,String?> = buildMap {
        for(broadcast in group.broadcasts){
            put(blocked(broadcast),null)
            val (list,station)=broadcast.guideStation()
            put("map/primary/$list/${station[0]}",null)
            val tail="/${station[0]}"
            prefs.all.keys.filter { it.startsWith("map/$list/") && it.endsWith(tail) }
                .forEach { put(it,null) }
        }
    }

    fun apply(prefs:SharedPreferences,values:Map<String,String?>){
        val edit=prefs.edit()
        values.forEach { (key,value)->if(value==null)edit.remove(key) else edit.putString(key,value) }
        edit.apply()
    }
}
