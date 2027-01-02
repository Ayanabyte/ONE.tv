package one.tv

internal data class GuideArtworkCandidate(val url:String,val source:String)
internal data class GuideArtworkLookup(val candidates:List<GuideArtworkCandidate> = emptyList(),val diagnostics:List<String> = emptyList(),val episode:ProgrammeIdentity?=null,val identityUrls:List<String> = emptyList())
internal data class ArtworkEvent(val start:Long,val end:Long,val title:String,val episode:String="")

/** Join artwork from a separate XMLTV feed without changing the programme schedule.
 * Require the same normalized title, compatible episode and overlapping airtime.
 * If several transmissions fit, accept only an unambiguous exact interval/start.
 */
internal object ProgrammeArtworkMatch {
    fun select(anchor:GridProgramme,events:List<ArtworkEvent>):Int? {
        val identity=ProgrammeIdentity.of(anchor)
        if(identity.title.isBlank() || anchor.end<=anchor.start)return null
        val valid=events.indices.filter { index ->
            val event=events[index]
            val overlap=minOf(anchor.end,event.end)-maxOf(anchor.start,event.start)
            val short=minOf(anchor.end-anchor.start,event.end-event.start)
            val found=ProgrammeIdentity.parse(event.title,event.episode)
            val compatible=ProgrammeIdentity.compatible(identity,found) ||
                (identity.conflict && !found.conflict && !found.isSeries && ProgrammeIdentity.matchingTitle(identity,found))
            compatible && event.end>event.start && overlap>0 &&
                overlap*2>=short && (kotlin.math.abs(anchor.start-event.start)<=30*60000L ||
                    overlap*2>=maxOf(anchor.end-anchor.start,event.end-event.start))
        }
        return valid.filter { events[it].start==anchor.start && events[it].end==anchor.end }.singleOrNull()
            ?: valid.filter { events[it].start==anchor.start }.singleOrNull()
            ?: valid.singleOrNull()
    }
}

internal class GuideResolver(private val store:Catalog) {
    fun order(kind:Int,field:Int):MutableList<String> {
        val positions=store.prefs.getString("${kind}rank$field","").orEmpty().split(",")
            .withIndex().associate { it.value to it.index }
        return store.rows("SELECT id,url FROM sources WHERE k=? ORDER BY id",kind.toString())
            .filter { row -> store.flag("on"+row[0]) &&
                (field<0 || store.flag("$field/"+row[0])) &&
                (row[1]!=NativeGuideStore.URL || field !in 2..4) }
            .sortedWith(compareBy<Array<String>> { positions[it[0]] ?: Int.MAX_VALUE }
                .thenBy { it[1]==NativeGuideStore.URL })
            .map { it[0] }.toMutableList()
    }
    fun ranked(list:String,field:Int):List<String>{
        val available=order(2,field)
        if(list=="tdt" && field==1)return available
        val key=when(field){2 -> "thumb";4 -> "fanart";else -> "guide"}
        val chosen=store.prefs.getString(key+list,"").orEmpty()
        if(chosen=="-")return emptyList()
        val fill=store.flag(if(list=="tdt" && field==0)"fillprogramtdt" else "fill$list")
        if(chosen.isNotEmpty()){
            if(available.remove(chosen))available.add(0,chosen)
            else if(!fill)return emptyList()
        }
        return if(fill)available else available.take(1)
    }
    private val identities by lazy { GuideChannelIdentity(store.ctx) }

    fun match(list:String,ch:Array<String>,source:String):String = matchField(list,ch,source,0)

