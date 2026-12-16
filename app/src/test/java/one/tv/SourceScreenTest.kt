package one.tv

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class,qualifiers="w960dp-h540dp-land")
class SourceScreenTest {
    @get:Rule val ui=createAndroidComposeRule<SourceScreen>()
    @Test fun startsAndOpensNameDialog(){
        ui.waitUntil(10000) { ui.onAllNodesWithText("Añadir URL").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Añadir mediante QR").assertIsFocused()
        // Advance a bounded number of frames while the text cursor has focus.
        ui.mainClock.autoAdvance=false
        ui.onNodeWithText("Añadir URL").performClick()
        ui.mainClock.advanceTimeBy(400)
        ui.onNodeWithText("Nueva fuente").assertIsDisplayed()
        ui.onNodeWithText("Cancelar").performClick()
        ui.mainClock.advanceTimeBy(400)
        ui.mainClock.autoAdvance=true
        ui.onNodeWithText("Añadir archivo").assertIsDisplayed()
    }
}