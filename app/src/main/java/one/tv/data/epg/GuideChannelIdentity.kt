package one.tv

import android.content.Context
import java.util.Locale

/** Shared XMLTV identity from the same manifest used by the logo library.
 * Ambiguous aliases are discarded rather than guessed. Local DVB IDs never become XMLTV IDs.
 */
internal class GuideChannelIdentity(context:Context) {
    private val ids=HashMap<String,String>()
    private val aliases=HashMap<String,String>()

    private fun remember(map:MutableMap<String,String>,key:String,id:String){
        if(key.isBlank())return
        val old=map.putIfAbsent(key,id)
        if(old!=null && old!=id)map[key]=""
    }

    init {
        val paths=HashMap<String,String>()
        try {
            context.assets.open("asset-library.tsv").bufferedReader().useLines { lines ->
                lines.filterNot { it.startsWith("#") }.forEach { line ->
                    val p=line.split('\t')
                    if(p.size>=5 && p[0].startsWith("canales/") && p[3].isNotBlank()){
                        val id=p[3].lowercase(Locale.ROOT)
                        paths[p[0]]=id
                        remember(ids,id,id)
                        remember(aliases,groupName(id),id)
                        // Region suffixes in our manifest are XMLTV identifiers, not channel names.
                        if(id.endsWith(".es") || id.endsWith(".cat"))
                            remember(aliases,groupName(id.substringBeforeLast('.')),id)
                    }
                }
            }
            context.assets.open("channel-logos.tsv").bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val p=line.split('\t',limit=2)
                    if(p.size==2)paths[p[1]]?.let { remember(aliases,groupName(p[0]),it) }
                }
            }
        } catch (_:java.io.IOException) { /* Exact source IDs/names still work. */ }
    }

    fun resolve(values:List<String>):String {
        val explicit=values.mapNotNull { ids[it.trim().lowercase(Locale.ROOT)] }.distinct()
        // A full XMLTV ID is stronger than an advertising or display name.
        val qualified=explicit.filter { '.' in it }
        if(qualified.isNotEmpty())return qualified.singleOrNull().orEmpty()
        val matches=(explicit+values.mapNotNull { aliases[groupName(it)] }).distinct()
        return matches.singleOrNull().orEmpty()
    }
}