    fun matchField(list:String,ch:Array<String>,source:String,field:Int):String {
        if(field!=0){
            val explicit=store.prefs.getString("map/image/$field/$list/$source/${ch[0]}","").orEmpty()
            if(explicit.isNotEmpty() && store.prefs.getString("map/field/$field/$list/${ch[0]}","")==source)return explicit
        }

        val manual=store.prefs.getString("map/$list/$source/${ch[0]}","").orEmpty()
        if(manual=="-")return ""
        if(manual.isNotBlank() || !store.flag("auto$list"))return manual
        if(list=="tdt"){
            if(store.rows("SELECT id FROM sources WHERE id=? AND url=?",source,NativeGuideStore.URL).isNotEmpty()){
                val exact=store.rows("SELECT id FROM channels WHERE s=? AND id=?",source,ch[0]).firstOrNull()
                if(exact!=null)return exact[0]
                // With a real provider identity, do not guess between duplicate names.
                if(ch[0].startsWith("tdt/"))return ""
            }
            return matchTerrestrial(ch[1],source)
        }
        if(store.rows("SELECT id FROM channels WHERE s=? AND id=?",source,ch[0]).isNotEmpty())return ch[0]

        return matchNames(listOf(ch[1],ch[2],ch[0]),source)
    }

    private data class NameIndex(val exact:Map<String,String>,val aliases:Map<String,String>,val canonical:Map<String,String>,val ids:Map<String,String>)
    private data class SourceVersion(val source:String,val stamp:String)
    private val sourceNames=object:android.util.LruCache<SourceVersion,NameIndex>(60000){
        override fun sizeOf(key:SourceVersion,value:NameIndex)=value.exact.size+value.aliases.size+value.canonical.size+value.ids.size+1
    }

    @Synchronized private fun namesFor(source:String):NameIndex {
        val version=SourceVersion(source,store.rows("SELECT stamp FROM sources WHERE id=?",source)
            .firstOrNull()?.first().orEmpty())
        sourceNames.get(version)?.let { return it }
        val exact=HashMap<String,String>()
        val aliases=HashMap<String,String>()
        val canonical=HashMap<String,String>()
        val ids=HashMap<String,String>()
        fun remember(index:MutableMap<String,String>,name:String,id:String){
            if(name.isEmpty())return
            val previous=index.putIfAbsent(name,id)
            if(previous!=null && previous!=id)index[name]=""
        }
        store.db.rawQuery("SELECT id,name,alias FROM channels WHERE s=?",arrayOf(source)).use { cursor ->
            while(cursor.moveToNext()){
                val id=cursor.getString(0)
                remember(ids,id.lowercase(java.util.Locale.ROOT),id)
                val display=cursor.getString(1).orEmpty()
                val alias=cursor.getString(2).orEmpty()
                for(name in listOf(display,alias)){
                    remember(exact,Catalog.norm(name),id)
                    remember(aliases,epgName(name),id)
                }
                remember(canonical,identities.resolve(listOf(id,display,alias)),id)
            }
        }
        return NameIndex(exact,aliases,canonical,ids).also { sourceNames.put(version,it) }
    }

    private fun matchTerrestrial(name:String,source:String):String {
        return matchNames(listOf(name),source)
    }

    private fun matchNames(names:List<String>,source:String):String {
        val index=namesFor(source)
        // Prefer exact names; never silently choose one of two equally valid channels.
        val exact=names.mapNotNull { index.exact[Catalog.norm(it)] }.distinct()
        if(exact.isNotEmpty())return exact.singleOrNull().orEmpty()
        val canonical=identities.resolve(names)
        if(canonical.isNotEmpty()){
            // A qualified canonical XMLTV ID is stronger than an ambiguous regional alias.
            index.ids[canonical.lowercase(java.util.Locale.ROOT)]?.takeIf(String::isNotBlank)?.let { return it }
            if(index.canonical.containsKey(canonical))return index.canonical[canonical].orEmpty()
        }
        val hits=names.mapNotNull { index.aliases[epgName(it)] }.distinct()
        return hits.singleOrNull().orEmpty()
    }

    private fun epgName(name:String):String = when(val key=groupName(name)){
        "a3","a3tv","antena3tv","a3uhd","antena3uhd" -> "antena3"
        "t5","tele5","t5uhd","telecincouhd" -> "telecinco"
        "la6","sexta","lasextauhd" -> "lasexta"
        "tve1","la1tve","la1uhd","tveuhd" -> "la1"
        "tve2","la2tve" -> "la2"
        "2cat","la2cat","tve2cat","la2cataluna" -> "la2catalunya"
        "tdp","tdpuhd","teledeporteuhd" -> "teledeporte"
        "fdf","factoriaficcion" -> "factoriadeficcion"
        "tve24h","rtve24h","canal24h","canal24horas","24horas" -> "24h"
        else -> key.replace(Regex("(?:uhd|fhd|hd|sd)$"), "")
    }

