package one.tv

import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import one.tv.system.preferences.OnePreferences

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class,qualifiers="w960dp-h540dp-land")
class SettingsComposeTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    @Test fun categoriesAndFocus(){
        lateinit var host:SettingsHost
        ui.runOnUiThread {
            val a=ui.activity
            host=SettingsHost(a,OnePreferences.home(a),{}, {},SourceCatalog(a),{},TdtSelection(a),{}, {_,_->})
            a.setContentView(host.view())
        }
        ui.onNodeWithText("Menú superior").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        ui.onNodeWithText("Contenido de Inicio").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        ui.onNodeWithText("Contenido destacado").assertIsFocused()
        ui.runOnIdle { Assert.assertTrue(host.backPanel()) }
        ui.onNodeWithText("Contenido de Inicio").assertIsFocused()
    }
}