package one.tv

import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class OnlineRatingsTest {
    @Test fun onlyValidProviderScoresForRequestedId(){
        val data=JSONObject("""{"Response":"True","imdbID":"tt1234567","imdbRating":"8.1","Metascore":"76","Ratings":[{"Source":"Rotten Tomatoes","Value":"95%"}]}""")
        assertEquals("IMDb 8.1/10  ·  Rotten Tomatoes 95%  ·  Metacritic 76/100",OnlineRatings.scores(data,"tt1234567"))
        assertEquals("",OnlineRatings.scores(data,"tt1234568"))
        data.put("Metascore","N/A").put("imdbRating","11")
        data.getJSONArray("Ratings").getJSONObject(0).put("Value","105%")
        assertEquals("",OnlineRatings.scores(data,"tt1234567"))
    }
}