    private val colourTag=Regex("""\[\s*/?\s*COLOR(?:\s+[^\x5D\r\n]*)?\s*]""",RegexOption.IGNORE_CASE)
    private fun plain(value:String)=colourTag.replace(value,"").trim()

    fun rankedChannel(list:String,field:Int,station:Array<String>):List<String>{
        if(store.prefs.getString("map/block/$list/${station[0]}","")=="1")return emptyList()
        // An explicitly selected image feed (or disabled artwork) takes precedence
        // over manual channel links; those links still resolve channel IDs.
        if(field in 1..4){
            val override=store.prefs.getString("map/field/$field/$list/"+station[0],"").orEmpty()
            if(override=="-")return emptyList()
            if(override.isNotEmpty()){
                val available=order(2,field)
                val explicit=order(2,-1).contains(override) && (field==1 || store.rows("SELECT id FROM sources WHERE id=? AND url=?",override,NativeGuideStore.URL).isEmpty())
                if(explicit){available.remove(override);available.add(0,override)}
                else if(!store.flag("fill$list"))return emptyList()
                return if(store.flag("fill$list"))available else available.take(1)
            }
            val key=(if(field==2)"thumb" else "fanart")+list
            if(field in listOf(2,4) && store.prefs.getString(key,"").orEmpty().isNotEmpty())return ranked(list,field)
        }
        val linked=order(2,field).filter { source ->
            prefsMapping(list,source,station[0]).let { it.isNotBlank() && it!="-" }
        }
        val primary=store.prefs.getString("map/primary/$list/${station[0]}","").orEmpty()
        if(field==0 && primary.isNotEmpty()){
            // A channel-level choice overrides the global programme role, not the source's enabled state.
            val chosen=order(2,-1).filter { it==primary }
            if(!store.flag(if(list=="tdt")"fillprogramtdt" else "fill$list"))return chosen
            return (chosen+linked+ranked(list,field)).distinct()
        }
        return (linked.sortedBy { it!=primary }+ranked(list,field)).distinct()
    }

    private fun prefsMapping(list:String,source:String,id:String)=
        store.prefs.getString("map/$list/$source/$id","").orEmpty()

