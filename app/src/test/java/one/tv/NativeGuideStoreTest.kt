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
class NativeGuideStoreTest {
    @Test fun providerFillsGapsAndIdleScanSkipsCoveredChannels(){
        val db=Catalog(RuntimeEnvironment.getApplication())
        val now=Catalog.time("20261215120000 +0000")
        val hour=3600000L
        val id="tdt/input/7"
        val other="tdt/input/8"
        fun station(key:String,vararg entries:NativeProgramme)=NativeStation(key,key,entries.toList())
        val source=NativeGuideStore.add(db)
        assertTrue(NativeGuideStore.needsRefresh(db,id,now))
        assertEquals(1,NativeGuideStore.save(db,listOf(station(id,NativeProgramme(now-hour,now+hour,"Direct EIT",""))),now))
        val provider=listOf(station(id,NativeProgramme(now,now+hour,"Stale provider",""),
            NativeProgramme(now+hour,now+3*hour,"Next","")),
            station(other,NativeProgramme(now,now+3*hour,"Other channel","")))
        assertEquals(2,NativeGuideStore.mergeProvider(db,provider,now))
        assertEquals(0,NativeGuideStore.mergeProvider(db,provider,now))
        assertEquals(listOf("Direct EIT","Next"),db.rows("SELECT title FROM shows WHERE s=? AND id=? ORDER BY a",source,id).map { it[0] })
        assertFalse(NativeGuideStore.needsRefresh(db,id,now))
        assertFalse(NativeGuideStore.needsRefresh(db,other,now))
        assertTrue(NativeGuideStore.needsRefresh(db,"tdt/input/9",now))
        db.prefs.edit().putBoolean("on"+source,false).apply()
        assertFalse(NativeGuideStore.needsRefresh(db,"tdt/input/9",now))
        assertEquals(0,NativeGuideStore.mergeProvider(db,listOf(station("tdt/input/9",NativeProgramme(now,now+hour,"Disabled",""))),now))
    }

    @Test fun nativeSourceIsFallbackAndCanBecomePreferred(){
        val db=Catalog(RuntimeEnvironment.getApplication())
        val start=Catalog.time("20261215120000 +0000")
        val end=start+3_600_000L
        val now=start+60_000L
        val id="tdt/input/7"
        val station=arrayOf(id,"Tele","","")
        assertEquals(1,NativeGuideStore.save(db,listOf(NativeStation(id,"Tele",
            listOf(NativeProgramme(start,end,"Native","")))),now))
        val native=NativeGuideStore.id(db)!!
        val xml="<tv><channel id='c'><display-name>Tele</display-name></channel><programme channel='c' start='20261215120000 +0000' stop='20261215130000 +0000'><title>XML</title></programme></tv>"
        val external=db.update(2,"","XML","",ByteArrayInputStream(xml.toByteArray()))
        assertEquals("XML",db.grid("tdt",station,start,end).single().title)
        assertFalse(db.order(2,2).contains(native))
        db.prefs.edit().putString("map/tdt/"+native+"/"+id,id)
            .putString("map/primary/tdt/"+id,native).apply()
        assertEquals("Native",db.grid("tdt",station,start,end).single().title)
        db.prefs.edit().putString("map/tdt/"+external+"/"+id,"c")
            .putString("map/primary/tdt/"+id,external).apply()
        assertEquals("XML",db.grid("tdt",station,start,end).single().title)
        db.prefs.edit().putBoolean("on"+native,false).apply()
        assertEquals(0,NativeGuideStore.save(db,listOf(NativeStation(id,"Tele",
            listOf(NativeProgramme(start,end,"Changed","")))),now))
        assertEquals("Native",db.rows("SELECT title FROM shows WHERE s=?",native).single()[0])
    }
}
