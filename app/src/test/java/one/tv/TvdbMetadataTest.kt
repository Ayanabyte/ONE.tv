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