    private fun compatible(base:Array<String>,other:Array<String>):Boolean {
        val title=Catalog.norm(plain(base[2]))
        if(title.isEmpty() || Catalog.norm(plain(other[2]))!=title)return false
        if(base[5].isNotEmpty() && other[5].isNotEmpty() && base[5]!=other[5])return false
        val a=base[0].toLong()
        val b=base[1].toLong()
        val start=other[0].toLong()
        val end=other[1].toLong()
        return (minOf(b,end)-maxOf(a,start))*2>=maxOf(b-a,end-start)
    }
    @JvmOverloads fun grid(list:String,ch:Array<String>,start:Long,end:Long,landscapeOverride:Boolean?=null):List<GridProgramme>{
        val ids=mutableMapOf<String,String>()
        val decorated=mutableMapOf<String,List<Array<String>>>()
        fun rows(source:String,field:Int=0):List<Array<String>> = decorated.getOrPut("$field/$source"){
            val id=ids.getOrPut("$field/$source"){matchField(list,ch,source,field)}
            if(id.isEmpty()) emptyList() else store.rows(
                """SELECT p.a,p.b,p.title,p.description,p.image,p.uid,
                    d.age,d.score,d.quality,d.audio,d.accessibility,
                    e.subtitle,e.episode,e.genre,e.year,e.country,e.credits,e.descriptors,art.poster,art.fanart,opts.posters,opts.fanarts,opts.unknowns FROM shows p
                    LEFT JOIN show_image_options opts ON opts.s=p.s AND opts.id=p.id AND opts.a=p.a
                    LEFT JOIN show_artwork art ON art.s=p.s AND art.id=p.id AND art.a=p.a
                    LEFT JOIN show_details d ON d.s=p.s AND d.id=p.id AND d.a=p.a
                    LEFT JOIN show_editorial e ON e.s=p.s AND e.id=p.id AND e.a=p.a
                    WHERE p.s=? AND p.id=? AND p.a<? AND p.b>? ORDER BY p.a LIMIT 600""",
                source,id,end.toString(),start.toString())
        }
        val schedule=mutableListOf<Array<String>>()
        for(source in rankedChannel(list,0,ch)){
            for(row in rows(source)){
                if(schedule.none { it[0].toLong()<row[1].toLong() && it[1].toLong()>row[0].toLong() })
                    schedule.add(row)
            }
        }
        val descriptions=rankedChannel(list,1,ch)
        val episodeSources=(rankedChannel(list,0,ch).map { it to 0 }+descriptions.map { it to 1 }+
            rankedChannel(list,2,ch).map { it to 2 }+rankedChannel(list,4,ch).map { it to 4 }).distinct()
        val fanart=landscapeOverride ?: (store.prefs.getString("epg_artwork","poster")=="fanart")
        val images=if(store.flag("images")&&store.flag("epg"))rankedChannel(list,if(fanart)4 else 2,ch) else emptyList()
        return schedule.sortedBy { it[0].toLong() }.map { row ->
            // The schedule may come from native DVB or an artwork-only XMLTV feed.
            // Match editorial data by programme identity and overlapping airtime, not
            // literal title (which may contain season/episode suffixes).
            val anchor=GridProgramme(row[0].toLong(),row[1].toLong(),plain(row[2]),"","","","","","","",
                subtitle=plain(row[11]),episode=row[12])
            val identity=ProgrammeIdentity.of(anchor)
            val editorial=descriptions.mapNotNull { source ->
                val options=rows(source,1).filter { candidate ->
                    ProgrammeIdentity.compatible(identity,ProgrammeIdentity.parse(plain(candidate[2]),candidate[12],plain(candidate[11])))
                }
                ProgrammeArtworkMatch.select(anchor,options.map {
                    // The title was already checked including the explicit subtitle above.
                    val candidateIdentity=ProgrammeIdentity.parse(plain(it[2]),it[12],plain(it[11]))
                    ArtworkEvent(it[0].toLong(),it[1].toLong(),candidateIdentity.title,
                        candidateIdentity.season?.let { season -> "T$season" }.orEmpty() +
                            candidateIdentity.episode?.let { number -> " E$number" }.orEmpty())
                })?.let { options[it] }
            }
            // A schedule can lack numbering even when an enabled XMLTV image/alternate
            // schedule source knows it. Match the actual broadcast, not merely the series.
            val chapter=if(identity.hasEpisode || identity.conflict)null else episodeSources.mapNotNull { (source,field)->
                val options=rows(source,field).filter { candidate->
                    val candidateIdentity=ProgrammeIdentity.parse(plain(candidate[2]),candidate[12],plain(candidate[11]))
                    candidateIdentity.hasEpisode && ProgrammeIdentity.compatible(identity,candidateIdentity)
                }
                ProgrammeArtworkMatch.select(anchor,options.map {
                    val candidateIdentity=ProgrammeIdentity.parse(plain(it[2]),it[12],plain(it[11]))
                    ArtworkEvent(it[0].toLong(),it[1].toLong(),candidateIdentity.title,
                        "T${candidateIdentity.season} E${candidateIdentity.episode}")
                })?.let { match -> options[match].let { ProgrammeIdentity.parse(plain(it[2]),it[12],plain(it[11])) } }
            }.distinctBy { it.season to it.episode }.singleOrNull()
            fun editorialValue(index:Int)=editorial.firstOrNull { it[index].isNotBlank() }?.get(index).orEmpty()
            fun fill(index:Int)=row[index].ifBlank { editorialValue(index) }
            fun parseUrls(encoded:String):List<String>{
                if(encoded.isEmpty())return emptyList()
                return try {
                    val array=org.json.JSONArray(encoded)
                    List(array.length().coerceAtMost(8)){array.getString(it)}
                }catch(_:org.json.JSONException){emptyList()}
            }
            val candidates=buildList {
                for(source in images){
                    val candidate=rows(source,if(fanart)4 else 2).singleOrNull { compatible(row,it) } ?: continue
                    // Prefer explicitly classified images, then every untyped image.
                    // The decoder checks their actual aspect ratio before displaying.
                    add(candidate[if(fanart)19 else 18])
                    addAll(parseUrls(candidate[if(fanart)21 else 20]))
                    add(candidate[4])
                    addAll(parseUrls(candidate[22]))
                }
            }.filter(String::isNotBlank).distinct().take(16)
            GridProgramme(row[0].toLong(),row[1].toLong(),plain(row[2]),plain(editorialValue(3).ifBlank { if(store.prefs.getString("map/field/1/$list/${ch[0]}","")=="-")"" else row[3] }),
                candidates.firstOrNull().orEmpty(),fill(6),fill(7),row[8],row[9],row[10],
                plain(fill(11)).ifBlank { chapter?.subtitle.orEmpty() },chapter?.let { "T${it.season} E${it.episode}" } ?: fill(12),fill(13),fill(14),fill(15),fill(16),fill(17),candidates.drop(1))
        }
    }

