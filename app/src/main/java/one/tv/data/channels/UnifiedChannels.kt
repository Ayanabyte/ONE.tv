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

internal data class ChannelGroup(val key: String, val broadcasts: List<Broadcast>) {
    val preferred get() = broadcasts.first()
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

internal fun unifyChannels(tdt: List<Channels.Channel>, iptv: List<Entry>): List<ChannelGroup> {
    val broadcasts = buildList<Broadcast> {
        tdt.forEachIndexed { index, channel ->
            if (channel.service == Channels.Service.TV) add(Broadcast.Terrestrial(index, channel))
        }
        iptv.forEach { add(Broadcast.Internet(it)) }
    }
    return broadcasts.withIndex()
        .groupBy { (index, broadcast) -> groupName(broadcast.name).ifEmpty { "#$index" } }
        .map { (key, members) ->
            ChannelGroup(key, members.map { it.value }.sortedWith(
                compareBy<Broadcast> { it is Broadcast.Internet }.thenByDescending { it.quality() }
            ))
        }
}
