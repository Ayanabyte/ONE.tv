package one.tv

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class Advisory(val icon:String,val label:String,val severity:Int?=null,val conflict:Boolean=false)
internal object Ratings {
    private const val V1="a81541f0b3b0b3611f577c10bd360c76c75d4fa044849d4b23587b12e6f644f6"
    private fun file(c:Context)=File(c.noBackupFilesDir,"ratings-v1.sqlite")
    fun installed(c:Context)=file(c).isFile
    private val categories=mapOf(
        "violence_gore" to Advisory("violencia","Violencia"),
        "sex_nudity" to Advisory("sexo","Sexo / desnudez"),
        "profanity" to Advisory("lenguaje","Lenguaje"),
        "alcohol_drugs_smoking" to Advisory("drogas","Sustancias"),
        "frightening_intense" to Advisory("miedo","Miedo / tensión")
    )
    private val aliases=mapOf(
        "violencia" to "violencia", "violence" to "violencia", "drogas" to "drogas",
        "drogasysustanciastoxicas" to "drogas", "drugs" to "drogas", "sexo" to "sexo",
        "sex" to "sexo", "lenguaje" to "lenguaje", "profanity" to "lenguaje",
        "miedo" to "miedo", "miedooangustia" to "miedo", "fear" to "miedo",
        "desnudez" to "desnudez", "nudity" to "desnudez", "alcohol" to "alcohol",
        "tabaco" to "tabaco", "smoking" to "tabaco", "apuestas" to "apuestas",
        "gambling" to "apuestas", "compras" to "compras", "discriminacion" to "discriminacion",
        "conductasimitables" to "conductas-imitables"
    )
    private val labels=mapOf("discriminacion" to "Discriminación","conductas-imitables" to "Conductas imitables")
    fun level(n:Int?)=when(n){0->"Ninguno";1->"Leve";2->"Moderado";3->"Grave";else->"Sin datos"}
    fun combine(raw:String,local:List<Advisory>,full:Boolean):List<Advisory>{
        val items=linkedMapOf<String,Advisory>()
        for(token in raw.split('|')){
            val k=aliases[Catalog.norm(token.substringBefore(':'))] ?: continue
            val n=when(Catalog.norm(token.substringAfter(':',""))){
                "0","none","ninguno"->0
                "1","mild","leve"->1
                "2","moderate","moderado"->2
                "3","severe","grave"->3
                else->null
            }
            items[k]=Advisory(k,labels[k] ?: k.replaceFirstChar { it.uppercase() },n)
        }
        for(a in local){
            val existing=items[a.icon]
            // Explicit programme tags take precedence. Never assign a grouped score to a specific substance.
            if(existing==null)items[a.icon]=a
            else if(existing.severity==null && a.severity!=null && a.icon !in setOf("sexo","drogas") && a.severity>0)items[a.icon]=a
            else if(a.icon in setOf("sexo","drogas") && a.severity!=null && a.severity>0)items[a.label]=a
        }
        return items.values.filter { full || it.severity!=0 }.sortedByDescending { it.severity ?: 1 }
    }
    // Only the known v1 payload is opened. Do not execute SQL from arbitrary uploads.
    fun install(c:Context,input:InputStream){
        val dest=file(c)
        val tmp=File.createTempFile("ratings-", ".tmp",c.noBackupFilesDir)
        try {
            val digest=MessageDigest.getInstance("SHA-256")
            ZipInputStream(input).use { zip ->
                require(zip.nextEntry?.name=="ratings.sqlite")
                tmp.outputStream().buffered().use { out ->
                    val buf=ByteArray(65536)
                    var size=0L
                    while(true){
                        val n=zip.read(buf)
                        if(n<0)break
                        size+=n
                        require(size<=120L*1024*1024)
                        digest.update(buf,0,n)
                        out.write(buf,0,n)
                    }
                }
            }
            require(digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==V1)
            check(tmp.renameTo(dest))
        }finally{tmp.delete()}
    }

    suspend fun lookup(c:Context,show:GridProgramme,tmdb:TmdbInfo?,trakt:TraktInfo?):List<Advisory> = withContext(Dispatchers.IO){
        if(!installed(c))return@withContext emptyList()
        val q=Tmdb.query(show) ?: return@withContext emptyList()
        // v1 contains series-wide ratings only. Avoid treating them as episode-specific.
        if(q.episode!=null || show.episode.isNotBlank())return@withContext emptyList()
        val ids=listOfNotNull(tmdb?.imdbId,trakt?.metadata?.imdbId).filter { it.matches(Regex("tt[0-9]+")) }.distinct()
        if(ids.size>1)return@withContext emptyList()
        try {
            SQLiteDatabase.openDatabase(file(c).path,null,SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
                fun unique(sql:String,vararg args:String)=db.rawQuery(sql,args).use {
                    if(it.moveToFirst() && it.count==1)it.getString(0) else null
                }
                val id=ids.singleOrNull() ?: if(tmdb?.tmdbId!=null && tmdb.mediaType!=null){
                    unique("SELECT DISTINCT imdb_id FROM external_ids WHERE provider='tmdb' AND media_type=? AND external_id=? LIMIT 2",tmdb.mediaType,tmdb.tmdbId.toString())
                }else if(q.year.isNotEmpty() && q.type!=null){
                    val type=if(q.type=="movie")"('movie','tvMovie')" else "('tvSeries','tvMiniSeries')"
                    val title=Tmdb.normalize(q.title)
                    unique("SELECT imdb_id FROM titles WHERE release_year=? AND kind IN "+type+" AND (normalized_title=? OR normalized_original=?) UNION SELECT t.imdb_id FROM aliases a JOIN titles t ON t.imdb_id=a.imdb_id WHERE a.normalized_alias=? AND t.release_year=? AND t.kind IN "+type+" LIMIT 2",q.year,title,title,title,q.year)
                }else null
                if(id==null)return@use emptyList<Advisory>()
                val result=categories.toMutableMap()
                db.rawQuery("SELECT category,severity,conflict FROM ratings WHERE imdb_id=?",arrayOf(id)).use { rows ->
                    while(rows.moveToNext()){
                        val k=rows.getString(0)
                        val a=categories[k] ?: continue
                        result[k]=a.copy(severity=rows.getInt(1),conflict=rows.getInt(2)!=0)
                    }
                }
                if(result.values.any { it.severity!=null })result.values.toList() else emptyList()
            }
        }catch(_:android.database.SQLException){emptyList()}
    }
}
