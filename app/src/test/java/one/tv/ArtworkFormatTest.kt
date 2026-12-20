package one.tv

import one.tv.data.cache.ImageStore
import org.junit.Assert.*
import org.junit.Test

class ArtworkFormatTest {
    @Test fun neverUseAPortraitForFanartOrLandscapeForPoster(){
        assertFalse(ImageStore.matchesArtworkFormat(300,450,true))
        assertTrue(ImageStore.matchesArtworkFormat(1280,720,true))
        assertTrue(ImageStore.matchesArtworkFormat(300,450,false))
        assertFalse(ImageStore.matchesArtworkFormat(1280,720,false))
        assertFalse(ImageStore.matchesArtworkFormat(320,320,true))
        assertFalse(ImageStore.matchesArtworkFormat(320,320,false))
        assertFalse(ImageStore.matchesArtworkFormat(0,320,false))
    }
}
