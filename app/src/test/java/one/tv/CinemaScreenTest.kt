package one.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class,qualifiers="w960dp-h540dp-land-xhdpi")
class CinemaScreenTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()

    @Test fun previewRendersAcrossMidnight(){
        ui.setContent { CompositionLocalProvider(LocalInspectionMode provides true) { CinemaPreview() } }
        ui.onAllNodesWithText("Origen").onFirst().assertIsDisplayed()
        ui.onNodeWithText("22:45").assertIsDisplayed()
        ui.onNodeWithText("Quedan 1 h 43 min").assertIsDisplayed()
        ui.onNodeWithText("Cuatro").assertDoesNotExist()
        for(i in 1..6)ui.onNodeWithText(i.toString()).assertIsDisplayed()
    }
}
