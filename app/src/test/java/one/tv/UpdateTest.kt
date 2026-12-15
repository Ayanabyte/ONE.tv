package one.tv

import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class UpdateTest {
    @Test fun acceptsOnlyVersionedOneTvDownloads() {
        val raw="""{"package":"one.tv","versionCode":1093,"versionName":"0.2.93","size":30000000,"sha256":"${"a".repeat(64)}","url":"https://github.com/Ayanabyte/ONE.tv/releases/download/v0.2.93/OneTV.apk"}"""
        assertEquals(1093L,TvUpdates.parse(raw).code)
        for(bad in listOf(raw.replace("github.com","example.org"),raw.replace("v0.2.93","latest"),
            raw.replace("one.tv","one.tv.preview"),raw.replace("30000000","0"),raw.replace("aaaa","xx"))){
            assertTrue(runCatching { TvUpdates.parse(bad) }.isFailure)
        }
    }
}
