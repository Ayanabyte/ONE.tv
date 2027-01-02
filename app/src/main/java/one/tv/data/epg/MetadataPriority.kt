package one.tv

import android.content.Context

/** Field-specific priority, independent of artwork and programme scheduling. */
internal object MetadataPriority {
    val fields=linkedMapOf("title" to "Título", "synopsis" to "Sinopsis", "episodeTitle" to "Título del capítulo",
        "episode" to "Temporada y episodio", "genre" to "Género", "year" to "Año", "country" to "País",
        "director" to "Dirección", "cast" to "Reparto", "age" to "Clasificación por edad", "score" to "Valoración")
    private val baseSources=listOf("epg","tmdb","trakt","tvdb")
    fun order(c:Context,field:String):List<String> {
        val sources=if(field=="age")baseSources+"local" else baseSources
        val saved=c.getSharedPreferences("metadata_priority",0).getString(field,"").orEmpty().split(",")
        return (saved.filter { it in sources }+sources).distinct()
    }
    fun label(source:String)=when(source){"epg"->"EPG · XMLTV / TDT";"tmdb"->"TMDB";"tvdb"->"TheTVDB";"local"->"OneTV-Ratings (IMDb)";else->"Trakt.tv"}
    fun move(c:Context,field:String,index:Int,delta:Int){
        val items=order(c,field).toMutableList()
        if(index !in items.indices || index+delta !in items.indices)return
        java.util.Collections.swap(items,index,index+delta)
        c.getSharedPreferences("metadata_priority",0).edit().putString(field,items.joinToString(",")).apply()
    }
    internal fun choose(order:List<String>,epg:String,tmdb:String,trakt:String,tvdb:String=""):String =
        order.map { when(it){"epg"->epg;"tmdb"->tmdb;"trakt"->trakt;"tvdb"->tvdb;else->""} }.firstOrNull(String::isNotBlank).orEmpty()

    fun enrich(c:Context,p:GridProgramme,t:TmdbInfo?,k:TraktInfo?,allowDescription:Boolean,v:TvdbMetadata?=null,local:CatalogMatch?=null):GridProgramme {
        val tr=k?.metadata
        val ts=TmdbSettings(c);val ks=TraktSettings(c)
        val vs=TvdbSettings(c)
        var usedTvdb=false
        fun select(field:String,base:String,a:String?,b:String?,toggle:String=field,tvdb:String?=null):String {
            val values=mapOf("epg" to base,"tmdb" to a.orEmpty().takeIf { ts.on(toggle) }.orEmpty(),
                "trakt" to b.orEmpty().takeIf { ks.on(toggle) }.orEmpty(),
                "tvdb" to tvdb.orEmpty().takeIf { vs.enabled && vs.metadataEnabled }.orEmpty(),
                "local" to if(field=="age")local?.age.orEmpty() else "")
            val chosen=order(c,field).firstOrNull { values[it].orEmpty().isNotBlank() }
            if(chosen=="tvdb")usedTvdb=true
            return chosen?.let { values[it] }.orEmpty()
        }
        val q=Tmdb.query(p)
        val isSeries=q?.type=="tv" || t?.mediaType=="tv" || k?.mediaType=="show" || v?.mediaType=="tv"
        val seriesDescriptions=listOf(t?.seriesDescription.orEmpty(),tr?.seriesDescription.orEmpty(),v?.seriesDescription.orEmpty()).filter(String::isNotBlank)
        val knownGeneral=seriesDescriptions.any { Tmdb.normalize(it)==Tmdb.normalize(p.description) }
        val hasEpisode=q?.episode!=null || t?.episodeMatched==true || tr?.episodeMatched==true || v?.episodeMatched==true
        val epgSynopsis=if(isSeries && knownGeneral)"" else p.description
        val exact=if(allowDescription)select("synopsis",epgSynopsis,
            t?.description?.takeIf { !isSeries || t?.episodeMatched==true },tr?.description?.takeIf { !isSeries || tr?.episodeMatched==true },
            tvdb=v?.description?.takeIf { !isSeries || v?.episodeMatched==true }) else p.description
        val fallback=if(isSeries && allowDescription && exact.isBlank())select("synopsis",
            p.description.takeIf { knownGeneral }.orEmpty(),t?.seriesDescription,tr?.seriesDescription,tvdb=v?.seriesDescription) else ""
        val synopsis=if(exact.isNotBlank())exact else if(fallback.isNotBlank())"Sinopsis de la serie: "+fallback else p.description
        val rawTitle=if(hasEpisode)q?.title ?: p.title else p.title
        val title=select("title",rawTitle,t?.displayTitle,tr?.displayTitle,"metadata",v?.title).ifBlank { p.title }
        val original=ProgrammeIdentity.of(p)
        val epgNumber=p.episode.ifBlank { if(q?.season!=null && q.episode!=null)"T${q.season} E${q.episode}" else "" }
        fun complete(value:String?):String?=value?.takeIf {
            val candidate=ProgrammeIdentity.parse(original.title,it)
            candidate.hasEpisode && ProgrammeIdentity.compatible(original,candidate)
        }
        // A season-only EPG value must not suppress a verified complete episode from another provider.
        val episode=select("episode",complete(epgNumber).orEmpty(),complete(t?.episodeNumber),complete(tr?.episodeNumber),
            "metadata",complete(v?.episodeNumber)).ifBlank {
            select("episode",epgNumber,t?.episodeNumber,tr?.episodeNumber,"metadata",v?.episodeNumber)
        }
        val subtitle=select("episodeTitle",p.subtitle.ifBlank {
            if(hasEpisode) p.title.substringAfter(Regex("(?i)\\b(?:T|S)\\s*\\d{1,2}\\s*E\\s*\\d{1,3}\\b").find(p.title)?.value ?: p.title,"").trim(' ','-',':') else ""
        },t?.episodeTitle,tr?.episodeTitle,"metadata",v?.episodeTitle)
        fun credit(s:String,label:String)=s.split(" · ").firstOrNull { it.startsWith(label,true) }.orEmpty()
        val director=select("director",credit(p.credits,"Dirección:"),credit(t?.credits.orEmpty(),"Dirección:"),credit(tr?.credits.orEmpty(),"Dirección:"),"credits",credit(v?.credits.orEmpty(),"Dirección:"))
        val cast=select("cast",credit(p.credits,"Reparto:"),credit(t?.credits.orEmpty(),"Reparto:"),credit(tr?.credits.orEmpty(),"Reparto:"),"credits",credit(v?.credits.orEmpty(),"Reparto:"))
        val others=p.credits.split(" · ").filter { it.isNotBlank() && !it.startsWith("Dirección:",true) && !it.startsWith("Reparto:",true) }
        return p.copy(title=title,description=synopsis,subtitle=subtitle,episode=episode,
            genre=select("genre",p.genre,t?.genre,tr?.genre,"metadata",v?.genre),year=select("year",p.year,t?.year,tr?.year,"metadata",v?.year),
            country=select("country",p.country,t?.country,tr?.country,"metadata",v?.country),credits=(listOf(director,cast)+others).filter(String::isNotBlank).joinToString(" · "),
            age=select("age",p.age,t?.age,tr?.age,tvdb=v?.age),score=select("score",p.score,t?.score,tr?.score),metadataTvdb=usedTvdb)
    }
}
