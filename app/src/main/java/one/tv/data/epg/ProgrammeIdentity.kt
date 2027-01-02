package one.tv

import java.text.Normalizer
import java.util.Locale

/** Separate XMLTV display suffixes from the series identity. A season alone is not an episode. */
internal data class ProgrammeIdentity(val title:String,val season:Int?,val episode:Int?,val subtitle:String="",val conflict:Boolean=false) {
    val hasEpisode get()=season!=null && episode!=null
    val isSeries get()=season!=null || episode!=null
    val searchTitle get()=canonicalTitle(title,isSeries)
    val knownMovie get()=normalize(title) in surfTitles

    companion object {
        // Verified local/original names refer to the same 2007 film, not the sequel.
        private val celebrityTitle="Los gemelos reforman dos veces: Edición Celebrity"
        private val celebrityTitles=setOf("los gemelos reforman dos veces edicion celebrity","celebrity iou")
        private val hawaiiTitles=setOf("hawai 5 0","hawaii 5 0","hawaii five 0","hawai cinco cero","hawai i 5 0")
        private val betaTitles=setOf("beta podcast","betapodcast")
        private val surfTitles=setOf("bojos pel surf","locos por el surf","surf s up","surfs up")
        fun canonicalTitle(value:String,series:Boolean=false):String=when{
            normalize(value) in surfTitles -> "Surf's Up"
            normalize(value) in celebrityTitles -> "Celebrity IOU"
            normalize(value) in hawaiiTitles -> "Hawaii Five-0"
            normalize(value) in betaTitles -> "Beta Podcast"
            series && normalize(value) in setOf("big bang","big bang theory","the big bang theory") -> "The Big Bang Theory"
            else -> value
        }
        private val color=Regex("""\[\s*/?\s*COLOR(?:\s+[^\x5D\r\n]*)?\s*]""",RegexOption.IGNORE_CASE)
        private val seasonMarker=Regex("""(?i)(?<![\p{L}\p{N}])(?:T(?:emporada)?|S(?:eason)?)\s*(\d{1,3})(?=\s|[.,:/–\-]|E|$)""")
        private val episodeMarker=Regex("""(?i)(?<![\p{L}])(?:E(?:pisodio)?|Cap[ií]tulo)\s*(\d{1,5})(?=\W|$)""")
        private val pair=Regex("""(?i)(?<![\p{L}\p{N}])(?:T(?:emporada)?|S(?:eason)?)\s*(\d{1,3})\s*[.,:/–\-]?\s*(?:E(?:pisodio)?|Cap[ií]tulo)\s*(\d{1,5})(?=\W|$)""")
        fun normalize(value:String)=Normalizer.normalize(color.replace(value,""),Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""),"").lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}]+""")," ").trim()
        private fun trim(s:String)=s.trim(' ','-',':','–','·',',','.')
        fun parse(title:String,episode:String="",subtitle:String=""):ProgrammeIdentity {
            val raw=trim(color.replace(title,""))
            // EIT may concatenate the episode title without a season/episode separator.
            val knownPrefix=Regex("""(?i)^Los gemelos reforman dos veces:\s*edici[oó]n\s+celebrity\b""").find(raw)
            val attached=knownPrefix?.let { trim(raw.substring(it.range.last+1)) }.orEmpty()
            val explicitSubtitle=subtitle.takeIf { it.isNotBlank() && normalize(raw).endsWith(" "+normalize(it)) }
            val clean=if(knownPrefix!=null && attached.isNotBlank() && !seasonMarker.containsMatchIn(attached) && !episodeMarker.containsMatchIn(attached))
                celebrityTitle else if(explicitSubtitle!=null && raw.endsWith(explicitSubtitle,true))
                trim(raw.dropLast(explicitSubtitle.length)).ifBlank { raw } else raw
            val titlePair=pair.find(clean)?.takeIf { it.range.first>0 }
            val titleSeason=titlePair ?: seasonMarker.find(clean)?.takeIf { it.range.first>0 }
            val titleEpisode=titlePair ?: episodeMarker.find(clean)?.takeIf { it.range.first>0 }
            val marker=listOfNotNull(titleSeason,titleEpisode).minByOrNull { it.range.first }
                ?.takeIf { it.range.first>0 }
            val base=marker?.let { trim(clean.substring(0,it.range.first)) }?.ifBlank { clean } ?: clean
            val metaPair=pair.find(episode)
            val s1=titleSeason?.groupValues?.getOrNull(1)?.toIntOrNull()
            val s2=(metaPair ?: seasonMarker.find(episode))?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: seasonMarker.find(subtitle)?.takeIf { it.range.first==0 }?.groupValues?.getOrNull(1)?.toIntOrNull()
            val e1=if(titlePair!=null)titlePair.groupValues[2].toIntOrNull() else titleEpisode?.groupValues?.getOrNull(1)?.toIntOrNull()
            val subtitleNumber=pair.find(subtitle.trim())?.takeIf { it.range.first==0 }?.groupValues?.getOrNull(2)?.toIntOrNull()
                ?: episodeMarker.find(subtitle.trim())?.takeIf { it.range.first==0 }?.groupValues?.getOrNull(1)?.toIntOrNull()
            val e2=if(metaPair!=null)metaPair.groupValues[2].toIntOrNull() else episodeMarker.find(episode)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: subtitleNumber
            val conflict=(s1!=null && s2!=null && s1!=s2) || (e1!=null && e2!=null && e1!=e2)
            val season=if(conflict)null else s2 ?: s1
            val number=if(conflict)null else e2 ?: e1
            val suffixEnd=listOfNotNull(titleSeason,titleEpisode).maxOfOrNull { it.range.last+1 }
            val suffix=suffixEnd?.let { trim(clean.substring(it)) }.orEmpty()
            return ProgrammeIdentity(base,season,number,subtitle.ifBlank { suffix.ifBlank { attached.takeIf { clean==celebrityTitle }.orEmpty() } }.trim(),conflict)
        }
        fun of(show:GridProgramme)=parse(show.title,show.episode,show.subtitle)
        fun matchingTitle(a:ProgrammeIdentity,b:ProgrammeIdentity):Boolean {
            if(normalize(a.title)==normalize(b.title))return true
            val titles=setOf(normalize(a.title),normalize(b.title))
            return ((a.isSeries || b.isSeries) && titles.all { it in setOf("big bang","big bang theory","the big bang theory") }) || titles.all { it in surfTitles } || titles.all { it in celebrityTitles } || titles.all { it in betaTitles } || titles.all { it in hawaiiTitles }
        }
        fun compatible(a:ProgrammeIdentity,b:ProgrammeIdentity):Boolean =
            !a.conflict && !b.conflict && matchingTitle(a,b) && (a.season==null || b.season==null || a.season==b.season) &&
                (a.episode==null || b.episode==null || a.episode==b.episode)
    }
}
