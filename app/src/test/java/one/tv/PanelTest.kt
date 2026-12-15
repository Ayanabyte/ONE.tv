package one.tv
import one.tv.ui.components.*
import org.junit.Test
import org.junit.Assert.*
class PanelTest {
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