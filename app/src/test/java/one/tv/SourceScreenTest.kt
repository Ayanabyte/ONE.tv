package one.tv

import androidx.compose.ui.test.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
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
        ui.waitUntil(10000) {
            ui.mainClock.advanceTimeBy(64)
            ui.onAllNodesWithText("Nueva fuente").fetchSemanticsNodes().any { it.boundsInRoot.width>0 && it.boundsInRoot.height>0 }
        }
        ui.onNodeWithText("Nueva fuente").assertIsDisplayed()
        ui.onNode(hasSetTextAction()).assertIsFocused().performTextInput("Televisión")
        ui.mainClock.advanceTimeBy(100)
        ui.onNodeWithText("Televisión").assertExists()
        // Use remote-control key events, not touch semantics, to reproduce the TV bug.
        ui.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.DirectionDown) }
        ui.mainClock.advanceTimeBy(150)
        ui.onNodeWithText("Aceptar").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        ui.mainClock.advanceTimeBy(150)
        ui.onNodeWithText("Cancelar").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        ui.mainClock.advanceTimeBy(150)
        ui.onNodeWithText("Aceptar").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        ui.mainClock.advanceTimeBy(150)
        ui.onNode(hasSetTextAction()).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        ui.mainClock.advanceTimeBy(150)
        ui.onNodeWithText("Aceptar").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        ui.waitUntil(10000) {
            ui.mainClock.advanceTimeBy(64)
            ui.onAllNodesWithText("URL HTTP o HTTPS").fetchSemanticsNodes().isNotEmpty()
        }
        ui.mainClock.advanceTimeBy(300)
        ui.onNode(hasSetTextAction()).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        ui.mainClock.advanceTimeBy(150)
        ui.onNodeWithText("Aceptar").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        ui.mainClock.advanceTimeBy(150)
        ui.onNodeWithText("Cancelar").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        ui.mainClock.advanceTimeBy(400)
        ui.mainClock.autoAdvance=true
        ui.onNodeWithText("Añadir archivo").assertIsDisplayed()
    }
}