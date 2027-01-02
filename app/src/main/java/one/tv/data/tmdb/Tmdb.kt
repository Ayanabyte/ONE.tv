package one.tv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.LruCache
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Credential never enters source URLs, catalogue, logs or GitHub. */
internal class TmdbSettings(context:Context,private val provider:String="tmdb"){
    private val prefs=context.getSharedPreferences(provider+"_local",Context.MODE_PRIVATE)
    val enabled get()=prefs.getBoolean("enabled",false)
    val language get()=prefs.getString("language","es-ES") ?: "es-ES"
    fun on(key:String)=prefs.getBoolean(key,true)
    fun set(key:String,value:Boolean){prefs.edit().putBoolean(key,value).apply()}
    fun language(value:String){prefs.edit().putString("language",value).apply();Tmdb.clear()}
    val hasKey get()=credential()!=null
    private fun secret(create:Boolean):SecretKey? {
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias="one.tv."+provider+".v1"
        (store.getKey(alias,null) as? SecretKey)?.let { return it }
        if(!create)return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun credential():String?=try {
        val encoded=prefs.getString("credential",null)
        val key=secret(false)
        if(encoded==null || key==null)null else {
            val parts=encoded.split(':')
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),Charsets.UTF_8)
        }
    }catch(_:Exception){null}
    fun save(value:String):Boolean {
        val valid=when(provider){
            "omdb"->value.matches(Regex("[a-zA-Z0-9]{6,32}"))
            "mdblist"->value.matches(Regex("[A-Za-z0-9._~-]{16,128}"))
            "tvdb"->value.matches(Regex("[A-Za-z0-9._~-]{16,512}"))
            "tvdb_pin"->value.matches(Regex("[A-Za-z0-9_-]{1,64}"))
            "ratings"->value.matches(Regex("github_pat_[A-Za-z0-9_]{40,245}"))
            else->Tmdb.validCredential(value)
        }
        if(!valid)return false
        return try{
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,secret(true))
            val encoded=Base64.encodeToString(cipher.iv,Base64.NO_WRAP)+":"+
                Base64.encodeToString(cipher.doFinal(value.trim().toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
            prefs.edit().putString("credential",encoded).putBoolean("enabled",true).commit().also { Tmdb.clear() }
        }catch(_:Exception){false}
    }
    fun remove(){prefs.edit().remove("credential").putBoolean("enabled",false).apply();Tmdb.clear()}
}

internal data class TmdbQuery(val title:String,val year:String,val season:Int?,val episode:Int?,val type:String?)
internal data class TmdbInfo(val description:String="",val poster:String="",val fanart:String="",val still:String="",
    val logo:String="",val genre:String="",val year:String="",val country:String="",val credits:String="",
    val age:String="",val score:String="",val tmdbId:Int?=null,val mediaType:String?=null,val imdbId:String?=null,val movieTitles:List<String> = emptyList(), val displayTitle:String="", val episodeTitle:String="", val episodeNumber:String="", val seriesDescription:String="", val episodeMatched:Boolean=false)

