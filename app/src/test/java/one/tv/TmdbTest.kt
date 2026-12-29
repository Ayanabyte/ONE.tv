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
    @Test fun seasonOnlySeriesSearchUsesTheBaseOrOriginalTitle(){
        val big=Tmdb.query(programme("Big Bang T1"))!!
        assertEquals("The Big Bang Theory",big.title)
        assertEquals("tv",big.type)
        assertNull(big.episode)
        val promesa=Tmdb.query(programme("La Promesa T1"))!!
        assertEquals("La Promesa",promesa.title)
        assertNull(promesa.episode)
    }
    @Test fun matchesEpisodeProductionYearAndFilmTranslations(){
        val lucifer=Tmdb.query(programme("Lucifer T2 E11 Azafata Interruptus",year="2017"))!!
        val series=JSONObject("""{"id":1,"media_type":"tv","name":"Lucifer","first_air_date":"2016-01-25"}""")
        assertSame(series,Tmdb.choose(lucifer,listOf(series)))
        val other=JSONObject("""{"id":2,"media_type":"tv","name":"Lucifer","first_air_date":"2015-01-01"}""")
        assertNull(Tmdb.choose(lucifer,listOf(series,other)))
        val surf=Tmdb.query(programme("Bojos pel surf"))!!
        assertEquals("Surf's Up",surf.title)
        assertEquals("movie",surf.type)
        assertEquals("2007",surf.year)
        val film=JSONObject("""{"id":3,"media_type":"movie","title":"Locos por el surf","original_title":"Surf's Up","release_date":"2007-06-08"}""")
        assertSame(film,Tmdb.choose(surf,listOf(film)))
        val tvdb=JSONObject("""{"tvdb_id":"123","type":"movie","name":"Surf's Up","year":"2007","aliases":["Bojos pel surf"]}""")
        assertEquals(123,TvdbArtwork.findTitle(surf,listOf(tvdb),"movie"))
        assertNull(TvdbArtwork.findTitle(surf,listOf(tvdb),"series"))
    }
    @Test fun matchesExactAndRejectsAmbiguous(){
        val q=Tmdb.query(programme("Titanic",genre="Cine",year="1997"))!!
        val a=JSONObject("""{"id":1,"media_type":"movie","title":"Titanic","release_date":"1997-01-01"}""")
        val b=JSONObject("""{"id":2,"media_type":"movie","title":"Titanic","release_date":"1953-01-01"}""")
        assertSame(a,Tmdb.choose(q,listOf(a,b)))
        assertNull(Tmdb.choose(q.copy(year=""),listOf(a,b)))
        assertNull(Tmdb.choose(q.copy(title="Titan"),listOf(a)))
    }
    @Test fun disambiguatesSameTitleByArtworkOrStrongRuntime(){
        val old=JSONObject("""{"id":1,"media_type":"movie","title":"Million Dollar Baby","poster_path":"/old.jpg"}""")
        val film=JSONObject("""{"id":70,"media_type":"movie","title":"Million Dollar Baby","poster_path":"/new.jpg"}""")
        assertSame(film,Tmdb.chooseByArtwork(listOf(old,film),listOf("https://image.tmdb.org/t/p/w500/new.jpg")))
        assertNull(Tmdb.chooseByArtwork(listOf(old,film),listOf("https://example.org/new.jpg")))
        assertEquals(70,Tmdb.chooseByRuntime(127,mapOf(1 to 80,2 to 100,70 to 132)))
        assertNull(Tmdb.chooseByRuntime(127,mapOf(1 to 120,70 to 132)))
        assertNull(Tmdb.chooseByRuntime(127,mapOf(1 to 0,70 to 132)))
        assertNull(Tmdb.chooseByRuntime(127,mapOf(1 to 110,70 to 132)))
    }
    @Test fun englishTitleFromTranslations(){
        val d=JSONObject("""{"translations":{"translations":[{"iso_639_1":"en","data":{"title":"Suicide Squad"}},{"iso_639_1":"es","data":{"title":"Escuadrón Suicida"}}]}}""")
        assertEquals(listOf("Suicide Squad"),Tmdb.translatedTitles(d,"en"))
    }
    @Test fun credentialFormat(){
        assertTrue(Tmdb.validCredential("a".repeat(32)))
        assertFalse(Tmdb.validCredential("https://example.com/"))
        assertFalse(Tmdb.validCredential("a".repeat(513)))
    }
}
