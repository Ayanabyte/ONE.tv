package one.tv
import one.tv.data.logos.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class LogoTest {
    @Test fun orderAndIsolation(){
        val repo=LogoRepository(RuntimeEnvironment.getApplication())
        val key=LogoKey(Medium.TDT,"","c")
        val sources=LogoSources("https://p","https://g","canales/es/general/10-cbm.svg")
        repo.assign(key,"content://local/1")
        Assert.assertEquals("content://local/1",repo.candidates(key,sources).first())
        Assert.assertEquals("https://g",repo.candidates(key.copy(medium=Medium.RADIO_TDT),sources).first())
        repo.priority(Origin.entries.reversed())
        Assert.assertTrue(repo.candidates(key,sources).first().endsWith("/10-cbm.svg"))
        Assert.assertEquals("https://p",repo.candidates(key,sources.copy(assetPath="../file.png")).first())
    }
}