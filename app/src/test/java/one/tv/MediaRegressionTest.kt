package one.tv

import kotlinx.coroutines.runBlocking
import one.tv.domain.models.SourceKind
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class MediaRegressionTest {
    @Test fun tvAndRadioRemainIndependent()=runBlocking {
        Catalog.instance=null
        val app=RuntimeEnvironment.getApplication()
        val repo=CatalogRepository(app)
        val store=repo.store
        try {
            val tv=store.update(0,"","TV","","#EXTM3U\n#EXTINF:-1,Uno\nhttps://example.org/tv.m3u8".byteInputStream())
            store.update(1,"","Radio","","[playlist]\nTitle1=Emisora\nFile1=https://example.org/radio".byteInputStream())
            val video=repo.entries(SourceKind.TV).single()
            val audio=repo.entries(SourceKind.RADIO).single()
            Assert.assertEquals("Uno",video.name)
            Assert.assertEquals("Emisora",audio.name)
            Assert.assertEquals("https://example.org/tv.m3u8",androidx.media3.common.MediaItem.fromUri(video.uri).localConfiguration?.uri.toString())
            Assert.assertEquals("https://example.org/radio",androidx.media3.common.MediaItem.fromUri(audio.uri).localConfiguration?.uri.toString())
            store.prefs.edit().putBoolean("images",false).putString("thumb$tv","-").commit()
            SourceActions(repo).rename(tv,"Renombrada")
            val old=Catalog(app)
            Assert.assertFalse(old.flag("images"))
            Assert.assertEquals("-",old.prefs.getString("thumb$tv",null))
            Assert.assertEquals("Renombrada",old.rows("SELECT name FROM sources WHERE id=?",tv).single()[0])
            old.db.close()
        } finally {store.db.close();Catalog.instance=null}
    }
}