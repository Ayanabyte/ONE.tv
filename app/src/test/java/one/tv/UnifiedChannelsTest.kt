package one.tv

import one.tv.domain.models.Entry
import one.tv.domain.models.Station
import org.junit.Assert.*
import org.junit.Test

class UnifiedChannelsTest {
    private fun tdt(name:String, service:Channels.Service=Channels.Service.TV) =
        Channels.Channel(1L,"input","1",name,1,service)

    private fun iptv(name:String, source:String="1") =
        Entry(source,"Lista",Station(name,name),"https://example.invalid/stream")

    @Test fun tdtWinsAndVariantsStayOrdered(){
        val group=unifyChannels(
            listOf(tdt("La 1 SD"),tdt("La 1 HD")),
            listOf(iptv("La 1 HD"),iptv("La 1 (UHD)"))
        ).single()
        assertTrue(group.preferred is Broadcast.Terrestrial)
        assertEquals(listOf("La 1 HD","La 1 SD","La 1 (UHD)","La 1 HD"),group.broadcasts.map { it.name })
        assertEquals(1,(group.preferred as Broadcast.Terrestrial).index)
    }

    @Test fun keepsDistinctStationsAndExcludesRadio(){
        val channels=unifyChannels(listOf(tdt("Radio",Channels.Service.RADIO)),listOf(
            iptv("Canal + FHD"),iptv("Canal + 4K"),iptv("Canal 2 HD"),iptv("Canal HD")
        ))
        assertEquals(3,channels.size)
        assertEquals("Canal + 4K",channels.first().preferred.name)
    }
}