    /** Lightweight daily widget scan. Only schedule and editorial fields, no artwork
     * lookups or network work. The chosen schedule still owns title and airtime. */
    fun dashboardSchedule(list:String,ch:Array<String>,start:Long,end:Long):List<GridProgramme>{
        val bySource=mutableMapOf<String,List<GridProgramme>>()
        fun rows(source:String,field:Int):List<GridProgramme> = bySource.getOrPut("$field/$source"){
            val id=matchField(list,ch,source,field)
            if(id.isBlank())emptyList() else store.rows(
                """SELECT p.a,p.b,p.title,p.description,COALESCE(e.subtitle,''),COALESCE(e.episode,''),
                    COALESCE(e.genre,''),COALESCE(e.year,'') FROM shows p
                    LEFT JOIN show_editorial e ON e.s=p.s AND e.id=p.id AND e.a=p.a
                    WHERE p.s=? AND p.id=? AND p.a<? AND p.b>? ORDER BY p.a LIMIT 600""",
                source,id,end.toString(),start.toString()).map { r ->
                GridProgramme(r[0].toLong(),r[1].toLong(),plain(r[2]),plain(r[3]),"","","","","","",
                    subtitle=plain(r[4]),episode=r[5],genre=r[6],year=r[7])
            }
        }
        val schedule=mutableListOf<GridProgramme>()
        val ranked=rankedChannel(list,0,ch)
        for(source in ranked){
            for(row in rows(source,0)){
                if(row.title.isNotBlank() && schedule.none { it.start<row.end && it.end>row.start })schedule.add(row)
            }
        }
        if(schedule.isEmpty())return emptyList()
        // Native DVB often has no category. Read editorial evidence only from
        // enabled programme/description sources; never change its schedule.
        val editorial=(ranked.map { it to 0 }+rankedChannel(list,1,ch).map { it to 1 }).distinct()
            .map { (source,field)-> rows(source,field).let { entries -> entries to entries.map { ArtworkEvent(it.start,it.end,it.title,it.episode) } } }
        return schedule.sortedBy { it.start }.map { row ->
            if(row.description.isNotBlank() && row.genre.isNotBlank() && (row.episode.isNotBlank() || !DashboardProgrammes.genre(row,"serie","series")))return@map row
            val matches=editorial.mapNotNull { (entries,events) ->
                ProgrammeArtworkMatch.select(row,events)?.let { entries[it] }
            }
            row.copy(
                description=row.description.ifBlank { matches.firstOrNull { it.description.isNotBlank() }?.description.orEmpty() },
                genre=row.genre.ifBlank { matches.firstOrNull { it.genre.isNotBlank() }?.genre.orEmpty() },
                episode=row.episode.ifBlank { matches.firstOrNull { it.episode.isNotBlank() }?.episode.orEmpty() },
                subtitle=row.subtitle.ifBlank { matches.firstOrNull { it.subtitle.isNotBlank() }?.subtitle.orEmpty() },
                year=row.year.ifBlank { matches.firstOrNull { it.year.isNotBlank() }?.year.orEmpty() }
            )
        }
    }

