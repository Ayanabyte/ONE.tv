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
    @Test fun dashboardScheduleUsesMatchingCategoriesWithoutLoadingArtwork(){
        val db=Catalog(RuntimeEnvironment.getApplication())
        fun xml(category:String)=ByteArrayInputStream("""<tv><channel id="c"><display-name>Tele</display-name></channel>
            <programme channel="c" start="20261230190000 +0100" stop="20261230200000 +0100">
            <title>Una película</title>$category<icon src="https://example.org/poster.jpg"/></programme></tv>""".toByteArray())
        val primary=db.update(2,"","Primary","",xml(""))
        val secondary=db.update(2,"","Secondary","",xml("<category>Cine</category>"))
        db.prefs.edit().putString("2rank0","$primary,$secondary").putString("guidetdt",primary).commit()
        val t=Catalog.time("20261230190000 +0100")
        val show=db.guideResolver().dashboardSchedule("tdt",arrayOf("c","Tele","",""),t,t+3600000).single()
        assertEquals(t,show.start)
        assertEquals("Cine",show.genre)
        assertTrue(DashboardProgrammes.movie(show))
        assertEquals("",show.image)
    }

    @Test fun artworkOnlyPreferredDescriptionSourceFallsBackToMatchingEpisode(){
        val db=Catalog(RuntimeEnvironment.getApplication())
        fun xml(title:String,from:String,to:String,extra:String)=ByteArrayInputStream(
            """<tv><channel id="c"><display-name>La 1</display-name></channel>
            <programme channel="c" start="$from" stop="$to"><title>$title</title>$extra</programme></tv>""".toByteArray())
        val start="20261231191500 +0100"
        val end="20261231201500 +0100"
        val primary=db.update(2,"","Sincroguía","",xml("La Promesa",start,end,
            "<icon src='https://example.org/poster.jpg'/>"))
        val secondary=db.update(2,"","Otra guía","",xml("La Promesa T1 E42","20261231191700 +0100",
            "20261231201700 +0100","<desc>Sinopsis del episodio.</desc><category>Serie</category>"))
        val ch=arrayOf("c","La 1","","")
        db.prefs.edit().putString("2rank0","$primary,$secondary")
            .putString("map/field/1/tdt/c",primary).putBoolean("filltdt",true).commit()
        val t=Catalog.time(start)
        val show=db.grid("tdt",ch,t,t+3600000).single()
        assertEquals(t,show.start)
        assertEquals("La Promesa",show.title)
        assertEquals("Sinopsis del episodio.",show.description)
        assertEquals("Serie",show.genre)
        db.prefs.edit().putString("map/field/1/tdt/c","-").commit()
        assertEquals("",db.grid("tdt",ch,t,t+3600000).single().description)
        db.prefs.edit().putString("map/field/1/tdt/c",primary).putBoolean("filltdt",false).commit()
        assertEquals("",db.grid("tdt",ch,t,t+3600000).single().description)
        db.update(2,primary,"","",xml("La Promesa T1 E43",start,end,""))
        db.prefs.edit().putBoolean("filltdt",true).commit()
        assertEquals("",db.grid("tdt",ch,t,t+3600000).single().description)
    }

    @Test fun widgetArtworkIdentitySurvivesMetadataChangesAndBoundsBitmapSize(){
        val group=ChannelGroup("1",listOf(Broadcast.Internet(one.tv.domain.models.Entry("x","",
            one.tv.domain.models.Station("1","1"),""))))
        val row=GridProgramme(100,200,"Código 10","","","","","","","")
        val key=DashboardArtwork.visualKey(group,row,true)
        assertEquals(key,DashboardArtwork.visualKey(group,row.copy(description="New description",end=201),true))
        assertNotEquals(key,DashboardArtwork.visualKey(group,row,false))
        assertNotEquals(key,DashboardArtwork.visualKey(group,row.copy(start=200),true))
        assertEquals(432 to 243,DashboardArtwork.thumbnailSize(640,360,true))
        assertEquals(240 to 360,DashboardArtwork.thumbnailSize(300,450,false))
    }

    @Test fun historicalArtworkFillsOnlyTheImageForTheMatchingChannel(){
        val db=Catalog(RuntimeEnvironment.getApplication())
        val today=java.time.LocalDate.now()
        val xml="""<tv><channel id="c"><display-name>Tele</display-name></channel>
            <programme channel="c" start="20261215120000 +0000" stop="20261215130000 +0000"><title>Otro programa</title></programme>
            <programme-artwork channel="c" title="betapodcast" first="${today.minusDays(2)}" last="${today.minusDays(1)}"
            fanart="https://example.org/land.jpg" poster="https://example.org/poster.jpg"/></tv>"""
        val id=db.update(2,"","Sincro","",ByteArrayInputStream(xml.toByteArray()))
        val ch=arrayOf("c","Tele","","")
        val t=Catalog.time("20261215120000 +0000")
        val show=db.grid("tdt",ch,t,t+3600000).single().copy(title="Beta Podcast T7")
        assertEquals(listOf("https://example.org/land.jpg"),db.guideResolver().artworkFor("tdt",ch,show,true).candidates.map { it.url })
        assertNull(db.guideResolver().artworkFor("tdt",ch,show,true).episode)
        assertTrue(db.guideResolver().artworkFor("tdt",arrayOf("different","Another","",""),show,true).candidates.isEmpty())
        db.prefs.edit().putBoolean("filltdt",false).commit()
        assertTrue(db.guideResolver().artworkFor("tdt",ch,show,true).candidates.isEmpty())
        db.prefs.edit().putBoolean("filltdt",true).putBoolean("on"+id,false).commit()
        assertTrue(db.guideResolver().artworkFor("tdt",ch,show,true).candidates.isEmpty())
    }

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

    @Test fun remoteAddressSurvivesFileImportsAndManualRefresh(){
        val db=Catalog(RuntimeEnvironment.getApplication())
        fun xml(title:String)=ByteArrayInputStream("""<tv><channel id="c"><display-name>Canal</display-name></channel>
            <programme channel="c" start="20261229230000 +0100" stop="20261230024000 +0100">
            <title>$title</title></programme></tv>""".toByteArray())
        val address="https://example.org/epg.xml.gz"
        val id=db.update(2,"","Mi EPG",address,xml("Original"))
        db.prefs.edit().putString("fanarttdt",id).apply()
        db.update(2,id,"Mi EPG","content://documents/updated.xml",xml("Actualizado"))
        assertEquals(address,db.rows("SELECT url FROM sources WHERE id=?",id).single()[0])
        db.update(2,id,"Mi EPG","",xml("Archivo QR"))
        assertEquals(address,db.rows("SELECT url FROM sources WHERE id=?",id).single()[0])
        assertEquals(id,db.update(2,id,"",address,xml("Manual"),true))
        assertEquals(address,db.rows("SELECT url FROM sources WHERE id=?",id).single()[0])
        assertEquals("Mi EPG",db.rows("SELECT name FROM sources WHERE id=?",id).single()[0])
        assertEquals("Manual",db.rows("SELECT title FROM shows WHERE s=?",id).single()[0])
        assertEquals(id,db.prefs.getString("fanarttdt",""))
        val now=System.currentTimeMillis()
        db.db.execSQL("UPDATE sources SET stamp=? WHERE id=?",arrayOf<Any>(now-48*3600000L,id))
        assertTrue(ManualGuideRefresh.dueSources(db,now).contains(ManualGuideRefresh.Due(id,address)))
    }

    @Test fun recoversOnlyKnownMissingAddressesWithoutOverwritingConfiguredOnes(){
        val db=Catalog(RuntimeEnvironment.getApplication())
        fun source(name:String,url:String):String {
            val values=android.content.ContentValues().apply {
                put("k",2);put("name",name);put("url",url);put("stamp",0L)
                put("status","Correcta");put("embedded","")
            }
            return db.db.insertOrThrow("sources",null,values).toString()
        }
        val sincro=source("Sincroguía fanarts","")
        val tdt=source("TDT Channels","")
        val unknown=source("Mi EPG","")
        val explicit=source("Sincroguía","https://example.org/custom.gz")
        db.restoreKnownEpgUrls()
        fun url(id:String)=db.rows("SELECT url FROM sources WHERE id=?",id).single()[0]
        assertEquals("https://raw.githubusercontent.com/Ayanabyte/OneTV-EPG/main/output/epg.xml.gz",url(sincro))
        assertEquals("https://www.tdtchannels.com/epg/TV.xml.gz",url(tdt))
        assertEquals("",url(unknown))
        assertEquals("https://example.org/custom.gz",url(explicit))
        assertTrue(ManualGuideRefresh.dueSources(db,System.currentTimeMillis()).any { it.id==sincro })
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
