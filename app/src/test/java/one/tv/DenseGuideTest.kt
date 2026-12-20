package one.tv

import org.junit.Assert.*
import org.junit.Test

class DenseGuideTest {
    private fun event(start:Long,minutes:Int,title:String="Track")=GridProgramme(
        start,start+minutes*60_000L,title,"","","","","","",""
    )

    @Test fun recognizesMusicSizedEventsWithoutChangingNormalRows(){
        val tracks=(0..9).map { event(it*240_000L,4) }
        assertTrue(isDenseGuide(tracks))
        assertFalse(isDenseGuide(tracks.take(3)))
        assertFalse(isDenseGuide((0..4).map { event(it*1_800_000L,30) }))
        assertFalse(isDenseGuide(listOf(event(0,4),event(240_000L,5),event(540_000L,45),event(3_240_000L,40))))
    }

    @Test fun nextTwoRetainOriginalTitlesAndTimes(){
        val tracks=(0..6).map { event(it*240_000L,4,"Track "+it) }
        val result=nextDenseEntries(tracks.reversed()+tracks[2],tracks[1].end)
        assertEquals(listOf(tracks[2],tracks[3]),result)
        assertEquals(emptyList<GridProgramme>(),nextDenseEntries(tracks,tracks.last().end))
    }
}
