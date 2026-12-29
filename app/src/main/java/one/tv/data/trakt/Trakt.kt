package one.tv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.LruCache
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class TraktTokens(val access:String,val refresh:String,val expiresAt:Long)
internal class TraktSettings(context:Context){
    private val prefs=context.getSharedPreferences("trakt_local",Context.MODE_PRIVATE)
    val clientId get()=prefs.getString("client_id","").orEmpty()
    val enabled get()=prefs.getBoolean("enabled",false)
    val language get()=prefs.getString("language","es").orEmpty().ifBlank { "es" }
    fun on(key:String)=prefs.getBoolean(key,key !in listOf("headshots","other_art"))
    fun set(key:String,value:Boolean){prefs.edit().putBoolean(key,value).apply();Trakt.clear()}
    fun language(value:String){prefs.edit().putString("language",value).apply();Trakt.clear()}
    fun saveId(id:String):Boolean {
        if(!Trakt.validId(id))return false
        val edit=prefs.edit().putString("client_id",id.trim()).putBoolean("enabled",true)
        if(clientId!=id.trim())edit.remove("tokens")
        val ok=edit.commit();Trakt.clear();return ok
    }
    private fun key(create:Boolean):SecretKey? {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias="one.tv.trakt.v1"
        (ks.getKey(alias,null) as? SecretKey)?.let { return it }
        if(!create)return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    private fun readSecret(name:String):String?=try{
        val value=prefs.getString(name,null)
        val secret=key(false)
        if(value==null || secret==null)null else {
            val p=value.split(':');val c=Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE,secret,GCMParameterSpec(128,Base64.decode(p[0],Base64.NO_WRAP)))
            String(c.doFinal(Base64.decode(p[1],Base64.NO_WRAP)),Charsets.UTF_8)
        }
    }catch(_:Exception){null}
    private fun writeSecret(name:String,value:String):Boolean=try{
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,key(true))
        val encoded=Base64.encodeToString(c.iv,Base64.NO_WRAP)+":"+
            Base64.encodeToString(c.doFinal(value.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
        prefs.edit().putString(name,encoded).commit()
    }catch(_:Exception){false}
    fun tokens():TraktTokens?=try {
        readSecret("tokens")?.let { JSONObject(it) }?.let {
            TraktTokens(it.getString("access"),it.optString("refresh"),it.getLong("expires"))
        }
    }catch(_:Exception){null}
    fun saveTokens(tokens:TraktTokens):Boolean=writeSecret("tokens",JSONObject()
        .put("access",tokens.access).put("refresh",tokens.refresh).put("expires",tokens.expiresAt).toString())
    fun unlink(){prefs.edit().remove("tokens").apply()}
    fun remove(){prefs.edit().clear().apply();Trakt.clear()}
}

internal data class TraktDeviceCode(val device:String,val user:String,val verification:String,val expires:Int,val interval:Int)
internal data class TraktInfo(
    val metadata:TmdbInfo,
    val poster:List<String>,val fanart:List<String>,val still:List<String>,val logo:List<String>,
    val seasonPosters:List<String>,val otherImages:List<String>,
    val traktId:Int,val mediaType:String,val episodeId:Int?,val headshots:Map<String,List<String>> = emptyMap()
)
internal class TraktHttpError(val code:Int,val retrySeconds:Long=0,val error:String=""):IOException("Trakt HTTP $code")
internal object Trakt {
    private val http=OkHttpClient.Builder().connectTimeout(6,TimeUnit.SECONDS).readTimeout(8,TimeUnit.SECONDS)
        .callTimeout(12,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    private val mutex=Mutex()
    private val cache=LruCache<String,Pair<Long,TraktInfo?>>(160)
    private val artCache=LruCache<String,Pair<Long,TraktInfo?>>(96)
    @Volatile private var waitUntil=0L
    fun clear(){cache.evictAll();artCache.evictAll()}
    fun validId(value:String)=value.trim().matches(Regex("[A-Za-z0-9._~-]{32,512}"))
    private fun JSONObject.str(key:String)=if(isNull(key))"" else optString(key,"")
    private fun JSONObject.items(key:String):List<JSONObject> = optJSONArray(key)?.let(::objects).orEmpty()
    private fun objects(a:JSONArray)=List(a.length()){a.optJSONObject(it)}.filterNotNull()
    private fun json(body:String)=JSONObject(body)
    private fun array(body:String)=objects(JSONArray(body))
    private fun request(client:String,path:String,params:Map<String,String> = emptyMap(),payload:JSONObject?=null,
                        oauth:Boolean=false,token:String?=null,deadlineNanos:Long?=null):String {
        if(!oauth && System.currentTimeMillis()<waitUntil)throw TraktHttpError(429)
        val host=if(oauth)"https://auth.trakt.tv/" else "https://api.trakt.tv/"
        val url=(host+path).toHttpUrl().newBuilder()
        params.forEach { (k,v)->url.addQueryParameter(k,v) }
        val req=Request.Builder().url(url.build()).header("User-Agent","ONE.tv")
            .header("Content-Type","application/json").header("trakt-api-key",client).header("trakt-api-version","2")
        if(token!=null)req.header("Authorization","Bearer $token")
        if(payload!=null)req.post(payload.toString().toRequestBody("application/json".toMediaType()))
        val call=http.newCall(req.build())
        if(deadlineNanos!=null){
            if(System.nanoTime()>=deadlineNanos)throw IOException("Tiempo de artwork agotado")
            call.timeout().deadlineNanoTime(deadlineNanos)
        }
        return call.execute().use { r ->
            if(r.code==429 && !oauth)waitUntil=System.currentTimeMillis()+(r.header("Retry-After")?.toLongOrNull() ?: 60L).coerceIn(1,3600)*1000
            val body=r.body?.source()
            if(body?.request(2L*1024*1024+1)==true)throw IOException("Respuesta Trakt demasiado grande")
            val content=body?.readUtf8().orEmpty()
            if(!r.isSuccessful)throw TraktHttpError(r.code,r.header("Retry-After")?.toLongOrNull() ?: 0,
                runCatching { JSONObject(content).str("error") }.getOrDefault(""))
            content
        }
    }
    suspend fun check(client:String)=withContext(Dispatchers.IO){
        try{request(client,"movies/popular",mapOf("limit" to "1"));true}catch(_:Exception){false}
    }
    private fun authPayload(settings:TraktSettings)=JSONObject().put("client_id",settings.clientId)
    suspend fun device(settings:TraktSettings):TraktDeviceCode=withContext(Dispatchers.IO){
        val d=json(request(settings.clientId,"oauth/device/code",payload=JSONObject().put("client_id",settings.clientId),oauth=true))
        val v=d.getString("verification_url")
        val url=v.toHttpUrl()
        require(url.isHttps && url.host in setOf("auth.trakt.tv","trakt.tv","www.trakt.tv","app.trakt.tv"))
        TraktDeviceCode(d.getString("device_code"),d.getString("user_code"),v,
            d.getInt("expires_in").coerceIn(1,1800),d.getInt("interval").coerceIn(1,120))
    }
    private fun parseTokens(d:JSONObject)=TraktTokens(d.getString("access_token"),d.getString("refresh_token"),
        System.currentTimeMillis()+d.getLong("expires_in").coerceIn(1L,30L*86400L)*1000)
    suspend fun awaitDevice(settings:TraktSettings,d:TraktDeviceCode):TraktTokens?=withContext(Dispatchers.IO){
        val end=android.os.SystemClock.elapsedRealtime()+d.expires*1000L
        var interval=d.interval*1000L
        val originalId=settings.clientId
        while(android.os.SystemClock.elapsedRealtime()+interval<end){
            delay(interval);ensureActive()
            if(originalId!=settings.clientId)return@withContext null
            try{
                val token=parseTokens(json(request(originalId,"oauth/device/token",
                    payload=authPayload(settings).put("code",d.device),oauth=true)))
                ensureActive()
                if(originalId!=settings.clientId)return@withContext null
                return@withContext token
            }catch(e:TraktHttpError){
                when(e.code){
                    400 -> if(e.error.isNotBlank() && e.error !in listOf("authorization_pending","pending"))throw e
                    429 -> interval=maxOf(interval+5000,e.retrySeconds*1000,5000)
                    404,409,410,418 -> return@withContext null
                    else -> throw e
                }
            }
        }
        null
    }
    private suspend fun access(settings:TraktSettings):String?=mutex.withLock {
        val t=settings.tokens() ?: return@withLock null
        if(t.expiresAt>System.currentTimeMillis()+120000)return@withLock t.access
        if(t.refresh.isBlank())return@withLock null
        val id=settings.clientId
        try{
            val next=parseTokens(json(request(id,"oauth/token",payload=authPayload(settings)
                .put("grant_type","refresh_token").put("refresh_token",t.refresh),oauth=true)))
            if(settings.clientId!=id || settings.tokens()?.refresh!=t.refresh)return@withLock null
            if(!settings.saveTokens(next))return@withLock null
            next.access
        }catch(e:TraktHttpError){if(e.code==400 && e.error=="invalid_grant")settings.unlink();null}
    }
    suspend fun disconnect(settings:TraktSettings):Boolean=withContext(Dispatchers.IO){
        mutex.withLock {
            val tokens=settings.tokens() ?: return@withLock true
            val id=settings.clientId
            val ok=try {
                request(id,"oauth/revoke",payload=authPayload(settings).put("token",tokens.access),oauth=true);true
            }catch(_:Exception){false}
            settings.unlink();ok
        }
    }
    /** Read-only entry points for the future personal library. Never scrobble live TV automatically. */
    enum class Library(val path:String){
        WATCHED_SHOWS("sync/watched/shows"),WATCHED_MOVIES("sync/watched/movies"),
        WATCHLIST_SHOWS("sync/watchlist/shows"),WATCHLIST_MOVIES("sync/watchlist/movies"),
        PLAYBACK("sync/playback"),CALENDAR("calendars/my/shows/"),HISTORY("sync/history")
    }
    suspend fun library(context:Context,kind:Library):JSONArray?=withContext(Dispatchers.IO){
        val settings=TraktSettings(context)
        val token=access(settings) ?: return@withContext null
        try{JSONArray(request(settings.clientId,kind.path,mapOf("limit" to "50"),token=token))}
        catch(_:Exception){null}
    }

    /** Only HTTPS Trakt image hosts; no arbitrary image URLs. */
    fun imageUrl(value:String):String {
        if(value.isBlank())return ""
        val url=runCatching { (if(value.startsWith("https://"))value else "https://$value").toHttpUrl() }.getOrNull() ?: return ""
        return if(url.isHttps && url.host.endsWith(".trakt.tv") && url.encodedPath.startsWith("/images/")
            && url.username.isEmpty() && url.password.isEmpty() && url.port==443)url.toString() else ""
    }
    fun images(obj:JSONObject,key:String):List<String>{
        val images=obj.optJSONObject("images")?.optJSONArray(key) ?: return emptyList()
        return (0 until minOf(images.length(),8)).map { imageUrl(images.optString(it)) }.filter(String::isNotBlank).distinct()
    }
    internal fun choose(q:TmdbQuery,results:List<JSONObject>,knownId:Int?=null):Pair<String,JSONObject>? {
        val matches=results.mapNotNull { item ->
            val type=item.str("type")
            if(type !in listOf("movie","show") || (q.type!=null && type!=(if(q.type=="tv")"show" else "movie")))return@mapNotNull null
            val media=item.optJSONObject(type) ?: return@mapNotNull null
            val ids=media.optJSONObject("ids") ?: return@mapNotNull null
            if(ids.optInt("trakt")<=0)return@mapNotNull null
            if(knownId!=null){
                if(ids.optInt("tmdb")!=knownId)return@mapNotNull null
            }else if(Tmdb.normalize(ProgrammeIdentity.canonicalTitle(media.str("title"),type=="show"))!=Tmdb.normalize(q.title))return@mapNotNull null
            type to media
        }.distinctBy { it.first+it.second.optJSONObject("ids")?.optInt("trakt") }
        if(knownId!=null || q.year.isBlank())return matches.singleOrNull()
        val years=matches.filter { it.second.optInt("year").toString()==q.year }
        if(years.isNotEmpty())return years.singleOrNull()
        return matches.singleOrNull()?.takeIf { q.type=="tv" && q.season!=null &&
            it.second.optInt("year",Int.MAX_VALUE)<(q.year.toIntOrNull() ?: 0) }
    }

    suspend fun lookup(context:Context,show:GridProgramme,tmdb:TmdbInfo?):TraktInfo?=lookupInternal(context,show,tmdb,false)
    suspend fun lookupArtwork(context:Context,show:GridProgramme,tmdb:TmdbInfo?):TraktInfo?=lookupInternal(context,show,tmdb,true)
    private suspend fun lookupInternal(context:Context,show:GridProgramme,tmdb:TmdbInfo?,artOnly:Boolean):TraktInfo?=withContext(Dispatchers.IO){
        val settings=TraktSettings(context)
        if(!settings.enabled || !validId(settings.clientId))return@withContext null
        val q=Tmdb.query(show) ?: return@withContext null
        val knownId=tmdb?.tmdbId
        val key="${settings.clientId}/${settings.language}/$q/$knownId"
        cache.get(key)?.takeIf { System.currentTimeMillis()-it.first<30*60_000L }?.let { return@withContext it.second }
        if(artOnly)artCache.get(key)?.takeIf { System.currentTimeMillis()-it.first<30*60_000L }?.let { return@withContext it.second }
        try{
            val result=fetch(settings,q,knownId,tmdb?.mediaType,artOnly)
            ensureActive()
            (if(artOnly)artCache else cache).put(key,System.currentTimeMillis() to result);result
        }catch(e:CancellationException){throw e}
        catch(_:Exception){null}
    }
    private fun fetch(settings:TraktSettings,q:TmdbQuery,knownId:Int?,knownType:String?,artOnly:Boolean=false):TraktInfo?{
        val client=settings.clientId
        val deadline=if(artOnly)System.nanoTime()+TimeUnit.SECONDS.toNanos(7) else null
        fun get(path:String,params:Map<String,String> = emptyMap())=request(client,path,params,deadlineNanos=deadline)
        val query=if(knownType=="tv" || knownType=="movie")q.copy(type=knownType) else q
        val results=if(knownId!=null){
            array(get("search/tmdb/$knownId",mapOf("type" to if(query.type=="tv")"show" else "movie")))
        }else{
            val types=when(query.type){"movie"->listOf("movie");"tv"->listOf("show");else->listOf("movie","show")}
            types.flatMap { type ->
                val found=array(get("search/$type/exact",mapOf("query" to query.title,"limit" to "50")))
                if(found.size>=50)return null else found
            }
        }
        val (type,media)=choose(query,results,knownId) ?: return null
        val id=media.optJSONObject("ids")!!.optInt("trakt")
        val path=(if(type=="show")"shows" else "movies")+"/$id"
        val d=json(get(path,mapOf("extended" to "full")))
        val episodePath=if(type=="show" && q.season!=null && q.episode!=null)
            "$path/seasons/${q.season}/episodes/${q.episode}" else null
        val e=episodePath?.let { optional { json(get(it,mapOf("extended" to "full"))) } }
        val season=if(episodePath!=null && settings.on("season"))
            optional { json(get("$path/seasons/${q.season}/info",mapOf("extended" to "full"))) } else null
        if(artOnly){
            val metadata=TmdbInfo(tmdbId=d.optJSONObject("ids")?.optInt("tmdb")?.takeIf { it>0 },mediaType=if(type=="show")"tv" else "movie",imdbId=if(q.episode!=null && e==null)null else (e ?: d).optJSONObject("ids")?.str("imdb"),
                year=d.optInt("year").takeIf { it>0 }?.toString().orEmpty(),displayTitle=d.str("title"),episodeMatched=e!=null,
                movieTitles=if(type=="movie")listOf(d.str("title"),media.str("title")).filter(String::isNotBlank).distinct() else emptyList())
            return TraktInfo(metadata,images(d,"poster"),images(d,"fanart")+images(d,"thumb"),
                e?.let { images(it,"screenshot")+images(it,"thumb")+images(it,"fanart") }.orEmpty(),images(d,"logo"),
                season?.let { images(it,"poster") }.orEmpty(),emptyList(),id,type,e?.optJSONObject("ids")?.optInt("trakt"))
        }
        val target=e ?: d
        val targetPath=if(e!=null)episodePath ?: path else path
        val language=settings.language
        val translation=if(language!="en")optional { array(get("$targetPath/translations/$language")).firstOrNull() } else null
        val translated=translation?.str("overview").orEmpty()
        val synopsis=translated.ifBlank { if(language=="en" || target.str("language")==language)target.str("overview") else "" }
        val seriesTranslation=if(type=="show" && e!=null && language!="en" && settings.on("synopsis"))optional { array(get("$path/translations/$language")).firstOrNull() } else null
        val people=if(settings.on("credits") || settings.on("headshots"))optional {
            json(get("$targetPath/people",mapOf("extended" to "full")))
        } else null
        val headshots=if(settings.on("headshots"))people?.items("cast")?.take(12)?.mapNotNull { item ->
            val person=item.optJSONObject("person") ?: return@mapNotNull null
            val name=person.str("name")
            val photos=images(person,"headshot")
            if(name.isBlank() || photos.isEmpty())null else name to photos
        }?.toMap().orEmpty() else emptyMap()
        val credits=if(settings.on("credits") && people!=null)optional {
            val cast=people.items("cast").take(5).mapNotNull { it.optJSONObject("person")?.str("name") }.filter(String::isNotBlank)
            val direction=people.optJSONObject("crew")?.items("directing").orEmpty().mapNotNull { it.optJSONObject("person")?.str("name") }.distinct()
            listOf(if(direction.isEmpty())"" else "Dirección: "+direction.joinToString(", "),
                if(cast.isEmpty())"" else "Reparto: "+cast.joinToString(", ")).filter(String::isNotBlank).joinToString(" · ")
        }.orEmpty() else ""
        val age=if(settings.on("age"))optional {
            val entries=array(get("$path/certifications"))
            entries.filter { it.str("country").equals("es",true) }.map { it.str("certification") }.filter(String::isNotBlank).distinct().singleOrNull().orEmpty()
        }.orEmpty() else ""
        val genres=d.optJSONArray("genres")?.let { a -> List(a.length()){a.optString(it)}.joinToString(", ") }.orEmpty()
        val rating=target.optDouble("rating",0.0)
        val metadata=TmdbInfo(movieTitles=if(type=="movie")listOf(d.str("title"),media.str("title")).filter(String::isNotBlank).distinct() else emptyList(),imdbId=if(q.episode!=null && e==null)null else target.optJSONObject("ids")?.str("imdb"),description=if(type=="show" && e==null)"" else synopsis,
            genre=genres,year=d.optInt("year").takeIf { it>0 }?.toString().orEmpty(),country=d.str("country").uppercase(Locale.ROOT),
            credits=credits,age=age,score=if(rating>0)String.format(Locale.ROOT,"%.1f/10",rating) else "",
            displayTitle=if(e==null)translation?.str("title").orEmpty().ifBlank { d.str("title") } else seriesTranslation?.str("title").orEmpty().ifBlank { d.str("title") },
            episodeTitle=if(e!=null)translation?.str("title").orEmpty().ifBlank { e.str("title") } else "",
            episodeNumber=if(e!=null)"T${q.season} E${q.episode}" else "",episodeMatched=e!=null,
            seriesDescription=if(type=="show")if(e==null)synopsis else seriesTranslation?.str("overview").orEmpty().ifBlank { if(language=="en" || d.str("language")==language)d.str("overview") else "" } else "")
        return TraktInfo(metadata,images(d,"poster"),images(d,"fanart")+images(d,"thumb"),
            e?.let { images(it,"screenshot")+images(it,"thumb")+images(it,"fanart") }.orEmpty(),images(d,"logo"),
            season?.let { images(it,"poster") }.orEmpty(),if(settings.on("other_art"))images(d,"banner")+images(d,"clearart") else emptyList(),
            id,type,e?.optJSONObject("ids")?.optInt("trakt"),headshots)
    }
    private inline fun <T> optional(block:()->T):T?=try{block()}catch(e:CancellationException){throw e}catch(_:Exception){null}
    fun enrich(context:Context,show:GridProgramme,info:TraktInfo?,allowDescription:Boolean):GridProgramme{
        if(info==null)return show
        val s=TraktSettings(context);val m=info.metadata
        fun fill(value:String,extra:String,field:String)=if(value.isBlank() && s.on(field))extra else value
        return show.copy(description=if(allowDescription)fill(show.description,m.description,"synopsis") else show.description,
            genre=fill(show.genre,m.genre,"metadata"),year=fill(show.year,m.year,"metadata"),country=fill(show.country,m.country,"metadata"),
            credits=fill(show.credits,m.credits,"credits"),age=fill(show.age,m.age,"age"),score=fill(show.score,m.score,"score"))
    }
}
