package one.tv

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class TvdbMetadataTest {
    private val response=JSONObject("""{"data":{"episodes":[
      {"id":11,"seasonNumber":8,"number":11,"name":"Primer capítulo","overview":"Sinopsis exacta"},
      {"id":12,"seasonNumber":8,"number":12,"name":"Segundo capítulo","overview":"Otra sinopsis"},
      {"id":13,"seasonNumber":9,"number":11,"name":"Otra temporada"}]}}""")
    @Test fun matchesExactSeasonAndEpisode(){
        val p=ProgrammeIdentity.parse("Big Bang","T8 E11")
        assertEquals(11,TvdbArtwork.matchingEpisode(p,response)?.optInt("id"))
        assertNull(TvdbArtwork.matchingEpisode(ProgrammeIdentity.parse("Big Bang","T8 E14"),response))
        assertNull(TvdbArtwork.matchingEpisode(ProgrammeIdentity.parse("Big Bang T8 E12","T8 E11"),response))
        assertNull(TvdbArtwork.matchingEpisode(ProgrammeIdentity.parse("Big Bang"),response))
    }
    @Test fun matchesUniqueChapterTitleOnlyWithKnownSeason(){
        assertEquals(12,TvdbArtwork.matchingEpisode(ProgrammeIdentity.parse("Big Bang","T8","Segundo capítulo"),response)?.optInt("id"))
        assertNull(TvdbArtwork.matchingEpisode(ProgrammeIdentity.parse("Big Bang","T8","Capítulo desconocido"),response))
    }
    @Test fun matchesUnnumberedEpisodesOnlyWithUniqueEvidence(){
        val episodes=listOf(
            JSONObject("""{"id":11,"seasonNumber":8,"number":14,"name":"El caso de la isla","overview":"Una descripción suficientemente específica de este capítulo y su investigación distinta de las demás."}"""),
            JSONObject("""{"id":12,"seasonNumber":9,"number":3,"name":"La investigación","overview":"Otra descripción"}"""))
        val identity=ProgrammeIdentity.parse("Hawái 5.0","","El caso de la isla")
        assertEquals(11,TvdbArtwork.matchUnnumberedEpisode(identity,"",episodes)?.optInt("id"))
        assertNull(TvdbArtwork.matchUnnumberedEpisode(ProgrammeIdentity.parse("Hawái 5.0"),"",episodes))
        val duplicate=JSONObject("""{"id":13,"seasonNumber":10,"number":5,"name":"El caso de la isla"}""")
        assertNull(TvdbArtwork.matchUnnumberedEpisode(identity,"",episodes+duplicate))
    }
    @Test fun partialEpgNumberDoesNotHideVerifiedCompleteNumber(){
        val c=RuntimeEnvironment.getApplication()
        TvdbSettings(c).enable(true)
        val p=GridProgramme(0,60000,"Hawái 5.0","","","","","","","",episode="T8",genre="Serie")
        val enriched=MetadataPriority.enrich(c,p,null,null,true,TvdbMetadata(episodeNumber="T8 E14",episodeMatched=true,mediaType="tv"))
        assertEquals("T8 E14",enriched.episode)
    }

    @Test fun tvdbIsSelectableForArtworkAndMetadata(){
        val c=RuntimeEnvironment.getApplication()
        TvdbSettings(c).enable(true)
        for(field in MetadataPriority.fields.keys)assertTrue("Missing TVDB for "+field,"tvdb" in MetadataPriority.order(c,field))
        for(kind in listOf("poster","fanart","episode","logo"))assertTrue("Missing TVDB for "+kind,"tvdb" in ArtworkPriority.order(c,kind))
        c.getSharedPreferences("metadata_priority",0).edit().putString("title","tvdb,epg").commit()
        val p=GridProgramme(0,60000,"Big Bang","","","","","","","",genre="Serie")
        val enriched=MetadataPriority.enrich(c,p,null,null,true,TvdbMetadata(title="The Big Bang Theory",mediaType="tv"))
        assertEquals("The Big Bang Theory",enriched.title)
        assertTrue(enriched.metadataTvdb)
    }
    @Test fun readsOnlyUnambiguousImdbIds(){
        assertEquals("tt1234567",TvdbArtwork.imdbId(JSONObject("""{"remoteIds":[{"id":"123"},{"id":"tt1234567"}]}""")))
        assertEquals("",TvdbArtwork.imdbId(JSONObject("""{"remoteIds":[{"id":"tt1234567"},{"id":"tt7654321"}]}""")))
    }
    @Test fun spanishThenEnglish(){
        assertEquals("Español",TvdbArtwork.preferredText("Español","English"))
        assertEquals("English",TvdbArtwork.preferredText("","English"))
    }
    @Test fun usesPriorityAndNeverTreatsSeriesOverviewAsChapter(){
        val c=RuntimeEnvironment.getApplication()
        TvdbSettings(c).enable(true)
        c.getSharedPreferences("metadata_priority",0).edit().putString("synopsis","tvdb,epg,tmdb,trakt").commit()
        val p=GridProgramme(0,60000,"Big Bang","","","","","","","",episode="T8 E11",genre="Serie")
        val exact=MetadataPriority.enrich(c,p,null,null,true,TvdbMetadata(description="Sinopsis exacta",episodeMatched=true))
        assertEquals("Sinopsis exacta",exact.description)
        assertTrue(exact.metadataTvdb)
        val general=MetadataPriority.enrich(c,p,null,null,true,TvdbMetadata(seriesDescription="Sinopsis general"))
        assertEquals("Sinopsis de la serie: Sinopsis general",general.description)
        val blocked=MetadataPriority.enrich(c,p,null,null,false,TvdbMetadata(description="Sinopsis exacta",episodeMatched=true))
        assertEquals("",blocked.description)
        assertFalse(blocked.metadataTvdb)
    }
}
