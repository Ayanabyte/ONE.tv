package one.tv

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

internal data class NativeProgramme(val start:Long,val end:Long,val title:String,val description:String)
internal data class NativeStation(val id:String,val name:String,val programmes:List<NativeProgramme>)

/** A local guide source, never fetched as a network URL. */
internal object NativeGuideStore {
    const val URL="native://tdt"
    private const val INIT="nativeEpgInitialized"
    private const val DAY=86_400_000L

    fun id(catalog:Catalog):String?=catalog.rows(
        "SELECT id FROM sources WHERE k=2 AND url=?",URL).firstOrNull()?.first()

    fun wantsRead(catalog:Catalog):Boolean {
        val existing=id(catalog)
        return if(existing==null) !catalog.prefs.getBoolean(INIT,false) else catalog.flag("on"+existing)
    }

    // Must run inside a transaction, to serialize creation with imports/deletion.
    private fun create(c:Catalog):String {
        id(c)?.let { return it }
        val values=ContentValues().apply {
            put("k",2);put("name","EPG nativo (DVB-T/T2)");put("url",URL)
            put("stamp",0L);put("status","Pendiente de sintonización");put("embedded","")
        }
        val id=c.db.insertOrThrow("sources",null,values).toString()
        c.prefs.edit().putBoolean(INIT,true).apply()
        return id
    }

    fun add(c:Catalog):String {
        c.db.beginTransaction()
        val source=try {
            val result=create(c)
            c.db.setTransactionSuccessful()
            result
        }finally{c.db.endTransaction()}
        c.prefs.edit().putBoolean("on"+source,true).apply()
        GuideRowsCache.invalidate()
        return source
    }

    fun save(c:Catalog,stations:List<NativeStation>,now:Long):Int {
        if(stations.none { it.programmes.isNotEmpty() })return 0
        var saved=0
        c.db.beginTransaction()
        try {
            if(!wantsRead(c))return 0
            val source=id(c)?:create(c)
            for(station in stations){
                val events=station.programmes.filter {
                    it.title.isNotBlank() && TclNativeEpgProbe.validInterval(it.start,it.end,now)
                }.distinctBy { it.start }.sortedBy { it.start }
                if(events.isEmpty())continue
                c.db.execSQL("INSERT OR REPLACE INTO channels VALUES(?,?,?,?,?,?)",
                    arrayOf<Any>(source,station.id,station.name,"","",""))
                // Replace data within the returned interval only. Preserve later
                // cached programmes when a broadcast temporarily supplies a shorter guide.
                c.db.delete("shows","s=? AND id=? AND a<? AND b>?",
                    arrayOf(source,station.id,events.maxOf { it.end }.toString(),events.first().start.toString()))
                for(event in events){
                    c.db.execSQL("INSERT OR REPLACE INTO shows VALUES(?,?,?,?,?,?,?,?)",
                        arrayOf<Any>(source,station.id,event.start,event.end,event.title,event.description,"",""))
                    saved++
                }
            }
            if(saved>0){
                c.db.delete("shows","s=? AND b<?",arrayOf(source,(now-2*DAY).toString()))
                c.db.execSQL("UPDATE sources SET stamp=?,status=? WHERE id=?",
                    arrayOf<Any>(now,"Correcta · TDT",source))
            }
            c.db.setTransactionSuccessful()
        }finally{c.db.endTransaction()}
        if(saved>0)GuideRowsCache.invalidate()
        return saved
    }
}
