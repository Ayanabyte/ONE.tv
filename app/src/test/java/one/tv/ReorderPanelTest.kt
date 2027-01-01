package one.tv

import one.tv.ui.components.Panel
import one.tv.ui.components.ReorderPanel
import org.junit.Assert.*
import org.junit.Test

class ReorderPanelTest {
    @Test fun moveIsStagedUntilSecondOk() {
        var visible=Panel()
        val saved=mutableListOf<List<String>>()
        val editor=ReorderPanel("Prioridad",listOf("EPG","TMDB","TVDB"),{it},{saved.add(it)}){visible=it}
        visible=editor.panel()
        visible.options[0].action!!.invoke()
        visible.options[0].moveDelta!!.invoke(1)
        visible.options[1].moveDelta!!.invoke(1)
        assertEquals(2,visible.focus)
        assertEquals("3 · EPG",visible.options[2].title)
        assertTrue(saved.isEmpty())
        visible.options[2].moveDelta!!.invoke(1)
        assertEquals(2,visible.focus)
        visible.options[2].action!!.invoke()
        assertEquals(listOf(listOf("TMDB","TVDB","EPG")),saved)
        assertNull(visible.options[2].cancelMove)
    }

    @Test fun backRestoresOriginalOrderAndFocus() {
        var visible=Panel()
        val saved=mutableListOf<List<String>>()
        val editor=ReorderPanel("Prioridad",listOf("EPG","TMDB","TVDB"),{it},{saved.add(it)}){visible=it}
        visible=editor.panel()
        visible.options[1].action!!.invoke()
        visible.options[1].moveDelta!!.invoke(-1)
        visible.options[0].cancelMove!!.invoke()
        assertEquals(listOf("1 · EPG","2 · TMDB","3 · TVDB"),visible.options.map { it.title })
        assertEquals(1,visible.focus)
        assertTrue(saved.isEmpty())
        assertNull(visible.options[1].cancelMove)
    }
}
