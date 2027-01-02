package one.tv

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import one.tv.data.cache.ImageStore
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Optional official API v4 integration for programme artwork and metadata. */
internal class TvdbSettings(context:Context){
    private val key=TmdbSettings(context,"tvdb")
    private val pin=TmdbSettings(context,"tvdb_pin")
    val enabled get()=key.enabled
    val hasKey get()=key.hasKey
    val hasPin get()=pin.hasKey
    val preferEpisode get()=key.on("episode_first")
    val metadataEnabled get()=key.on("metadata")
    fun metadata(value:Boolean){key.set("metadata",value);TvdbArtwork.clear()}
    fun credentials():Pair<String,String>?=key.credential()?.let { it to pin.credential().orEmpty() }
    fun enable(value:Boolean){key.set("enabled",value);TvdbArtwork.clear()}
    fun prefer(value:Boolean){key.set("episode_first",value);TvdbArtwork.clear()}
    fun saveKey(value:String)=key.save(value.trim()).also { if(it)TvdbArtwork.clear() }
    fun savePin(value:String)=pin.save(value.trim()).also { if(it)TvdbArtwork.clear() }
    fun removePin(){pin.remove();TvdbArtwork.clear()}
    fun remove(){key.remove();pin.remove();TvdbArtwork.clear()}
}

internal data class TvdbMetadata(val description:String="",val seriesDescription:String="",
    val episodeTitle:String="",val episodeNumber:String="",val episodeMatched:Boolean=false,val mediaType:String?=null,
    val title:String="",val genre:String="",val year:String="",val country:String="",val credits:String="",val age:String="",val imdbId:String="")

