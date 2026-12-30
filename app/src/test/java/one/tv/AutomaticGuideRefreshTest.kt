package one.tv

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class AutomaticGuideRefreshTest {
    @Test fun onlyEnabledDueExternalEpgSourcesAreRefreshed(){
        val db=Catalog(RuntimeEnvironment.getApplication())
        val now=Catalog.time("20261230010000 +0100")
        fun source(kind:Int,url:String,stamp:Long):String {
            val values=android.content.ContentValues().apply {
                put("k",kind);put("name","Test");put("url",url);put("stamp",stamp)
                put("status","Correcta");put("embedded","")
            }
            return db.db.insertOrThrow("sources",null,values).toString()
        }
        val hour=3_600_000L
        val old=source(2,"https://example.org/sincro.gz",now-10*24*hour)
        val fresh=source(2,"https://example.org/fresh.gz",now-2*hour)
        val manual=source(2,"https://example.org/manual.gz",now-48*hour)
        val disabled=source(2,"https://example.org/disabled.gz",now-48*hour)
        val recent=source(2,"https://example.org/hourly.gz",now-2*hour)
        source(2,NativeGuideStore.URL,now-48*hour)
        source(2,"",now-48*hour)
        source(0,"https://example.org/channels.m3u",now-48*hour)
        db.prefs.edit().putInt("hours"+manual,0).putBoolean("on"+disabled,false)
            .putInt("hours"+recent,1).commit()
        assertEquals(setOf(old,recent),ManualGuideRefresh.dueSources(db,now).map { it.id }.toSet())
        db.db.execSQL("UPDATE sources SET stamp=? WHERE id=?",arrayOf<Any>(now,old))
        assertEquals(listOf(recent),ManualGuideRefresh.dueSources(db,now).map { it.id })
        assertFalse(ManualGuideRefresh.dueSources(db,now).any { it.id==fresh })
    }

    @Test fun refreshedSincroguiaXmlContainsActualCodigo10Landscape(){
        val db=Catalog(RuntimeEnvironment.getApplication())
        val xml="""<tv><channel id="Cuatro.es"><display-name>Cuatro</display-name></channel>
            <programme channel="Cuatro.es" start="20261229230000 +0100" stop="20261230024000 +0100">
            <title>Código 10</title>
            <icon src="https://cdn.sincroguia.tv/storage/65280/5743734697534c6e85b2b5f821d3bbf8.jpeg" type="poster" orient="P"/>
            <icon src="https://cdn.sincroguia.tv/img/webp/q75/w1000/storage/60887/1e84a10efdfd47e495f6944613e02e2b.jpeg.webp" type="fanart" orient="L"/>
            </programme></tv>"""
        val id=db.update(2,"","Sincroguía","https://example.org/epg.xml.gz",ByteArrayInputStream(xml.toByteArray()))
        db.prefs.edit().putString("fanarttdt",id).apply()
        val show=GridProgramme(Catalog.time("20261229230000 +0100"),Catalog.time("20261230024000 +0100"),
            "Código 10 T4 E6","","","","","","","")
        val matched=db.guideResolver().artworkFor("tdt",arrayOf("tdt/input/4","Cuatro","",""),show,true)
        assertEquals(listOf("https://cdn.sincroguia.tv/img/webp/q75/w1000/storage/60887/1e84a10efdfd47e495f6944613e02e2b.jpeg.webp"),
            matched.candidates.map { it.url })
    }
}
