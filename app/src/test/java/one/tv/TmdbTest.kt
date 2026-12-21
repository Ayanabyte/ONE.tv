package one.tv

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class TmdbTest {
    private fun programme(title:String,genre:String="",year:String="",episode:String="")=
        GridProgramme(0,60000,title,"","","","","","","",episode=episode,genre=genre,year=year)

    @Test fun noGenericTitleOrMusic(){
        assertNull(Tmdb.query(programme("Cine")))
        assertNull(Tmdb.query(programme("Canción",genre="Música")))
    }
    @Test fun parsesSeasonAndEpisodeWithoutGuessing(){
        val query=Tmdb.query(programme("Lucifer T1 E9 Un cura entra en un bar"))!!
        assertEquals("Lucifer",query.title)
        assertEquals("tv",query.type)
        assertEquals(1,query.season)
        assertEquals(9,query.episode)
    }
    @Test fun matchesExactAndRejectsAmbiguous(){
        val q=Tmdb.query(programme("Titanic",genre="Cine",year="1997"))!!
        val a=JSONObject("""{"id":1,"media_type":"movie","title":"Titanic","release_date":"1997-01-01"}""")
        val b=JSONObject("""{"id":2,"media_type":"movie","title":"Titanic","release_date":"1953-01-01"}""")
        assertSame(a,Tmdb.choose(q,listOf(a,b)))
        assertNull(Tmdb.choose(q.copy(year=""),listOf(a,b)))
        assertNull(Tmdb.choose(q.copy(title="Titan"),listOf(a)))
    }
    @Test fun credentialFormat(){
        assertTrue(Tmdb.validCredential("a".repeat(32)))
        assertFalse(Tmdb.validCredential("https://example.com/"))
        assertFalse(Tmdb.validCredential("a".repeat(513)))
    }
}
