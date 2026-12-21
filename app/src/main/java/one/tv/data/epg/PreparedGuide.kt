package one.tv

import android.content.ContentValues
import org.json.JSONArray
import java.util.Calendar

internal fun guideDay(time:Long,offset:Int=0):Long=Calendar.getInstance().apply {
    timeInMillis=time
    set(Calendar.HOUR_OF_DAY,0)
    set(Calendar.MINUTE,0)
    set(Calendar.SECOND,0)
    set(Calendar.MILLISECOND,0)
    add(Calendar.DATE,offset)
}.timeInMillis

internal class PreparedGuide(private val catalog:Catalog){
    fun revision():String{
        val state="artwork-v7|"+catalog.rows("SELECT id,k,stamp FROM sources WHERE k IN (0,2) ORDER BY id")
            .joinToString("|"){it.joinToString(":")}+catalog.prefs.all.toSortedMap().entries.joinToString("|")
        return java.security.MessageDigest.getInstance("SHA-256").digest(state.toByteArray())
            .joinToString(""){ "%02x".format(it.toInt() and 255) }
    }

    fun day(group:ChannelGroup,day:Long,revision:String):List<GridProgramme>{
        val channel=JSONArray(group.broadcasts.map {
            val (list,station)=it.guideStation()
            JSONArray(listOf(list)+station.take(3))
        }).toString()
        val cached=catalog.rows("SELECT payload FROM prepared_epg WHERE channel=? AND day=? AND revision=?",
            channel,day.toString(),revision).firstOrNull()?.first()
        if(cached!=null)try {
            val array=JSONArray(cached)
            return List(array.length()){deserialize(array.getJSONArray(it))}
        }catch(_:org.json.JSONException){ }
        val end=guideDay(day,1)
        val result=mutableListOf<GridProgramme>()
        for(broadcast in group.broadcasts){
            val (list,station)=broadcast.guideStation()
            for(programme in catalog.grid(list,station,day,end)){
                if(result.none { it.start<programme.end && it.end>programme.start })result.add(programme)
            }
        }
        result.sortBy { it.start }
        val data=ContentValues().apply {
            put("channel",channel)
            put("day",day)
            put("revision",revision)
            put("payload",JSONArray(result.map(::serialize)).toString())
        }
        catalog.db.insertWithOnConflict("prepared_epg",null,data,android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
        return result
    }

    fun raw(group:ChannelGroup,start:Long,end:Long)=group.broadcasts.firstNotNullOfOrNull {
        val (list,station)=it.guideStation()
        catalog.grid(list,station,start,end).takeIf { programmes -> programmes.isNotEmpty() }
    }.orEmpty()

    fun prune(now:Long){
        catalog.db.delete("prepared_epg","day<? OR day>=?",arrayOf(guideDay(now).toString(),guideDay(now,2).toString()))
    }

    private fun serialize(p:GridProgramme)=JSONArray(listOf(p.start,p.end,p.title,p.description,p.image,p.age,
        p.score,p.quality,p.audio,p.accessibility,p.subtitle,p.episode,p.genre,p.year,p.country,p.credits,p.descriptors,JSONArray(p.imageAlternatives)))

    private fun deserialize(a:JSONArray)=GridProgramme(a.getLong(0),a.getLong(1),a.getString(2),a.getString(3),
        a.getString(4),a.getString(5),a.getString(6),a.getString(7),a.getString(8),a.getString(9),a.getString(10),
        a.getString(11),a.getString(12),a.getString(13),a.getString(14),a.getString(15),a.getString(16),a.optJSONArray(17)?.let { urls -> List(urls.length()){urls.getString(it)} }.orEmpty())
}

