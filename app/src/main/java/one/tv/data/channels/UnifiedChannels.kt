package one.tv

import java.text.Normalizer
import java.util.Locale
import one.tv.domain.models.Entry

internal sealed interface Broadcast {
    val name: String

    data class Terrestrial(val index: Int, val channel: Channels.Channel) : Broadcast {
        override val name get() = channel.name
    }

    data class Internet(val entry: Entry) : Broadcast {
        override val name get() = entry.name
    }
}

internal data class ChannelGroup(val key: String, val broadcasts: List<Broadcast>,val label:String="") {
    val preferred get() = broadcasts.first()
    val name get() = label.ifBlank { preferred.name }
}

private val qualitySuffix = Regex(
    """(?:[\s._/-]*[\[(]\s*|[\s._/-]+)(8K|4K|UHD|2160P?|FHD|FULL\s*HD|1080[PI]?|HD|720[PI]?|SD|576[PI]?|480[PI]?)\s*[\])]?$""",
    RegexOption.IGNORE_CASE
)

private fun Broadcast.quality(): Int =
    when (qualitySuffix.find(name.trim())?.groupValues?.get(1)?.uppercase(Locale.ROOT)) {
        "8K" -> 5
        "4K", "UHD", "2160", "2160P" -> 4
        "FHD", "FULLHD", "FULL HD", "1080", "1080P", "1080I" -> 3
        "HD", "720", "720P", "720I" -> 2
        "SD", "576", "576P", "576I", "480", "480P", "480I" -> 1
        else -> 0
    }

internal fun groupName(name: String): String {
    val base = name.trim().replace(qualitySuffix, "")
    return Normalizer.normalize(base, Normalizer.Form.NFD)
        .lowercase(Locale.ROOT)
        .replace("+", " plus ")
        .replace(Regex("""[^\p{L}\p{N}]"""), "")
}

internal fun unifyChannels(tdt: List<Channels.Channel>, iptv: List<Entry>, prefs:android.content.SharedPreferences?=null, includeHidden:Boolean=false): List<ChannelGroup> {
    val broadcasts = buildList<Broadcast> {
        tdt.forEachIndexed { index, channel ->
            if (channel.service == Channels.Service.TV) add(Broadcast.Terrestrial(index, channel))
        }
        iptv.forEach { add(Broadcast.Internet(it)) }
    }
    return broadcasts.withIndex()
        .groupBy { (index, broadcast) -> prefs?.getString("editor.group/"+broadcast.editorId(),"")?.takeIf(String::isNotBlank)
            ?: guideChannelName(broadcast.name).ifEmpty { "#$index" } }
        .map { (key, members) ->
            ChannelGroup(key, members.map { it.value }.sortedWith(
                compareBy<Broadcast> { it is Broadcast.Internet }.thenByDescending { it.quality() }
            ),prefs?.getString("editor.name/$key","").orEmpty())
        }.let { groups -> orderGuideChannels(groups,prefs) }
        .filter { includeHidden || it.key !in GuideChannelSettings.hidden(prefs) }
}

internal fun Broadcast.editorId()=when(this){
    is Broadcast.Terrestrial -> "tdt/${channel.input}/${channel.id}"
    is Broadcast.Internet -> "iptv/${entry.source}/${entry.channel.id}"
}

internal fun guideChannelName(name:String):String=when(val value=groupName(name)){
    "a3","a3tv","a3uhd","antena3tv","antena3uhd" -> "antena3"
    "tele5","t5","telecincouhd" -> "telecinco"
    "la6","sexta","lasextauhd" -> "lasexta"
    "tve1","la1tve","la1uhd" -> "la1"
    "tdp","tdpuhd","teledeporteuhd" -> "teledeporte"
    else -> value
}

private fun orderGuideChannels(groups:List<ChannelGroup>,prefs:android.content.SharedPreferences?):List<ChannelGroup>{
    val order=prefs?.getString("editor.order","").orEmpty().split('|').withIndex().associate { it.value to it.index }
    return groups.sortedBy { order[it.key] ?: Int.MAX_VALUE }
}

/** One shared order for the EPG, channel list and both playback engines. */
internal fun adjacentBroadcast(groups:List<ChannelGroup>,current:Broadcast?,step:Int,hidden:Set<String>):Broadcast?{
    if(groups.isEmpty() || step==0)return null
    val currentId=current?.editorId()
    val from=groups.indexOfFirst { g->g.broadcasts.any { it.editorId()==currentId } }
    val direction=if(step>0)1 else -1
    val start=if(from>=0)from else if(direction>0)-1 else 0
    for(offset in 1..groups.size){
        val g=groups[Math.floorMod(start+direction*offset,groups.size)]
        if(g.key !in hidden && g.broadcasts.none { it.editorId()==currentId })return g.preferred
    }
    return null
}
