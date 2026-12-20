package one.tv

import org.junit.Assert.*
import org.junit.Test

class TclNativeEpgProbeTest {
    @Test fun matchesNativeIdentityWithoutGuessingQualityOrChannel() {
        assertTrue(TclNativeEpgProbe.sameName("TV Sant Cugat HD","TV Sant Cugat HD"))
        assertTrue(TclNativeEpgProbe.sameName("Televisió Sant Cugat","Televisio Sant Cugat"))
        assertFalse(TclNativeEpgProbe.sameName("TV Sant Cugat HD","TV Sant Cugat"))
        assertFalse(TclNativeEpgProbe.sameName("CANAL 4","CANAL 4 HD"))
        assertFalse(TclNativeEpgProbe.sameName("",""))
    }

    @Test fun textExportOnlyIncludesRequestedChannels(){
        assertTrue(TclNativeEpgProbe.isTextChannel("TV Sant Cugat HD"))
        assertTrue(TclNativeEpgProbe.isTextChannel("CANAL 4"))
        assertTrue(TclNativeEpgProbe.isTextChannel("HIT TV"))
        assertTrue(TclNativeEpgProbe.isTextChannel("molahitstv"))
        assertTrue(TclNativeEpgProbe.isTextChannel("Mola Hits TV HD"))
        assertFalse(TclNativeEpgProbe.isTextChannel("Canal Terrassa HD"))
        assertFalse(TclNativeEpgProbe.isTextChannel("TV Sabadell-Vallès"))
        assertFalse(TclNativeEpgProbe.isTextChannel("TV3"))
    }

    @Test fun refusesInvalidEventIntervals() {
        val now = 1797782400000L
        assertTrue(TclNativeEpgProbe.validInterval(now - 60000, now + 60000, now))
        assertFalse(TclNativeEpgProbe.validInterval(now, now, now))
        assertFalse(TclNativeEpgProbe.validInterval(now / 1000, now / 1000 + 1, now))
        assertFalse(TclNativeEpgProbe.validInterval(now + 60000, now - 60000, now))
    }
}
