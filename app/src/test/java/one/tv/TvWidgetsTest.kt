package one.tv

import org.junit.Assert.*
import org.junit.Test

class TvWidgetsTest {
    @Test fun widgetDefaultsAndSavedOrder(){
        val defaults=TvWidgetSettings.order("")
        assertEquals(listOf(TvWidget.LIVE,TvWidget.RECENT,TvWidget.CONTINUE,TvWidget.HIGHLIGHTS),defaults.filter { it.defaultEnabled })
        val restored=TvWidgetSettings.order("FAVOURITES|LIVE|FAVOURITES|UNKNOWN")
        assertEquals(TvWidget.FAVOURITES,restored.first())
        assertEquals(TvWidget.values().size,restored.size)
    }
    @Test fun currentNextAndProgressUseActualProgrammeTimes(){
        fun programme(a:Long,b:Long,title:String)=GridProgramme(a,b,title,"","","","","","","")
        val p=programme(100,200,"Current")
        val next=programme(200,300,"Next")
        assertEquals(p,DashboardProgrammes.current(listOf(p,next),150))
        assertEquals(next,DashboardProgrammes.next(listOf(p,next),150))
        assertEquals(.5f,DashboardProgrammes.progress(p,150),.001f)
        assertEquals(1f,DashboardProgrammes.progress(p,250),.001f)
        assertNull(DashboardProgrammes.current(listOf(p,next),300))
    }
    @Test fun onlyMoviesAndSeriesUsePortraitArtwork(){
        assertTrue(DashboardProgrammes.usesPoster(TvWidget.MOVIES))
        assertTrue(DashboardProgrammes.usesPoster(TvWidget.SERIES))
        assertFalse(DashboardProgrammes.usesPoster(TvWidget.HIGHLIGHTS))
        assertFalse(DashboardProgrammes.usesPoster(TvWidget.LIVE))
    }
    @Test fun otherChannelsFollowGuideOrderAndHaveProgrammeTitles(){
        fun group(id:String)=ChannelGroup(id,listOf(Broadcast.Internet(one.tv.domain.models.Entry("x","",
            one.tv.domain.models.Station(id,id),""))))
        fun show(g:ChannelGroup,title:String)=DashboardShow(g,GridProgramme(100,200,title,"","","","","","",""))
        val groups=listOf("1","2","3","4","5","6").map(::group)
        val data=listOf(show(groups[4],"Five"),show(groups[2],"Three"),show(groups[0],"Main"),
            show(groups[3],""),show(groups[1],"Two"),show(groups[5],"Six")).associateBy { it.group.key }
        assertEquals(listOf("2","3","5","6"),DashboardProgrammes.otherChannels(groups,data,"1").map { it.group.key })
    }
    @Test fun dashboardScanIsBoundedAndKeepsMainAndGuideOrder(){
        fun group(id:String)=ChannelGroup(id,listOf(Broadcast.Internet(one.tv.domain.models.Entry("x","",
            one.tv.domain.models.Station(id,id),""))))
        val groups=(1..200).map { group(it.toString()) }
        val priority=listOf(groups.last())+groups.reversed()
        val broad=DashboardProgrammes.scanGroups(priority,groups,true)
        assertEquals(16,broad.size)
        assertEquals(groups.last(),broad.first())
        assertEquals(groups.take(8),broad.drop(1).take(8))
        assertEquals(broad.size,broad.distinctBy { it.key }.size)
        assertEquals(8,DashboardProgrammes.scanGroups(priority,groups,false).size)
    }
    @Test fun portraitLookupMatchesOnlyTheSameBroadcast(){
        val p=GridProgramme(100,200,"Programa","desc","","","","","","")
        assertTrue(DashboardProgrammes.sameProgramme(p,p.copy(image="poster")))
        assertFalse(DashboardProgrammes.sameProgramme(p,p.copy(start=200,end=300)))
        assertFalse(DashboardProgrammes.sameProgramme(p,p.copy(title="Otro programa")))
    }
}
