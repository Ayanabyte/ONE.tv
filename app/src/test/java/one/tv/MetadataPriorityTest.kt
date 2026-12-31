package one.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class MetadataPriorityTest {
    @Test fun orderOverridesNonEmptyEpg() {
        assertEquals("TMDB", MetadataPriority.choose(listOf("tmdb","epg","trakt"),"EPG","TMDB","Trakt"))
    }
    @Test fun missingValueFallsThrough() {
        assertEquals("Trakt", MetadataPriority.choose(listOf("tmdb","trakt","epg"),"EPG","","Trakt"))
    }
    @Test fun tvdbCanBeSelectedOrFallThrough() {
        assertEquals("Capítulo TVDB",MetadataPriority.choose(listOf("tvdb","epg","tmdb","trakt"),"EPG","TMDB","Trakt","Capítulo TVDB"))
        assertEquals("TMDB",MetadataPriority.choose(listOf("tvdb","tmdb","epg"),"EPG","TMDB",""," "))
    }
    @Test fun allMissingReturnsEmpty() {
        assertEquals("", MetadataPriority.choose(listOf("epg","tmdb","trakt"),""," ",""))
    }
}
