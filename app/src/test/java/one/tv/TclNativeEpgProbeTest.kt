package one.tv

import org.junit.Assert.*
import org.junit.Test

class TclNativeEpgProbeTest {
    @Test fun onlyMatchesSantCugatChannel() {
        assertTrue(TclNativeEpgProbe.isTarget("TV Sant Cugat HD"))
        assertTrue(TclNativeEpgProbe.isTarget("Televisió Sant Cugat"))
        assertTrue(TclNativeEpgProbe.isTarget("Sant Cugat"))
        assertFalse(TclNativeEpgProbe.isTarget("Cugat Mèdia"))
        assertFalse(TclNativeEpgProbe.isTarget("TV3 UHD"))
    }

    @Test fun refusesInvalidEventIntervals() {
        val now = 1797782400000L
        assertTrue(TclNativeEpgProbe.validInterval(now - 60000, now + 60000, now))
        assertFalse(TclNativeEpgProbe.validInterval(now, now, now))
        assertFalse(TclNativeEpgProbe.validInterval(now / 1000, now / 1000 + 1, now))
        assertFalse(TclNativeEpgProbe.validInterval(now + 60000, now - 60000, now))
    }
}
