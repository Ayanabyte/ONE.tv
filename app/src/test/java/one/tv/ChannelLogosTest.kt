package one.tv
import one.tv.data.logos.*
import one.tv.domain.models.Station
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class ChannelLogosTest {
    @Test fun assetVariants(){
        val logos=ChannelLogos(RuntimeEnvironment.getApplication())
        Assert.assertTrue(logos.asset(Station("","La 1 HD")).endsWith("/la-1-2026.svg"))
        Assert.assertTrue(logos.asset(Station("","La 1 UHD")).contains("uhd"))
        Assert.assertTrue(logos.asset(Station("","Otro","TV3")).endsWith("/tv3.svg"))
    }
    @Test fun channelOnly(){
        val index=readChannelIcons("""<tv><channel id="a"><display-name>Aragón TV</display-name><icon src="https://a"/></channel>
            <programme channel="a"><icon src="https://b"/></programme></tv>""".byteInputStream())
        Assert.assertEquals("https://a",index.get("ARAGON TV HD"))
        index.add("Aragon TV","https://c")
        Assert.assertEquals("",index.get("Aragon TV"))
    }
    @Test fun exclusive(){
        val app=RuntimeEnvironment.getApplication()
        val repo=LogoRepository(app)
        repo.priority(listOf(Origin.MANUAL,Origin.CUSTOM,Origin.PLAYLIST,Origin.GUIDE,Origin.ASSETS))
        repo.fallbackEnabled=false
        val key=LogoKey(Medium.IPTV,"1","2")
        val sources=LogoSources("https://p","https://g")
        Assert.assertEquals(listOf("https://p"),LogoRepository(app).candidates(key,sources))
        repo.fallbackEnabled=true
        Assert.assertEquals(listOf("https://p","https://g"),repo.candidates(key,sources))
    }
}