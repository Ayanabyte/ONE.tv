package one.tv

import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class RatingsTest {
    @Test fun missingIsNotNone(){
        val xml="Violencia:3|Sexo:Moderado|Lenguaje:mild|Miedo:0|Alcohol"
        val all=Ratings.combine(xml,emptyList(),true)
        assertEquals(5,all.size)
        assertNull(all.single { it.icon=="alcohol" }.severity)
        assertEquals(listOf(3,2,1,0),all.mapNotNull { it.severity })
        assertFalse(Ratings.combine(xml,emptyList(),false).any { it.icon=="miedo" })
        assertEquals("Sin datos",Ratings.level(null))
        assertEquals("Ninguno",Ratings.level(0))
    }
    @Test fun explicitXmlWinsAndGroupsStayGrouped(){
        val data=listOf(Advisory("violencia","Violencia",3), Advisory("drogas","Sustancias",2))
        val r=Ratings.combine("violencia:1|tabaco",data,true)
        assertEquals(1,r.single { it.icon=="violencia" }.severity)
        assertNull(r.single { it.icon=="tabaco" }.severity)
        assertEquals(2,r.single { it.label=="Sustancias" }.severity)
    }
}
