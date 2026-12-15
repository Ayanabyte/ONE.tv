package one.tv
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking
import one.tv.domain.models.SourceKind
import kotlin.Unit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class StorageTest {
    @Test fun compatibleWithOldReader()=runBlocking {
        val app=RuntimeEnvironment.getApplication()
        Catalog.instance=null
        val old=Catalog(app)
        val id=old.update(0,"","Lista","",("#EXTM3U\n#EXTINF:-1 tvg-id=\"abc\",Canal\nhttps://example.org/live").byteInputStream())
        val key="map/$id/5/abc"
        old.prefs.edit().putString(key,"ref").commit()
        old.db.close()
        val repo=CatalogRepository(app)
        Assert.assertEquals("abc",repo.entries(SourceKind.TV).single().channel.id)
        Assert.assertTrue(repo.entries(SourceKind.RADIO).isEmpty())
        val again=Catalog(app)
        Assert.assertEquals("ref",again.prefs.getString(key,null))
        Assert.assertEquals(id,again.order(0,-1).single())
        again.db.close()
        repo.store.db.close()
        Catalog.instance=null
        Unit
    }
}