    /** Widget-specific lookup: not gated by the full guide's thumbnail toggle or its schedule source. */
    fun artworkFor(list:String,ch:Array<String>,show:GridProgramme,landscape:Boolean):GuideArtworkLookup{
        val field=if(landscape)4 else 2
        if(!store.flag("images"))return GuideArtworkLookup(diagnostics=listOf("Imágenes desactivadas"))
        val sources=rankedChannel(list,field,ch).take(8)
        if(sources.isEmpty())return GuideArtworkLookup(diagnostics=listOf("Sin fuentes EPG activas para este formato"))
        val names=store.rows("SELECT id,name FROM sources WHERE k=2").associate { it[0] to it[1] }
        val candidates=mutableListOf<GuideArtworkCandidate>()
        val diagnostics=mutableListOf<String>()
        val episodeMatches=mutableListOf<ProgrammeIdentity>()
        val identityUrls=mutableListOf<String>()
        fun urls(raw:String):List<String> = try{
            val entries=org.json.JSONArray(raw)
            List(entries.length().coerceAtMost(8)){entries.getString(it)}
        }catch(_:org.json.JSONException){emptyList()}
        val anchor=ProgrammeIdentity.of(show)
        val columns="""SELECT p.a,p.b,p.title,e.episode,art.poster,art.fanart,opts.posters,opts.fanarts,p.image,opts.unknowns,e.subtitle
                FROM shows p LEFT JOIN show_editorial e ON e.s=p.s AND e.id=p.id AND e.a=p.a
                LEFT JOIN show_artwork art ON art.s=p.s AND art.id=p.id AND art.a=p.a
                LEFT JOIN show_image_options opts ON opts.s=p.s AND opts.id=p.id AND opts.a=p.a"""
        fun event(row:Array<String>)=ArtworkEvent(row[0].toLong(),row[1].toLong(),row[2],row[3])
        fun art(row:Array<String>,wide:Boolean):List<String>{
            val preferred=(listOf(row[if(wide)5 else 4])+urls(row[if(wide)7 else 6])).filter(String::isNotBlank).distinct()
            val opposite=(listOf(row[if(wide)4 else 5])+urls(row[if(wide)6 else 7])).filter(String::isNotBlank).toSet()
            // Unknown-format images may be inspected; a declared poster is not a fanart candidate.
            val unknown=(listOf(row[8])+urls(row[9])).filter { it.isNotBlank() && it !in opposite }
            return (preferred+unknown).distinct()
        }
        for(source in sources){
            val label=names[source].orEmpty().ifBlank { "EPG #"+source }
            val id=matchField(list,ch,source,field)
            val rows=if(id.isBlank())emptyList() else store.rows("$columns WHERE p.s=? AND p.id=? AND p.a<? AND p.b>? ORDER BY p.a LIMIT 48",
                source,id,show.end.toString(),show.start.toString())
            val match=ProgrammeArtworkMatch.select(show,rows.map(::event))
            var row=match?.let { rows[it] }
            var generic=false
            if(row==null && store.flag("fill$list") && store.flag("auto$list") &&
                store.prefs.getString("map/$list/$source/${ch[0]}","").orEmpty().isBlank() &&
                store.prefs.getString("map/field/$field/$list/${ch[0]}","").orEmpty().isBlank()){
                // A missing channel alias or conflicting episode numbering must not discard generic
                // art from an exact, simultaneous programme in the same enabled feed.
                val hits=store.rows("$columns WHERE p.s=? AND p.title=? COLLATE NOCASE AND p.a>=? AND p.a<=? AND p.b>? LIMIT 13",
                    source,anchor.title,(show.start-10*60000L).toString(),(show.start+10*60000L).toString(),show.start.toString())
                val valid=hits.filter {
                    val candidate=ProgrammeIdentity.parse(it[2],it[3],it[10])
                    val e=event(it)
                    !candidate.isSeries && !candidate.conflict && ProgrammeIdentity.matchingTitle(anchor,candidate) &&
                        (minOf(show.end,e.end)-maxOf(show.start,e.start))*2>=minOf(show.end-show.start,e.end-e.start)
                }
                // Do not guess if simultaneous broadcasts have different artwork or if results are truncated.
                if(hits.size<13 && valid.isNotEmpty() && valid.map { art(it,landscape) }.distinct().size==1){
                    row=valid.first();generic=true
                }
            }
            // The XML's separate title index contains only recurring generic images,
            // not a schedule or an episode identity. Respect channel/source/format selection.
            val archived=if(id.isNotBlank() && store.flag("fill$list") && !anchor.conflict){
                val key=Catalog.norm(anchor.title)
                val column=if(landscape)"fanart" else "poster"
                store.rows("SELECT $column FROM generic_artwork WHERE s=? AND id=? AND title=? AND last>=?",
                    source,id,key,java.time.LocalDate.now().minusDays(14).toString())
                    .singleOrNull()?.firstOrNull().orEmpty()
            }else ""
            if(row==null){
                if(archived.isNotBlank()){
                    candidates.add(GuideArtworkCandidate(archived,"$label · imagen general"))
                    diagnostics.add("$label: imagen general de emisiones anteriores (canal: $id)")
                    continue
                }
                diagnostics.add(if(id.isBlank())"$label: canal sin correspondencia" else "$label: no coincide título/horario/episodio")
                continue
            }
            val identity=ProgrammeIdentity.parse(row[2],row[3],row[10])
            if(!generic && identity.hasEpisode)episodeMatches.add(identity)
            identityUrls.addAll(art(row,true)+art(row,false))
            val found=art(row,landscape)
            diagnostics.add("$label: ${found.size} URL ${if(generic)"(título y horario)" else "(canal: $id)"}")
            found.forEach { candidates.add(GuideArtworkCandidate(it,label)) }
            if(archived.isNotBlank() && archived !in found)candidates.add(GuideArtworkCandidate(archived,"$label · imagen general"))
        }
        return GuideArtworkLookup(candidates.distinctBy { it.url }.take(16),diagnostics,
            episodeMatches.distinctBy { it.season to it.episode }.singleOrNull(),identityUrls.distinct().take(24))
    }

