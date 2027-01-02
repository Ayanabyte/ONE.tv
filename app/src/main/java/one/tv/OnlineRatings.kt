package one.tv

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal object OnlineRatings {
    private const val interval=23*3600000L
    private const val origin="https://api.github.com/repos/Ayanabyte/OneTV-Ratings"
    private val http=OkHttpClient.Builder().connectTimeout(10,TimeUnit.SECONDS).readTimeout(25,TimeUnit.SECONDS)
        .callTimeout(120,TimeUnit.SECONDS).followSslRedirects(false).build()
    private val syncLock=Mutex()
    private val omdbLock=Mutex()
    private val mdbLock=Mutex()
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var scheduler:Job?=null
    private fun prefs(c:Context)=c.getSharedPreferences("ratings_sync",Context.MODE_PRIVATE)
    @JvmStatic @Synchronized fun schedule(c:Context){
        if(scheduler?.isActive==true)return
        val app=c.applicationContext
        scheduler=scope.launch {
            while(isActive){
                if(prefs(app).getBoolean("auto",true) && TmdbSettings(app,"ratings").enabled)sync(app,false)
                delay(15*60000L)
            }
        }
    }
    fun automatic(c:Context)=prefs(c).getBoolean("auto",true)
    fun toggle(c:Context)=prefs(c).edit().putBoolean("auto",!automatic(c)).apply()
    fun status(c:Context)=prefs(c).getString("status",null) ?: "Pendiente de sincronizar"
    private fun github(token:String,path:String,binary:Boolean=false)=http.newCall(Request.Builder()
        .url(origin+path).header("Authorization","Bearer "+token)
        .header("Accept",if(binary)"application/octet-stream" else "application/vnd.github+json").build()).execute()

    suspend fun sync(c:Context,manual:Boolean=true):String=withContext(Dispatchers.IO){
        syncLock.withLock {
            val p=prefs(c)
            val now=System.currentTimeMillis()
            if(!manual && now-p.getLong("next",0)<0)return@withLock status(c)
            val token=TmdbSettings(c,"ratings").credential() ?: return@withLock "Introduce el token de lectura"
            val msg=try{
                val release=github(token,"/releases/latest").use {
                    check(it.isSuccessful)
                    JSONObject(it.body!!.string())
                }
                val hash=Regex("sha256=([a-f0-9]{64})").find(release.getString("body"))!!.groupValues[1]
                val assets=release.getJSONArray("assets")
                val id=(0 until assets.length()).map { assets.getJSONObject(it) }
                    .single { it.getString("name")=="ratings.zip" }.getLong("id")
                val changed=!Ratings.installed(c) || p.getString("digest","")!=hash
                if(changed){
                    github(token,"/releases/assets/"+id,true).use {
                        check(it.isSuccessful)
                        val body=it.body!!
                        require(body.contentLength()<=64L*1024*1024)
                        Ratings.install(c,body.byteStream(),hash)
                    }
                }
                p.edit().putString("digest",hash).putLong("next",now+interval).apply()
                (if(changed)"Actualizada" else "Al día")+" · "+release.optString("tag_name")
            }catch(e:CancellationException){throw e}
            catch(_:Exception){
                p.edit().putLong("next",now+3600000L).apply()
                "Error de sincronización. Revisa red, token y publicación."
            }
            p.edit().putString("status",msg).apply()
            msg
        }
    }
    internal fun scores(data:JSONObject,id:String):String{
        if(data.optString("imdbID")!=id || data.optString("Response")!="True")return ""
        val entries=data.optJSONArray("Ratings")
        val rt=(0 until (entries?.length() ?: 0)).mapNotNull { entries?.optJSONObject(it) }
            .firstOrNull { it.optString("Source")=="Rotten Tomatoes" }?.optString("Value").orEmpty()
        val imdb=data.optString("imdbRating")
        val meta=data.optString("Metascore")
        return listOfNotNull(
            imdb.toDoubleOrNull()?.takeIf { it in 0.0..10.0 }?.let { "IMDb $imdb/10" },
            rt.takeIf { it.endsWith("%") && (it.dropLast(1).toIntOrNull() ?: -1) in 0..100 }?.let { "Rotten Tomatoes $it" },
            data.optString("tomatoUserMeter").removeSuffix("%").toIntOrNull()?.takeIf { it in 0..100 }?.let { "Popcornmeter $it%" },
            meta.toIntOrNull()?.takeIf { it in 0..100 }?.let { "Metacritic $it/100" }
        ).joinToString("  ·  ")
    }
    suspend fun fetch(c:Context,id:String,checkKey:Boolean=false):String=withContext(Dispatchers.IO){
        if(!id.matches(Regex("tt[0-9]{5,12}")))return@withContext ""
        val config=TmdbSettings(c,"omdb")
        if(!config.enabled && !checkKey)return@withContext ""
        omdbLock.withLock {
            val cache=c.getSharedPreferences("omdb_cache",Context.MODE_PRIVATE)
            val now=System.currentTimeMillis()
            if(!checkKey && now-cache.getLong(id+"-at",0) in 0L until interval)
                return@withLock cache.getString(id,"").orEmpty()
            val key=config.credential() ?: return@withLock ""
            val day=now/86400000L
            val count=if(cache.getLong("day",-1)==day)cache.getInt("count",0) else 0
            if(count>=990)return@withLock ""
            cache.edit().putLong("day",day).putInt("count",count+1).apply()
            try {
                val url="https://www.omdbapi.com/".toHttpUrl().newBuilder()
                    .addQueryParameter("apikey",key).addQueryParameter("i",id).build()
                val call=http.newCall(Request.Builder().url(url).build())
                call.timeout().timeout(10,TimeUnit.SECONDS)
                val data=call.execute().use { check(it.isSuccessful);JSONObject(it.body!!.string()) }
                if(data.optString("imdbID")!=id || data.optString("Response")!="True")return@withLock ""
                val result=scores(data,id)
                cache.edit().putLong(id+"-at",now).putString(id,result).apply()
                if(checkKey)"OK" else result
            }catch(e:CancellationException){throw e}
            catch(_:Exception){""}
        }
    }

    /** Optional personal MDBList key; on-demand, bounded local cache, never a shared account. */
    suspend fun fetchCombined(c:Context,id:String,kind:String?,episode:Boolean):String=coroutineScope {
        val primary=async { fetch(c,id) }
        val supplemental=async { if(episode)"" else fetchMdb(c,id,kind) }
        val first=primary.await()
        val second=supplemental.await()
        if(second.isBlank())first else ProviderScores.merge(first,second)
    }
    suspend fun fetchMdb(c:Context,id:String,kind:String?,checkKey:Boolean=false):String=withContext(Dispatchers.IO){
        val media=when(kind){"movie"->"movie";"tv","show","series"->"show";else->return@withContext ""}
        if(!id.matches(Regex("tt[0-9]{5,12}")))return@withContext ""
        val settings=TmdbSettings(c,"mdblist")
        if(!settings.enabled && !checkKey)return@withContext ""
        val key=settings.credential() ?: return@withContext ""
        mdbLock.withLock {
            val cache=c.getSharedPreferences("mdblist_cache",Context.MODE_PRIVATE)
            val now=System.currentTimeMillis()
            val cacheId="$media/$id"
            val expired=cache.all.filter { (k,v)->k.endsWith("-at") && v is Long && now-v>=7*86400000L }.keys
            if(expired.isNotEmpty())cache.edit().apply { for(k in expired){remove(k);remove(k.removeSuffix("-at"))} }.apply()
            if(!checkKey && now-cache.getLong(cacheId+"-at",0) in 0L until 48*3600000L)
                return@withLock cache.getString(cacheId,"").orEmpty()
            if(now<cache.getLong("pause",0))return@withLock ""
            val day=now/86400000L
            val count=if(cache.getLong("day",-1)==day)cache.getInt("count",0) else 0
            if(count>=990)return@withLock ""
            cache.edit().putLong("day",day).putInt("count",count+1).apply()
            try {
                val url="https://api.mdblist.com/".toHttpUrl().newBuilder()
                    .addPathSegments("imdb/$media/$id").addQueryParameter("apikey",key).build()
                val call=http.newCall(Request.Builder().url(url).build())
                call.timeout().timeout(8,TimeUnit.SECONDS)
                val data=call.execute().use {
                    if(it.code==429){
                        val wait=it.header("Retry-After")?.toLongOrNull()?.coerceIn(60L,86400L) ?: 3600L
                        cache.edit().putLong("pause",now+wait*1000L).apply()
                        return@withLock ""
                    }
                    check(it.isSuccessful)
                    JSONObject(it.body!!.string())
                }
                if(data.optString("imdbid")!=id && data.optString("imdb_id")!=id)return@withLock ""
                val result=ProviderScores.mdbList(data,id)
                cache.edit().putLong(cacheId+"-at",now).putString(cacheId,result).apply()
                if(checkKey)"OK" else result
            }catch(e:CancellationException){throw e}
            catch(_:Exception){""}
        }
    }
}