internal object TvdbArtwork {
    private val http=OkHttpClient.Builder().connectTimeout(4,TimeUnit.SECONDS).readTimeout(5,TimeUnit.SECONDS)
        .callTimeout(7,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    private data class Token(val value:String,val at:Long)
    private data class Art(val still:String="",val fanarts:List<String> = emptyList(),val posters:List<String> = emptyList(),val logos:List<String> = emptyList())
    @Volatile private var token:Token?=null
    @Volatile private var throttleUntil=0L
    private val cache=LruCache<String,Pair<Long,Art?>>(96)
    private val metadataCache=LruCache<String,Pair<Long,TvdbMetadata?>>(128)
    private val metadataSlot=Semaphore(1)
    @Volatile var revision=0L
        private set
    @Synchronized fun clear(){token=null;throttleUntil=0L;cache.evictAll();metadataCache.evictAll();revision++;DashboardArtwork.clear()}
    private fun JSONObject.str(name:String)=if(isNull(name))"" else optString(name,"")
    private fun JSONArray?.objects()=this?.let { a->List(a.length()){a.optJSONObject(it)}.filterNotNull() }.orEmpty()
    private fun JSONArray?.strings()=this?.let { a->List(a.length()){a.optString(it)} }.orEmpty()
    private fun JSONObject?.values()=this?.let { o->o.keys().asSequence().map { o.str(it) }.toList() }.orEmpty()
    private fun image(raw:String):String {
        val normalized=if(raw.startsWith("/banners/"))"https://artworks.thetvdb.com"+raw else if(raw.startsWith("banners/"))"https://artworks.thetvdb.com/"+raw else raw
        val url=runCatching { normalized.toHttpUrl() }.getOrNull() ?: return ""
        return url.toString().takeIf { url.isHttps && url.host in setOf("artworks.thetvdb.com","thetvdb.com","www.thetvdb.com") &&
            url.username.isEmpty() && url.password.isEmpty() && url.port==443 }.orEmpty()
    }
    private fun request(path:String,params:Map<String,String>,bearer:String?,payload:JSONObject?,deadline:Long):JSONObject{
        if(System.nanoTime()>=deadline || System.currentTimeMillis()<throttleUntil)throw IOException("TVDB no disponible")
        val url=("https://api4.thetvdb.com/v4/"+path).toHttpUrl().newBuilder()
        params.forEach { (k,v)->url.addQueryParameter(k,v) }
        val builder=Request.Builder().url(url.build()).header("Accept","application/json")
        if(bearer!=null)builder.header("Authorization","Bearer $bearer")
        if(payload!=null)builder.post(payload.toString().toRequestBody("application/json".toMediaType()))
        val call=http.newCall(builder.build())
        call.timeout().deadlineNanoTime(deadline)
        return call.execute().use { r ->
            if(r.code==401){token=null;throttleUntil=System.currentTimeMillis()+60000L}
            if(r.code==429)throttleUntil=System.currentTimeMillis()+60000L
            if(!r.isSuccessful)throw IOException("TVDB HTTP "+r.code)
            val source=r.body?.source() ?: throw IOException("TVDB sin datos")
            if(source.request(2L*1024*1024+1))throw IOException("TVDB respuesta demasiado grande")
            JSONObject(source.readUtf8())
        }
    }
    private fun login(settings:TvdbSettings,deadline:Long):String? {
        val creds=settings.credentials() ?: return null
        token?.takeIf { System.currentTimeMillis()-it.at<24*3600000L }?.let { return it.value }
        val payload=JSONObject().put("apikey",creds.first)
        if(creds.second.isNotBlank())payload.put("pin",creds.second)
        val currentRevision=revision
        val value=request("login",emptyMap(),null,payload,deadline).optJSONObject("data")?.str("token").orEmpty()
        if(value.isBlank())return null
        if(currentRevision!=revision)return null
        token=Token(value,System.currentTimeMillis())
        return value
    }
    suspend fun check(context:Context):Boolean=withContext(Dispatchers.IO){
        try { login(TvdbSettings(context),System.nanoTime()+TimeUnit.SECONDS.toNanos(7))!=null }
        catch(e:CancellationException){throw e} catch(_:Exception){false}
    }

    internal fun findTitle(q:TmdbQuery,results:List<JSONObject>,kind:String):Int?{
        val matches=results.filter { item ->
            val names=listOf(item.str("name"),item.str("title"))+item.optJSONArray("aliases").strings()+item.optJSONObject("translations").values()
            names.any { Tmdb.normalize(ProgrammeIdentity.canonicalTitle(it,kind=="series"))==Tmdb.normalize(ProgrammeIdentity.canonicalTitle(q.title,kind=="series")) } &&
                item.str("type")==kind
        }.distinctBy { it.str("tvdb_id") }
        val yearMatches=matches.filter { q.year.isNotBlank() && it.str("year")==q.year }
        val item=yearMatches.singleOrNull() ?: matches.singleOrNull()?.takeIf {
            q.year.isBlank() || kind=="series" && q.season!=null || it.str("year")==q.year
        } ?: return null
        return item.str("tvdb_id").toIntOrNull()?.takeIf { it>0 }
    }

    /** Refuse an ambiguous title or numbering conflict, including an incomplete paged title search. */
    internal fun matchingEpisode(identity:ProgrammeIdentity,response:JSONObject?):JSONObject?{
        if(identity.conflict || identity.season==null)return null
        if(identity.episode==null && (identity.subtitle.length<4 ||
                response?.optJSONObject("links")?.str("next").orEmpty().isNotBlank()))return null
        return response?.optJSONObject("data")?.optJSONArray("episodes").objects()
            .filter { it.optInt("seasonNumber",-1)==identity.season &&
                if(identity.episode!=null)it.optInt("number",-1)==identity.episode
                else Tmdb.normalize(it.str("name"))==Tmdb.normalize(identity.subtitle) }
            .singleOrNull()
    }

    internal fun matchUnnumberedEpisode(identity:ProgrammeIdentity,description:String,episodes:List<JSONObject>):JSONObject?{
        if(identity.conflict)return null
        val title=Tmdb.normalize(identity.subtitle)
        val synopsis=Tmdb.normalize(description)
        val titleUsable=title.length>=6 && title!=Tmdb.normalize(identity.title) &&
            !title.matches(Regex("(?i)(episodio|capitulo|temporada) *[0-9]*"))
        val descriptionUsable=synopsis.length>=65
        if(!titleUsable && !descriptionUsable)return null
        val candidates=episodes.filter {
            it.optInt("seasonNumber",-1)>=0 && it.optInt("number",-1)>0 &&
                (identity.season==null || it.optInt("seasonNumber")==identity.season) &&
                (identity.episode==null || it.optInt("number")==identity.episode)
        }
        fun unique(matches:List<JSONObject>)=matches.distinctBy { it.optInt("id") }.singleOrNull()
        val byTitle=if(titleUsable)candidates.filter { Tmdb.normalize(it.str("name"))==title } else emptyList()
        val bySynopsis=if(descriptionUsable)candidates.filter { Tmdb.normalize(it.str("overview"))==synopsis } else emptyList()
        if(byTitle.isNotEmpty() && bySynopsis.isNotEmpty())return unique(byTitle.filter { a->bySynopsis.any { it.optInt("id")==a.optInt("id") } })
        return unique(byTitle.ifEmpty { bySynopsis })
    }

    private fun episodeRecord(id:Int,identity:ProgrammeIdentity,get:(String,Map<String,String>)->JSONObject,description:String=""):JSONObject?{
        if(identity.conflict)return null
        val params=mutableMapOf("page" to "0")
        identity.season?.let { params["season"]=it.toString() }
        identity.episode?.let { params["episodeNumber"]=it.toString() }
        if(identity.hasEpisode){
            val spanish=try { get("series/$id/episodes/official/spa",params) }catch(_:IOException){null}
            matchingEpisode(identity,spanish)?.let { return it }
            val fallback=try { get("series/$id/episodes/official",params) }catch(_:IOException){null}
            return matchingEpisode(identity,fallback)
        }
        if(identity.subtitle.isBlank() && description.length<65)return null
        // Search bounded pages and only accept a unique match after the complete
        // filtered list has been read. Never assign a number from an incomplete search.
        fun scan(path:String):JSONObject?{
            val all=mutableListOf<JSONObject>()
            for(page in 0..7){
                params["page"]=page.toString()
                val response=try { get(path,params) }catch(_:IOException){return null}
                val data=response.optJSONObject("data") ?: return null
                all+=data.optJSONArray("episodes").objects()
                if(response.optJSONObject("links")?.str("next").orEmpty().isBlank())
                    return matchUnnumberedEpisode(identity,description,all)
            }
            return null
        }
        return scan("series/$id/episodes/official/spa") ?: scan("series/$id/episodes/official")
    }

    internal fun preferredText(spanish:String,english:String)=spanish.ifBlank { english }

    internal fun imdbId(detail:JSONObject?):String = detail?.optJSONArray("remoteIds").objects()
        .map { it.str("id") }.filter { it.matches(Regex("tt[0-9]+")) }.distinct().singleOrNull().orEmpty()

    private fun metadataFields(detail:JSONObject?,name:String,year:String):TvdbMetadata {
        val people=detail?.optJSONArray("characters").objects()
        fun names(role:String)=people.filter { it.str("peopleType").equals(role,true) }
            .map { it.str("personName") }.filter(String::isNotBlank).distinct().take(6).joinToString(", ")
        val director=names("Director")
        val cast=names("Actor")
        val age=detail?.optJSONArray("contentRatings").objects().filter { it.str("country").lowercase() in setOf("esp","es") }
            .map { it.str("name").trim().removePrefix("+").removeSuffix("+") }
            .filter { it in setOf("0","7","12","16","18","TP") }.distinct().singleOrNull().orEmpty()
        return TvdbMetadata(title=name.ifBlank { detail?.str("name").orEmpty() },
            genre=detail?.optJSONArray("genres").objects().map { it.str("name") }.filter(String::isNotBlank).distinct().joinToString(", "),
            year=detail?.str("year").orEmpty().ifBlank { year }.takeIf { it.matches(Regex("[0-9]{4}")) }.orEmpty(),
            country=detail?.str("originalCountry").orEmpty(),
            credits=listOfNotNull(director.takeIf(String::isNotBlank)?.let { "Dirección: "+it },
                cast.takeIf(String::isNotBlank)?.let { "Reparto: "+it }).joinToString(" · "),age=age,imdbId=imdbId(detail))
    }

    suspend fun lookupMetadata(context:Context,show:GridProgramme):TvdbMetadata?=withContext(Dispatchers.IO){ metadataSlot.withPermit {
        val settings=TvdbSettings(context)
        if(!settings.enabled || !settings.metadataEnabled || !settings.hasKey)return@withPermit null
        val q=Tmdb.query(show) ?: return@withPermit null
        val identity=ProgrammeIdentity.of(show)
        if(identity.conflict)return@withPermit null
        val key="$q/"+identity.subtitle+if(identity.hasEpisode)"" else "/"+show.start+"/"+show.description.hashCode()
        metadataCache.get(key)?.takeIf { System.currentTimeMillis()-it.first<
            (if(it.second==null)90000L else 30*60000L) }?.let { return@withPermit it.second }
        val stamp=revision
        val result=try {
            val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(9)
            val bearer=login(settings,deadline) ?: return@withPermit null
            fun get(path:String,params:Map<String,String> = emptyMap())=request(path,params,bearer,null,deadline)
            fun translated(path:String,language:String):JSONObject? =
                try { get("$path/translations/$language").optJSONObject("data") }catch(_:IOException){null}
            fun translation(path:String):Pair<String,String>{
                val es=translated(path,"spa")
                val en=if(es?.str("overview").orEmpty().isBlank() || es?.str("name").orEmpty().isBlank())
                    translated(path,"eng") else null
                return preferredText(es?.str("name").orEmpty(),en?.str("name").orEmpty()) to
                    preferredText(es?.str("overview").orEmpty(),en?.str("overview").orEmpty())
            }
            val params=mutableMapOf("query" to q.title,"limit" to "30")
            if(q.type!=null)params["type"]=if(q.type=="movie")"movie" else "series"
            val results=get("search",params).optJSONArray("data").objects()
            val kinds=when(q.type){"movie"->listOf("movie");"tv"->listOf("series");else->listOf("series","movie")}
            val match=kinds.mapNotNull { kind->findTitle(q,results,kind)?.let { kind to it } }.singleOrNull()
            if(match==null)null else if(match.first=="movie"){
                val translated=translation("movies/${match.second}")
                val detail=try { get("movies/${match.second}/extended").optJSONObject("data") }catch(_:IOException){null}
                metadataFields(detail,translated.first,q.year).copy(description=translated.second.ifBlank { detail?.str("overview").orEmpty() },mediaType="movie")
            }else{
                val id=match.second
                val record=episodeRecord(id,identity,::get,show.description)
                val chapterId=record?.optInt("id",0) ?: 0
                val chapter=if(chapterId>0)translation("episodes/$chapterId") else "" to ""
                val description=chapter.second.ifBlank { record?.str("overview").orEmpty() }
                val subtitle=chapter.first.ifBlank { record?.str("name").orEmpty() }
                val number=record?.let { "T"+it.optInt("seasonNumber")+" E"+it.optInt("number") }.orEmpty()
                // Never pass a series overview off as a specific episode synopsis.
                val series=translation("series/$id")
                val detail=try { get("series/$id/extended").optJSONObject("data") }catch(_:IOException){null}
                val chapterDetails=if(chapterId>0)try { get("episodes/$chapterId/extended").optJSONObject("data") }catch(_:IOException){null} else null
                val fields=metadataFields(detail,series.first,q.year)
                fields.copy(description=description,seriesDescription=series.second.ifBlank { detail?.str("overview").orEmpty() },
                    episodeTitle=subtitle,episodeNumber=number,episodeMatched=record!=null,mediaType="tv",
                    // Never use a series IMDb ID for an individual chapter.
                    imdbId=if(record!=null)imdbId(chapterDetails) else if(identity.hasEpisode)"" else fields.imdbId)
            }
        }catch(e:CancellationException){throw e}catch(_:Exception){null}
        if(stamp==revision)metadataCache.put(key,System.currentTimeMillis() to result)
        ensureActive()
        result
    } }

    private fun fetch(settings:TvdbSettings,q:TmdbQuery,identity:ProgrammeIdentity,deadline:Long,imdbId:String,episodeOnly:Boolean,logo:Boolean):Art? {
        val bearer=login(settings,deadline) ?: return null
        fun get(path:String,params:Map<String,String> = emptyMap())=request(path,params,bearer,null,deadline)
        val inferred=if(q.type==null){
            val results=get("search",mapOf("query" to q.title,"limit" to "30")).optJSONArray("data").objects()
            listOf("series","movie").mapNotNull { kind->findTitle(q,results,kind)?.let { kind to it } }.singleOrNull() ?: return null
        }else null
        val kind=inferred?.first ?: if(q.type=="movie")"movie" else "series"
        // IMDb ID can come from the previously matched poster/metadata or the local catalogue.
        val byId=if(imdbId.matches(Regex("tt[0-9]+")) && kind=="movie")try{
            get("search/remoteid/$imdbId").optJSONArray("data").objects().mapNotNull { it.optJSONObject("movie")?.optInt("id")?.takeIf { id->id>0 } }.distinct().singleOrNull()
        }catch(_:IOException){null}else null
        val id=inferred?.second ?: byId ?: findTitle(q,get("search",mapOf("query" to q.title,"type" to kind,"limit" to "30")).optJSONArray("data").objects(),kind) ?: return null
        var still=""
        if(kind=="series" && identity.season!=null)still=image(episodeRecord(id,identity,::get)?.str("image").orEmpty())
        if(episodeOnly)return Art(still=still)
        // Use the official movie/series artwork, not arbitrary chapter images.
        val path=if(kind=="movie")"movies" else "series"
        val detail=try { get("$path/$id/extended").optJSONObject("data") }
            catch(_:IOException){null}
        val art=detail?.optJSONArray("artworks").objects().sortedByDescending { it.optDouble("score",0.0) }
        val wide=art.filter { a ->
            val w=a.optInt("width");val h=a.optInt("height")
            val background=a.optInt("type")==if(kind=="movie")15 else 3
            background || (h>0 && w.toFloat()/h in 1.3f..2.2f)
        }.sortedWith(compareBy<JSONObject>{it.optInt("type")!=(if(kind=="movie")15 else 3)}.thenBy { it.optBoolean("includesText") }).map { image(it.str("image")) }.filter(String::isNotBlank).distinct().take(3)
        val portrait=art.filter { a ->
            val w=a.optInt("width");val h=a.optInt("height"); a.optInt("type")==(if(kind=="movie")14 else 2) || w>0 && h.toFloat()/w in 1.25f..2.0f
        }.map { image(it.str("image")) }
        val posters=(listOf(image(detail?.str("image").orEmpty()))+portrait).filter(String::isNotBlank).distinct().take(3)
        val logoTypes=if(logo)try { get("artwork/types").optJSONArray("data").objects().filter { Tmdb.normalize(it.str("name")).replace(" ","")=="clearlogo" }.map { it.optInt("id") }.toSet() }catch(_:IOException){emptySet<Int>()} else emptySet()
        val logos=art.filter { it.optInt("type") in logoTypes }.map { image(it.str("image")) }.filter(String::isNotBlank).distinct().take(3)
        return Art(still,wide,posters,logos)
    }

    suspend fun urls(context:Context,show:GridProgramme,landscape:Boolean,episodeOnly:Boolean=false,imdbId:String="",logo:Boolean=false):List<String> = withContext(Dispatchers.IO){
        val settings=TvdbSettings(context)
        if(!settings.enabled || !settings.hasKey)return@withContext emptyList()
        val original=Tmdb.query(show) ?: return@withContext emptyList()
        val q=original
        val identity=ProgrammeIdentity.of(show)
        if(episodeOnly && (q.type!="tv" || (!identity.hasEpisode && (identity.season==null || identity.subtitle.isBlank()))))return@withContext emptyList()
        val key="$q/"+identity.subtitle+"/$imdbId/$episodeOnly/$logo"
        val cached=cache.get(key)?.takeIf { System.currentTimeMillis()-it.first < (if(it.second==null)90000L else 30*60000L) }
        val data=if(cached!=null)cached.second else try {
                fetch(settings,q,identity,System.nanoTime()+TimeUnit.SECONDS.toNanos(7),imdbId,episodeOnly,logo).also { cache.put(key,System.currentTimeMillis() to it) }
            }catch(e:CancellationException){throw e}catch(_:Exception){null}
        if(data==null)return@withContext emptyList()
        val urls=if(logo)data.logos else if(landscape) { if(episodeOnly)listOf(data.still) else data.fanarts+listOf(data.still) } else data.posters
        urls.filter(String::isNotBlank).distinct()
    }

    suspend fun load(context:Context,show:GridProgramme,landscape:Boolean,episodeOnly:Boolean=false,imdbId:String="",logo:Boolean=false):Bitmap?=withContext(Dispatchers.IO){
        val urls=urls(context,show,landscape,episodeOnly,imdbId,logo)
        val useCache=one.tv.system.preferences.OnePreferences.sources(context).getBoolean("cache",true)
        withTimeoutOrNull(5000L){
            for(url in urls.filter(String::isNotBlank).distinct().take(3)){
                ensureActive()
                val bitmap=withTimeoutOrNull(3000L){ImageStore.load(context,listOf(url),useCache,landscape=if(logo)null else landscape)}
                if(bitmap!=null)return@withTimeoutOrNull bitmap
            }
            null
        }
    }
}
