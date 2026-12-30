package one.tv
import one.tv.ui.components.*
import org.junit.Test
import org.junit.Assert.*
class PanelTest {
    @Test fun separateRefreshActionIsPreserved(){
        var opened=0
        var refreshed=0
        val model=PanelState()
        model.show("EPG",listOf(Option("Sincroguía",submenu=true,rightLabel="Actualizar",
            right={refreshed++}){opened++}))
        val row=model.panel.value.options.single()
        assertEquals("Actualizar",row.rightLabel)
        row.right!!.invoke()
        assertEquals(1,refreshed)
        assertEquals(0,opened)
        row.action!!.invoke()
        assertEquals(1,opened)
    }
    @Test fun suggestsKnownSincroguiaUrlOnly(){
        assertEquals("https://raw.githubusercontent.com/Ayanabyte/OneTV-EPG/main/output/epg.xml.gz",
            GuideRefreshUi.suggestedUrl("Sincroguía fanarts"))
        assertEquals("",GuideRefreshUi.suggestedUrl("EPG DobleM"))
    }
    @Test fun clampsFocusAfterDeletion() {
        val model=PanelState()
        model.show("A", listOf(Option("1"),Option("2")),1)
        assertEquals(1,model.panel.value.focus)
        model.show("A",listOf(Option("1")),model.cursor)
        assertEquals(0,model.panel.value.focus)
        model.reset()
        assertTrue(model.panel.value.options.isEmpty())
    }
}