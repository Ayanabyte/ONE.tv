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

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class,qualifiers="w960dp-h540dp-land")
class SettingsComposeTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    @Test fun categoriesAndFocus(){
        lateinit var host:SettingsHost
        val a=ui.activity
        ui.runOnUiThread {
            host=SettingsHost(a,OnePreferences.home(a),{}, {},SourceCatalog(a),{},TdtSelection(a),{}, {_,_->})
            a.setContentView(host.view())
        }
        ui.onNode(hasText("Fuentes") and hasClickAction()).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        ui.onNode(hasText("Televisión") and hasClickAction()).assertIsFocused()
        ui.onNode(hasText("Guía de programación") and hasClickAction()).assertExists()
        ui.onNode(hasText("Proveedores de metadatos") and hasClickAction()).assertExists()
        ui.runOnIdle { Assert.assertTrue(host.backPanel()) }
        ui.onNode(hasText("Fuentes") and hasClickAction()).assertIsFocused()
        for(title in listOf("Fuentes","Televisión","EPG")){
            // The currently focused semantics node disambiguates a sidebar item
            // from any similarly named source link in the right-hand panel.
            ui.onNode(hasText(title) and hasClickAction() and isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
        }
        ui.onNode(hasText("Widgets") and hasClickAction()).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        ui.onNode(hasText("Mostrar último canal") and hasClickAction()).assertIsFocused()
        ui.runOnIdle { Assert.assertTrue(host.backPanel()) }
        ui.onNode(hasText("Widgets") and hasClickAction()).assertIsFocused()
    }
    @Test fun launcherIconSelectorShowsAllChoices(){
        val a=ui.activity
        ui.runOnUiThread {
            val host=SettingsHost(a,OnePreferences.home(a),{}, {},SourceCatalog(a),{},TdtSelection(a),{}, {_,_->})
            a.setContentView(host.view())
        }
        for(title in listOf("Fuentes","Televisión","EPG","Widgets","Menú superior")){
            ui.onNode(hasText(title) and hasClickAction() and isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
        }
        ui.onNode(hasText("Apariencia") and hasClickAction()).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        ui.onNode(hasText("Icono del launcher") and hasClickAction()).assertIsFocused().performClick()
        ui.onNode(hasText("O! clásico") and hasClickAction()).assertExists()
        ui.onNode(hasText("One TV a color") and hasClickAction()).assertExists()
        ui.onNode(hasText("One TV minimalista") and hasClickAction()).assertExists()
        ui.onNode(hasText("One Entertainment amarillo") and hasClickAction()).assertExists()
    }
}
