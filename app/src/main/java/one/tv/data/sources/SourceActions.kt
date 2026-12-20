package one.tv

internal class SourceActions(private val repository:CatalogRepository){
    suspend fun save(kind:Int,id:String,name:String,address:String)=repository.io {
        update(kind,id,name,address,null)
    }
    suspend fun addNative()=repository.io { NativeGuideStore.add(this) }
    suspend fun rename(id:String,name:String)=repository.io {
        db.execSQL("UPDATE sources SET name=? WHERE id=?",arrayOf<Any>(name,id))
    }
    suspend fun delete(id:String)=repository.io {
        db.beginTransaction()
        try {
            remove(id)
            db.delete("sources","id=?",arrayOf(id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        GuideRowsCache.invalidate()
    }
    suspend fun embedded(id:String,title:String,address:String)=repository.io {
        val source=rows("SELECT id FROM sources WHERE k=2 AND url=?",address).firstOrNull()?.get(0)
            ?: update(2,"","$title · EPG",address,null)
        prefs.edit().putString("guide$id",source).apply()
    }
    suspend fun ranked(kind:Int,field:Int)=repository.io {
        val names=rows("SELECT id,name FROM sources WHERE k=?",kind.toString()).associate { it[0] to it[1] }
        order(kind,field).map { it to names[it].orEmpty() }
    }
    suspend fun associations(id:String,channel:Array<String>)=repository.io {
        val title=current(id,channel,System.currentTimeMillis())[2]
        val names=rows("SELECT id,name FROM sources WHERE k=2").associate { it[0] to it[1] }
        title to order(2,-1).map { it to (names[it].orEmpty()+" · "+match(id,channel,it)) }
    }
}
