package one.tv

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class TraktTest {
    @Test fun exactIdentityAndTmdbMatch(){
        val movie=JSONObject("""{"type":"movie","movie":{"title":"Titanic","year":1997,"ids":{"trakt":1,"tmdb":597}}}""")
        val older=JSONObject("""{"type":"movie","movie":{"title":"Titanic","year":1953,"ids":{"trakt":2,"tmdb":16535}}}""")
        val q=TmdbQuery("Titanic","1997",null,null,"movie")
        assertEquals(1,Trakt.choose(q,listOf(movie,older))?.second?.getJSONObject("ids")?.getInt("trakt"))
        assertNull(Trakt.choose(q.copy(year=""),listOf(movie,older)))
        assertEquals(1,Trakt.choose(q.copy(title="Nombre traducido"),listOf(movie,older),597)?.second?.getJSONObject("ids")?.getInt("trakt"))
        assertNull(Trakt.choose(q.copy(type="tv"),listOf(movie),597))
    }
    @Test fun cacheOnlyTrustedHttpsImageHosts(){
        val path="walter-r2.trakt.tv/images/episodes/001/screenshot.webp"
        assertEquals("https://"+path,Trakt.imageUrl(path))
        assertEquals("",Trakt.imageUrl("https://trakt.tv.evil.test/images/x.webp"))
        assertEquals("",Trakt.imageUrl("https://walter-r2.trakt.tv/oauth/token"))
        assertEquals("",Trakt.imageUrl("http://"+path))
        val data=JSONObject("""{"images":{"screenshot":["$path","https://example.com/images/x.jpg","$path"]}}""")
        assertEquals(listOf("https://"+path),Trakt.images(data,"screenshot"))
        assertTrue(Trakt.images(data,"poster").isEmpty())
    }
    @Test fun fillsPriorityWithoutDuplicates(){
        assertEquals(listOf("trakt","epg","tmdb","tvdb","local"),ArtworkPriority.normalize("trakt,epg,trakt,unknown"))
        assertEquals(listOf("epg","tmdb","trakt","tvdb","local"),ArtworkPriority.normalize(""))
    }
}
