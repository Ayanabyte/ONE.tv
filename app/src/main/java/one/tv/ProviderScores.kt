package one.tv

import org.json.JSONObject

/** Persist plain provider scores; never infer official accolades from percentages. */
internal object ProviderScores {
    data class Badge(val source:String,val note:String,val icon:String,val short:String,val description:String)
    private val sources=listOf("IMDb","Rotten Tomatoes Certified Fresh","Rotten Tomatoes","Popcornmeter Verified Hot","Popcornmeter","Metacritic")
    private fun percent(raw:String):Int?=raw.trim().removeSuffix("%").toIntOrNull()?.takeIf { it in 0..100 }
    fun parse(raw:String):List<Badge>{
        val parsed=raw.split('·').mapNotNull { item->
            val value=item.trim()
            val name=sources.firstOrNull { value.startsWith(it+" ") } ?: return@mapNotNull null
            val note=value.removePrefix(name).trim().substringBefore('/')
            when(name){
                "IMDb"->note.toDoubleOrNull()?.takeIf { it in 0.0..10.0 }?.let { Badge(name,note,"imdb","IMDb",name) }
                "Metacritic"->percent(note)?.let { Badge(name,it.toString(),"metacritic","MC",name) }
                else->percent(note)?.let {
                    val audience=name.startsWith("Popcornmeter")
                    val verified=audience && name.endsWith("Verified Hot") && it>=80
                    val certified=!audience && name.endsWith("Certified Fresh") && it>=70
                    val icon=when { verified->"rt-verified";certified->"rt-certified";audience && it>=60->"rt-hot";audience->"rt-stale";it>=60->"rt-fresh";else->"rt-rotten" }
                    val label=when(icon){"rt-verified"->"Popcornmeter · Verified Hot";"rt-certified"->"Tomatometer · Certified Fresh";"rt-hot"->"Popcornmeter · Hot";"rt-stale"->"Popcornmeter · Stale";"rt-fresh"->"Tomatometer · Fresh";else->"Tomatometer · Rotten"}
                    Badge(if(audience)"Popcornmeter" else "Rotten Tomatoes","$it%",icon,if(audience)"POP" else "RT",label)
                }
            }
        }
        return parsed.distinctBy { it.source }.sortedBy { listOf("IMDb","Rotten Tomatoes","Popcornmeter","Metacritic").indexOf(it.source) }
    }
    fun merge(primary:String,extra:String):String {
        // MDBList supplies audience ratings unavailable in OMDb, and may supply explicit accolades.
        val a=parse(primary);val b=parse(extra)
        val all=(b+a).distinctBy { it.source }.sortedBy { listOf("IMDb","Rotten Tomatoes","Popcornmeter","Metacritic").indexOf(it.source) }
        return all.joinToString(" · "){ badge->
            val name=when(badge.icon){"rt-certified"->"Rotten Tomatoes Certified Fresh";"rt-verified"->"Popcornmeter Verified Hot";else->badge.source}
            "$name "+badge.note
        }+if(b.isNotEmpty())" · MDBList" else ""
    }
    fun mdbList(data:JSONObject,id:String):String {
        if(data.optString("imdbid")!=id && data.optString("imdb_id")!=id)return ""
        val a=data.optJSONArray("ratings") ?: return ""
        val result=mutableListOf<String>()
        for(i in 0 until a.length()){
            val item=a.optJSONObject(i) ?: continue
            val source=item.optString("source").lowercase()
            val n=item.optString("value").toDoubleOrNull() ?: continue
            if(!n.isFinite())continue
            val status=item.optString("status").lowercase().replace('_',' ').replace('-',' ')
            when(source){
                "imdb"->if(n in 0.0..10.0)result.add("IMDb "+String.format(java.util.Locale.ROOT,"%.1f",n)+"/10")
                "metacritic"->if(n in 0.0..100.0 && n%1==0.0)result.add("Metacritic ${n.toInt()}/100")
                "tomatoes"->if(n in 0.0..100.0 && n%1==0.0){
                    val official=status=="certified fresh" || item.optBoolean("certified_fresh",false)
                    result.add("Rotten Tomatoes"+(if(official)" Certified Fresh" else "")+" ${n.toInt()}%")
                }
                "popcorn","tomatoesaudience"->if(n in 0.0..100.0 && n%1==0.0){
                    val official=status=="verified hot" || item.optBoolean("verified_hot",false)
                    result.add("Popcornmeter"+(if(official)" Verified Hot" else "")+" ${n.toInt()}%")
                }
            }
        }
        return result.joinToString(" · ")
    }
}
