package one.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Personal history only, never populated with example programmes or streaming services. */
internal data class LocalResume(val uri:String,val title:String,val section:String,val position:Long,val duration:Long)
internal data class TvReminder(val group:String,val start:Long,val title:String,val station:String)
internal object TvHistory {
    private fun prefs(c:Context)=c.getSharedPreferences("tv_history",Context.MODE_PRIVATE)
    private fun read(c:Context,key:String):List<JSONObject> = try {
        val a=JSONArray(prefs(c).getString(key,"[]"))
        List(a.length()){a.optJSONObject(it)}.filterNotNull()
    }catch(_:Exception){emptyList()}
    private fun write(c:Context,key:String,items:List<JSONObject>){
        val a=JSONArray()
        items.forEach { a.put(it) }
        prefs(c).edit().putString(key,a.toString()).apply()
    }
    @JvmStatic @Synchronized fun tunedTdt(c:Context,input:String,id:Long)=tuned(c,"tdt/$input/$id")
    @Synchronized fun tunedIptv(c:Context,source:String,id:String)=tuned(c,"iptv/$source/$id")
    private fun tuned(c:Context,id:String){
        val old=recent(c)
        if(old.firstOrNull()==id)return
        write(c,"recent",(listOf(id)+old.filterNot { it==id }).take(40).map { JSONObject().put("id",it) })
    }
    fun recent(c:Context)=read(c,"recent").map { it.optString("id") }.filter(String::isNotBlank)
    fun local(c:Context)=read(c,"local").mapNotNull {
        val uri=it.optString("uri")
        val section=it.optString("section")
        val position=it.optLong("position")
        val duration=it.optLong("duration")
        if(!uri.startsWith("content://") || section !in listOf("Series","Películas") || position<=0 || duration<=position)null
        else LocalResume(uri,it.optString("title"),section,position,duration)
    }
    @Synchronized fun saveLocal(c:Context,item:LocalResume){
        if(!item.uri.startsWith("content://") || item.duration<=0)return
        val old=local(c).filterNot { it.uri==item.uri }
        val next=if(item.position>=1000L && item.duration-item.position>5000L)listOf(item)+old else old
        write(c,"local",next.take(24).map { JSONObject().put("uri",it.uri).put("title",it.title)
            .put("section",it.section).put("position",it.position).put("duration",it.duration) })
    }
    fun reminders(c:Context,now:Long=System.currentTimeMillis())=read(c,"reminders").mapNotNull {
        if(it.optLong("start")<=now)null else TvReminder(it.optString("group"),it.optLong("start"),it.optString("title"),it.optString("station"))
    }.sortedBy { it.start }
    @Synchronized fun reminder(c:Context,item:TvReminder,enabled:Boolean){
        val old=reminders(c).filterNot { it.group==item.group && it.start==item.start }
        val next=if(enabled)old+item else old
        write(c,"reminders",next.sortedBy { it.start }.take(100).map {
            JSONObject().put("group",it.group).put("start",it.start).put("title",it.title).put("station",it.station)
        })
    }
}
