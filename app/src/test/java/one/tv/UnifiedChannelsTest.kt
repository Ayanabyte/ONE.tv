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

    @Test fun zappingUsesVisibleUnifiedOrderAndWraps(){
        val a=Broadcast.Terrestrial(2,Channels.Channel(22L,"input","2","Antena 3",1,Channels.Service.TV))
        val b=Broadcast.Internet(iptv("Energy"))
        val c=Broadcast.Terrestrial(0,Channels.Channel(11L,"input","1","La 1",1,Channels.Service.TV))
        val hidden=ChannelGroup("hidden",listOf(Broadcast.Internet(iptv("Oculto"))))
        val groups=listOf(ChannelGroup("a",listOf(a)),hidden,ChannelGroup("b",listOf(b)),ChannelGroup("c",listOf(c)))
        assertEquals(b,adjacentBroadcast(groups,a,1,setOf("hidden")))
        assertEquals(a,adjacentBroadcast(groups,b,-1,setOf("hidden")))
        assertEquals(c,adjacentBroadcast(groups,a,-1,setOf("hidden")))
        assertEquals(a,adjacentBroadcast(groups,c,1,setOf("hidden")))
    }

    @Test fun keepsDistinctStationsAndExcludesRadio(){
        val channels=unifyChannels(listOf(tdt("Radio",Channels.Service.RADIO)),listOf(
            iptv("Canal + FHD"),iptv("Canal + 4K"),iptv("Canal 2 HD"),iptv("Canal HD")
        ))
        assertEquals(3,channels.size)
        assertEquals("Canal + 4K",channels.first().preferred.name)
    }
}
