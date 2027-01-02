package one.tv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class ProviderScoresTest {
    @Test fun thresholdsAndOrder(){
        val badges=ProviderScores.parse("Metacritic 82/100 · Popcornmeter 59% · Rotten Tomatoes 60% · IMDb 8.1/10")
        assertEquals(listOf("imdb","rt-fresh","rt-stale","metacritic"),badges.map { it.icon })
        assertEquals(listOf("rt-rotten","rt-hot"),ProviderScores.parse("Rotten Tomatoes 59% · Popcornmeter 60%").map { it.icon })
    }
    @Test fun accoladesMustBeExplicit(){
        assertEquals(listOf("rt-fresh","rt-hot"),ProviderScores.parse("Rotten Tomatoes 99% · Popcornmeter 99%").map { it.icon })
        assertEquals(listOf("rt-certified","rt-verified"),ProviderScores.parse("Rotten Tomatoes Certified Fresh 75% · Popcornmeter Verified Hot 90%").map { it.icon })
        assertEquals(listOf("rt-fresh","rt-hot"),ProviderScores.parse("Rotten Tomatoes Certified Fresh 69% · Popcornmeter Verified Hot 79%").map { it.icon })
        assertTrue(ProviderScores.parse("Rotten Tomatoes 101% · Popcornmeter -5% · IMDb N/A").isEmpty())
    }
    @Test fun mdbIdentityAndMissingValues(){
        val data=JSONObject("""{"imdbid":"tt1234567","ratings":[{"source":"tomatoes","value":79},{"source":"popcorn","value":91},{"source":"metacritic","value":null}]}""")
        val mdb=ProviderScores.mdbList(data,"tt1234567")
        assertEquals("Rotten Tomatoes 79% · Popcornmeter 91%",mdb)
        assertEquals("",ProviderScores.mdbList(data,"tt7654321"))
        assertEquals(listOf("imdb","rt-fresh","rt-hot","metacritic"),ProviderScores.parse(ProviderScores.merge("IMDb 8.0/10 · Metacritic 75/100",mdb)).map { it.icon })
    }
}