internal object Tmdb {
    private val http=OkHttpClient.Builder().connectTimeout(6,TimeUnit.SECONDS).readTimeout(8,TimeUnit.SECONDS)
        .callTimeout(12,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    private data class CacheEntry(val at:Long,val info:TmdbInfo?)
    private val cache=LruCache<String,CacheEntry>(192)
    private val artCache=LruCache<String,CacheEntry>(96)
    fun clear(){cache.evictAll();artCache.evictAll()}
    fun validCredential(value:String)=value.trim().matches(Regex("[A-Za-z0-9._~-]{32,512}"))
    fun normalize(s:String)=Normalizer.normalize(s,Normalizer.Form.NFD).replace(Regex("\\p{M}+"),"")
        .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()
    private val generic=setOf("cine","pelicula","peliculas","serie","series","programacion","sin programacion disponible",
        "musica","noticias","informativos","publicidad","televenta","deportes","en directo")
    fun query(show:GridProgramme):TmdbQuery? {
        val identity=ProgrammeIdentity.of(show)
        val genre=normalize(show.genre)
        val type=when {
            identity.knownMovie && !identity.isSeries -> "movie"
            identity.isSeries || identity.conflict || genre.contains("serie") -> "tv"
            genre.contains("cine") || genre.contains("pelicula") || genre.contains("movie") || genre.contains("film") -> "movie"
            else -> null
        }
        val base=ProgrammeIdentity.canonicalTitle(identity.title,type=="tv")
        if(normalize(base).length<3 || normalize(base) in generic)return null
        if(type==null && listOf("musica","deportes","noticias","informativos","radio").any { genre.contains(it) })return null
        val year=show.year.takeIf { it.matches(Regex("\\d{4}")) }.orEmpty().ifBlank { if(identity.knownMovie && type=="movie")"2007" else "" }
        return TmdbQuery(base,year,identity.season,identity.episode.takeIf { identity.season!=null },type)
    }
    private fun request(key:String,path:String,params:Map<String,String>,deadlineNanos:Long?=null):JSONObject {
        val url="https://api.themoviedb.org/3/$path".toHttpUrl().newBuilder()
        params.forEach { (k,v)->url.addQueryParameter(k,v) }
        val builder=Request.Builder().header("Accept","application/json")
        if(key.matches(Regex("[a-fA-F0-9]{32}")))url.addQueryParameter("api_key",key)
        else builder.header("Authorization","Bearer $key")
        val call=http.newCall(builder.url(url.build()).build())
        if(deadlineNanos!=null){
            if(System.nanoTime()>=deadlineNanos)throw IOException("Tiempo de artwork agotado")
            call.timeout().deadlineNanoTime(deadlineNanos)
        }
        return call.execute().use { r ->
            if(!r.isSuccessful)throw IOException("TMDB HTTP "+r.code)
            val body=r.body ?: throw IOException("TMDB sin datos")
            val source=body.source()
            if(source.request(2L*1024*1024+1))throw IOException("TMDB respuesta demasiado grande")
            JSONObject(source.readUtf8())
        }
    }
    suspend fun check(key:String):Boolean=withContext(Dispatchers.IO){
        try{request(key,"configuration",emptyMap());true}catch(_:Exception){false}
    }
    private fun JSONObject.items(name:String):List<JSONObject>{
        val a=optJSONArray(name) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }
    private fun JSONObject.str(name:String)=if(isNull(name))"" else optString(name,"")
    private fun image(path:String,size:String)=if(path.matches(Regex("/[A-Za-z0-9._-]+"))) "https://image.tmdb.org/t/p/$size$path" else ""
    private fun candidates(q:TmdbQuery,results:List<JSONObject>):List<JSONObject> {
        val exact=results.filter { item ->
            val type=item.str("media_type")
            if(type !in listOf("movie","tv") || (q.type!=null && type!=q.type) || item.optBoolean("adult"))return@filter false
            val titles=listOf(item.str("title"),item.str("original_title"),item.str("name"),item.str("original_name"))
            titles.any { normalize(ProgrammeIdentity.canonicalTitle(it,type=="tv"))==normalize(q.title) }
        }.distinctBy { it.str("media_type")+it.optInt("id") }
        if(q.year.isBlank())return exact
        fun year(item:JSONObject)=item.str(if(item.str("media_type")=="movie")"release_date" else "first_air_date").take(4)
        val sameYear=exact.filter { year(it)==q.year }
        if(sameYear.isNotEmpty())return sameYear
        // XMLTV often supplies the season/episode production year rather than the series premiere.
        // Relax the year only for a unique exact TV series with an explicit season, never a film/remake.
        return exact.singleOrNull()?.takeIf { q.type=="tv" && q.season!=null &&
            (year(it).toIntOrNull() ?: Int.MAX_VALUE)<(q.year.toIntOrNull() ?: 0) }?.let(::listOf).orEmpty()
    }

    internal fun choose(q:TmdbQuery,results:List<JSONObject>):JSONObject?=candidates(q,results).singleOrNull()

    internal fun chooseByArtwork(matches:List<JSONObject>,urls:List<String>):JSONObject? {
        val known=urls.mapNotNull(Ratings::artworkIdentity).toSet()
        if(known.isEmpty())return null
        return matches.filter { candidate ->
            listOf(candidate.str("poster_path"),candidate.str("backdrop_path")).mapNotNull { path ->
                Ratings.artworkIdentity(image(path,"original"))
            }.any { it in known }
        }.singleOrNull()
    }

    // Broadcast length is supporting evidence, not an unrestricted closest-runtime guess.
    internal fun chooseByRuntime(minutes:Int,runtimes:Map<Int,Int>):Int? {
        if(minutes !in 60..240 || runtimes.size !in 2..4 || runtimes.values.any { it<=0 })return null
        val distances=runtimes.mapValues { kotlin.math.abs(minutes-it.value) }
        val close=distances.filterValues { it<=12 }.keys.singleOrNull() ?: return null
        return close.takeIf { distances.filterKeys { it!=close }.values.all { it>=25 } }
    }

    suspend fun lookup(context:Context,show:GridProgramme):TmdbInfo?=lookupInternal(context,show,false)
    suspend fun lookupArtwork(context:Context,show:GridProgramme):TmdbInfo?=lookupInternal(context,show,true)
    private suspend fun lookupInternal(context:Context,show:GridProgramme,artOnly:Boolean):TmdbInfo?=withContext(Dispatchers.IO){
        val settings=TmdbSettings(context)
        if(!settings.enabled)return@withContext null
        val query=query(show) ?: return@withContext null
        val key=settings.credential() ?: return@withContext null
        val lang=settings.language
        val images=(listOf(show.image)+show.imageAlternatives).filter(String::isNotBlank)
        val minutes=((show.end-show.start)/60000L).coerceIn(0L,Int.MAX_VALUE.toLong()).toInt()
        val cacheKey="$lang/$query/$minutes/"+images.mapNotNull(Ratings::artworkIdentity).sorted().joinToString("|")
        cache.get(cacheKey)?.takeIf { System.currentTimeMillis()-it.at<15*60_000L }?.let { return@withContext it.info }
        if(artOnly)artCache.get(cacheKey)?.takeIf { System.currentTimeMillis()-it.at<15*60_000L }?.let { return@withContext it.info }
        try {
            val result=fetch(key,lang,query,images,minutes,artOnly)
            ensureActive()
            (if(artOnly)artCache else cache).put(cacheKey,CacheEntry(System.currentTimeMillis(),result))
            result
        }catch(e:CancellationException){throw e}
        catch(_:Exception){null}
    }
    internal fun translatedTitles(d:JSONObject,language:String):List<String> =
        d.optJSONObject("translations")?.items("translations").orEmpty()
            .filter { it.str("iso_639_1")==language }
            .mapNotNull { it.optJSONObject("data")?.str("title") }.filter(String::isNotBlank).distinct()

    private fun <T> optionalSearch(block:()->T):T?=try{block()}catch(e:CancellationException){throw e}catch(_:Exception){null}

    private fun fetch(key:String,lang:String,q:TmdbQuery,images:List<String>,minutes:Int,artOnly:Boolean=false):TmdbInfo?{
        val deadline=if(artOnly)System.nanoTime()+TimeUnit.SECONDS.toNanos(7) else null
        fun get(path:String,params:Map<String,String>)=request(key,path,params,deadline)
        val endpoint=when(q.type){"movie"->"search/movie";"tv"->"search/tv";else->"search/multi"}
        fun search(language:String,page:Int=1):Pair<List<JSONObject>,Int>{
            val result=get(endpoint,mapOf("query" to q.title,"language" to language,"include_adult" to "false","page" to page.toString()))
            val records=result.items("results").map { item ->
                if(q.type!=null)item.put("media_type",q.type) else item
            }
            return records to result.optInt("total_pages",1)
        }
        val first=search(lang)
        var records=first.first
        var matches=candidates(q,records)
        // Popular titles often return several pages. An exact title and explicit year/episode are
        // stronger evidence than page count; inspect one further page when identity is unclear.
        if(first.second>1 && (matches.size!=1 || (q.year.isBlank() && q.season==null))){
            val second=optionalSearch { search(lang,2) }
            if(second!=null){records=records+second.first;matches=candidates(q,records)}
            if(first.second>2 && q.year.isBlank() && q.season==null && chooseByArtwork(matches,images)==null)return null
        }
        if(matches.isEmpty()){
            // Local titles may be Catalan even when the preferred metadata language is Spanish.
            for(language in listOf("ca-ES","en-US").filter { it!=lang }.take(2)){
                val extra=optionalSearch { search(language) } ?: continue
                records=records+extra.first
                matches=candidates(q,records)
                if(matches.isNotEmpty())break
            }
        }
        if(matches.isEmpty() && q.type!=null){
            val possible=records.filter { item ->
                item.optInt("id")>0 && !item.optBoolean("adult") &&
                    (q.year.isBlank() || q.type=="tv" || item.str("release_date").take(4)==q.year)
            }.distinctBy { it.optInt("id") }
            if(possible.size in 1..3){
                matches=possible.filter { item ->
                    val translations=optionalSearch { get("${q.type}/"+item.optInt("id")+"/translations",emptyMap()) }
                    val names=translations?.items("translations").orEmpty().filter { it.str("iso_639_1") in setOf("es","en","ca") }
                        .mapNotNull { it.optJSONObject("data")?.str(if(q.type=="movie")"title" else "name") }
                    names.any { normalize(ProgrammeIdentity.canonicalTitle(it,q.type=="tv"))==normalize(q.title) }
                }
            }
        }
        val match=matches.singleOrNull() ?: chooseByArtwork(matches,images) ?: run {
            if(q.type!="movie" || q.year.isNotBlank() || minutes !in 60..240 || matches.size !in 2..4 ||
                matches.any { it.optInt("id")<=0 })return null
            val runtimes=matches.associate { item ->
                val candidateId=item.optInt("id")
                candidateId to get("movie/$candidateId",mapOf("language" to lang)).optInt("runtime")
            }
            val chosen=chooseByRuntime(minutes,runtimes) ?: return null
            matches.singleOrNull { it.optInt("id")==chosen }
        } ?: return null
        val type=match.str("media_type")
        val id=match.optInt("id")
        if(id<=0)return null
        if(artOnly){
            // Search already includes poster and backdrop; only a requested episode needs another call.
            val episode=if(type=="tv" && q.season!=null && q.episode!=null)
                try { get("tv/$id/season/${q.season}/episode/${q.episode}",mapOf("language" to lang)) }
                catch(e:CancellationException){throw e} catch(_:Exception){null} else null
            val details=if(match.str("backdrop_path").isBlank() || match.str("poster_path").isBlank())
                try { get("$type/$id",mapOf("language" to lang)) }
                catch(e:CancellationException){throw e} catch(_:Exception){null} else null
            return TmdbInfo(poster=image(match.str("poster_path").ifBlank { details?.str("poster_path").orEmpty() },"w500"),
                fanart=image(match.str("backdrop_path").ifBlank { details?.str("backdrop_path").orEmpty() },"w780"),
                still=image(episode?.str("still_path").orEmpty(),"w780"),tmdbId=id,mediaType=type,
                year=match.str(if(type=="movie")"release_date" else "first_air_date").take(4),
                movieTitles=if(type=="movie")listOf(match.str("title"),match.str("original_title")).filter(String::isNotBlank).distinct() else emptyList(),
                displayTitle=match.str(if(type=="movie")"title" else "name"),episodeMatched=episode!=null)
        }
        val d=get("$type/$id",mapOf("language" to lang,
            "append_to_response" to if(type=="movie")"credits,release_dates,images,external_ids,translations" else "credits,content_ratings,images,external_ids",
            "include_image_language" to lang.substringBefore('-')+",null,en"))
        val episode=if(type=="tv" && q.season!=null && q.episode!=null)
            try { get("tv/$id/season/${q.season}/episode/${q.episode}",mapOf("language" to lang,"append_to_response" to "credits,external_ids")) }
            catch(e:CancellationException){throw e} catch(_:Exception){null} else null
        val credit=(episode ?: d).optJSONObject("credits") ?: JSONObject()
        val cast=credit.items("cast").take(5).map { it.str("name") }.filter(String::isNotBlank)
        val director=credit.items("crew").filter { it.str("job")=="Director" }.map { it.str("name") }.distinct()
        val credits=listOf(if(director.isEmpty())"" else "Dirección: "+director.joinToString(", "),
            if(cast.isEmpty())"" else "Reparto: "+cast.joinToString(", ")).filter(String::isNotBlank).joinToString(" · ")
        val age=if(type=="movie"){
            d.optJSONObject("release_dates")?.items("results")?.firstOrNull { it.str("iso_3166_1")=="ES" }
                ?.items("release_dates")?.map { it.str("certification") }?.filter(String::isNotBlank)?.distinct()?.singleOrNull().orEmpty()
        }else d.optJSONObject("content_ratings")?.items("results")?.firstOrNull { it.str("iso_3166_1")=="ES" }?.str("rating").orEmpty()
        val logos=d.optJSONObject("images")?.items("logos").orEmpty()
        val logo=logos.firstOrNull { it.str("iso_639_1")==lang.substringBefore('-') } ?: logos.firstOrNull()
        val vote=(episode ?: d).optDouble("vote_average",0.0)
        return TmdbInfo(if(type=="tv")episode?.str("overview").orEmpty() else d.str("overview"),image(d.str("poster_path"),"w500"),
            image(d.str("backdrop_path"),"w780"),image(episode?.str("still_path").orEmpty(),"w780"),
            image(logo?.str("file_path").orEmpty(),"w500"),d.items("genres").joinToString(", "){it.str("name")},
            d.str(if(type=="movie")"release_date" else "first_air_date").take(4),
            d.items("production_countries").joinToString(", "){it.str("iso_3166_1")},credits,age,
            if(vote>0)String.format(Locale.ROOT,"%.1f/10",vote) else "",id,type,if(q.episode!=null && episode==null)null else (episode ?: d).optJSONObject("external_ids")?.str("imdb_id"),
            movieTitles=if(type=="movie")(listOf(d.str("original_title"),d.str("title"))+translatedTitles(d,"en")).filter(String::isNotBlank).distinct() else emptyList(),
            displayTitle=d.str(if(type=="movie")"title" else "name"),episodeTitle=episode?.str("name").orEmpty(),
            episodeNumber=if(episode!=null)"T${q.season} E${q.episode}" else "",seriesDescription=if(type=="tv")d.str("overview") else "",episodeMatched=episode!=null)
    }
    fun allowsGuideField(context:Context,group:ChannelGroup?,field:Int):Boolean {
        val (list,station)=group?.preferred?.guideStation() ?: return false
        val prefs=one.tv.system.preferences.OnePreferences.sources(context)
        if(prefs.getString("map/block/$list/${station[0]}","")=="1")return false
        if(prefs.getString("map/field/$field/$list/${station[0]}","")=="-")return false
        if(field==2 || field==4){
            val key=(if(field==2)"thumb" else "fanart")+list
            if(prefs.getString(key,"")=="-")return false
        }
        return true
    }
    fun enrich(context:Context,show:GridProgramme,info:TmdbInfo?,allowDescription:Boolean=true):GridProgramme {
        if(info==null)return show
        val s=TmdbSettings(context)
        fun fill(value:String,extra:String,field:String)=if(value.isBlank() && s.on(field))extra else value
        return show.copy(description=if(allowDescription)fill(show.description,info.description,"synopsis") else show.description,genre=fill(show.genre,info.genre,"metadata"),
            year=fill(show.year,info.year,"metadata"),country=fill(show.country,info.country,"metadata"),
            credits=fill(show.credits,info.credits,"credits"),age=fill(show.age,info.age,"age"),score=fill(show.score,info.score,"score"))
    }
}