    fun current(list:String,ch:Array<String>,now:Long):Array<String>{
        val result=arrayOf("","","","","","",ch[3])
        val ids=mutableMapOf<String,String>()
        for(field in 0..3){
            if(field in 1..2 && result[0].isBlank())continue
            if(field==2 && !store.flag("images"))continue
            for(source in rankedChannel(list,field,ch)){
                val id=ids.getOrPut("$field/$source"){matchField(list,ch,source,field)}
                if(id.isEmpty())continue
                if(field==3){
                    val logo=store.rows("SELECT logo FROM channels WHERE s=? AND id=? AND logo!=''",source,id).firstOrNull() ?: continue
                    result[6]=logo[0]
                    break
                }
                val start=if(field==0)now.toString() else result[0]
                val end=if(field==0)(now+1).toString() else result[1]
                val hits=store.rows("SELECT p.a,p.b,p.title,p.description,COALESCE(NULLIF(art.poster,''),p.image),p.uid FROM shows p LEFT JOIN show_artwork art ON art.s=p.s AND art.id=p.id AND art.a=p.a WHERE p.s=? AND p.id=? AND p.a<? AND p.b>? ORDER BY p.a DESC",source,id,end,start)
                if(field==0){
                    val anchor=hits.firstOrNull() ?: continue
                    for(i in listOf(0,1,2,5))result[i]=anchor[i]
                }else{
                    val value=hits.singleOrNull { compatible(result,it) }?.get(field+2).orEmpty()
                    if(value.isEmpty())continue
                    result[field+2]=value
                }
                break
            }
        }
        result[2]=plain(result[2])
        result[3]=plain(result[3])
        return result
    }
}
