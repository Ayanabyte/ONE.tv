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
}
