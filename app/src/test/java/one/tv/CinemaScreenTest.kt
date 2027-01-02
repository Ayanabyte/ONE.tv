package one.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        ui.onNodeWithTag("cinema-clock").assertIsDisplayed()
        ui.onNodeWithTag("cinema-clock").assertTextEquals("22:45")
        ui.onNodeWithText("VISTA PREVIA").assertDoesNotExist()
        val imdb=ui.onNodeWithTag("score-imdb").getUnclippedBoundsInRoot()
        for(id in listOf("rt-fresh","rt-hot","metacritic")){
            val badge=ui.onNodeWithTag("score-"+id).getUnclippedBoundsInRoot()
            assertEquals(imdb.right-imdb.left,badge.right-badge.left)
            assertEquals(imdb.bottom-imdb.top,badge.bottom-badge.top)
        }
        ui.onNodeWithText("Quedan 1 h 43 min").assertIsDisplayed()
        ui.onNodeWithText("Cuatro").assertDoesNotExist()
        for(i in 1..6)ui.onNodeWithText(i.toString()).assertIsDisplayed()
    }
    @Test fun compositeSubtitleIsNotShownAsSecondMetadataRow(){
        val old=cinemaSample()
        val repeated="Entretenimiento,Concurso | 2025 | TP | ★5.8/10"
        val p=old.selected!!.copy(title="Saber y Ganar",subtitle=repeated,year="1997",genre="Entretenimiento, Concurso",age="TP")
        val s=old.copy(rows=old.rows+(old.group!!.key to listOf(p)))
        ui.setContent { CompositionLocalProvider(LocalInspectionMode provides true) {
            CinemaScreen(s,CinemaDetail(p,emptyList(),"tv"),ChannelLogos(ui.activity)) { Box(Modifier) }
        } }
        ui.onNodeWithText(repeated).assertDoesNotExist()
        ui.onNodeWithText("1997 · Entretenimiento, Concurso",substring=true).assertIsDisplayed()
    }
    @Test fun selectedSeriesShowsEpisodeBelowCleanTitle(){
        val old=cinemaSample()
        val p=old.selected!!.copy(title="The Closer T4 E7 Muerte en el trabajo",
            subtitle="Muerte en el trabajo",episode="T4 E7",genre="Series, Policíaca")
        val s=old.copy(rows=old.rows+(old.group!!.key to listOf(p)))
        ui.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                CinemaScreen(s,CinemaDetail(p,emptyList(),"tv"),ChannelLogos(ui.activity)) { Box(Modifier) }
            }
        }
        ui.onNodeWithText("The Closer").assertIsDisplayed()
        ui.onNodeWithText("Temporada 4 · Episodio 7 · Muerte en el trabajo").assertIsDisplayed()
        ui.onNodeWithText("The Closer T4 E7 Muerte en el trabajo · Muerte en el trabajo").assertDoesNotExist()
    }
    @Test fun ratingsFitVerticallyAtTheRightOfThePosterAndDetails(){
        val old=cinemaSample()
        val p=old.selected!!.copy(age="12")
        val warnings=CinemaRatings.tags.values.map { Advisory(it.file,it.name,2) }
        ui.setContent { CompositionLocalProvider(LocalInspectionMode provides true) {
            CinemaScreen(old,CinemaDetail(p,warnings,"movie"),ChannelLogos(ui.activity))
        } }
        val age=ui.onNodeWithTag("cinema-age").getUnclippedBoundsInRoot()
        val clock=ui.onNodeWithTag("cinema-clock").getUnclippedBoundsInRoot()
        assertTrue(age.right<=clock.left)
        var last=age.bottom
        CinemaRatings.tags.keys.forEach { id ->
            val node=ui.onNodeWithTag("cinema-descriptor-"+id)
            node.assertIsDisplayed()
            val bounds=node.getUnclippedBoundsInRoot()
            assertTrue(bounds.top>=last)
            last=bounds.bottom
        }
    }

    @Test fun cardsKeepTheirWidthWhenTheNumberOfWarningsChanges(){
        val warnings=mutableStateOf(listOf(Advisory("violencia","Violencia",2)))
        ui.setContent {
            Box(Modifier.size(778.dp,32.dp)){
                CinemaLabels("7",warnings.value)
            }
        }
        val age=ui.onNodeWithTag("cinema-age").getUnclippedBoundsInRoot()
        val violence=ui.onNodeWithTag("cinema-descriptor-violencia").getUnclippedBoundsInRoot()
        ui.runOnIdle {
            warnings.value=CinemaRatings.tags.values.map { Advisory(it.file,it.name,1) }
        }
        assertEquals(age,ui.onNodeWithTag("cinema-age").getUnclippedBoundsInRoot())
        assertEquals(violence,ui.onNodeWithTag("cinema-descriptor-violencia").getUnclippedBoundsInRoot())
        CinemaRatings.tags.keys.forEach { id ->
            ui.onNodeWithTag("cinema-descriptor-"+id).assertIsDisplayed()
        }
        ui.runOnIdle { warnings.value=listOf(Advisory("sexo","Sexo",0)) }
        ui.onNodeWithTag("cinema-descriptor-sexo").assertDoesNotExist()
        assertEquals(age,ui.onNodeWithTag("cinema-age").getUnclippedBoundsInRoot())
    }
    @Test fun thumbnailAppearsOnlyWhenDecoded(){
        val p=cinemaSample().selected!!
        val bitmap=mutableStateOf<android.graphics.Bitmap?>(null)
        val typeface=android.graphics.Typeface.DEFAULT
        ui.setContent {
            Box(Modifier.size(250.dp,45.dp)){
                CinemaBlock(p,0f,500f,-10f,true,false,typeface,typeface,bitmap=bitmap.value)
            }
        }
        ui.onNodeWithContentDescription("Miniatura: Origen").assertDoesNotExist()
        ui.runOnIdle { bitmap.value=android.graphics.Bitmap.createBitmap(160,90,android.graphics.Bitmap.Config.ARGB_8888) }
        ui.onNodeWithContentDescription("Miniatura: Origen").assertIsDisplayed()
        ui.runOnIdle { bitmap.value=android.graphics.Bitmap.createBitmap(90,160,android.graphics.Bitmap.Config.ARGB_8888) }
        ui.onNodeWithContentDescription("Miniatura: Origen").assertDoesNotExist()
        ui.runOnIdle { bitmap.value=null }
        ui.onNodeWithContentDescription("Miniatura: Origen").assertDoesNotExist()
    }
    @Test fun portraitGridShowsPosterWithoutAcceptingFanart(){
        val p=cinemaSample().selected!!
        val bitmap=mutableStateOf<android.graphics.Bitmap?>(null)
        val typeface=android.graphics.Typeface.DEFAULT
        ui.setContent {
            Box(Modifier.size(250.dp,45.dp)){
                CinemaBlock(p,0f,500f,-10f,true,false,typeface,typeface,bitmap=bitmap.value,landscape=false)
            }
        }
        ui.onNodeWithContentDescription("Miniatura: Origen").assertDoesNotExist()
        ui.runOnIdle { bitmap.value=android.graphics.Bitmap.createBitmap(90,160,android.graphics.Bitmap.Config.ARGB_8888) }
        ui.onNodeWithContentDescription("Miniatura: Origen").assertIsDisplayed()
        ui.runOnIdle { bitmap.value=android.graphics.Bitmap.createBitmap(160,90,android.graphics.Bitmap.Config.ARGB_8888) }
        ui.onNodeWithContentDescription("Miniatura: Origen").assertDoesNotExist()
    }
    @Test fun everyAgeBadgeHasTheFullMark(){
        val age=mutableStateOf("16")
        ui.setContent { Box(Modifier.size(778.dp,32.dp)){ CinemaLabels(age.value,emptyList()) } }
        for(key in CinemaRatings.ages.keys){
            ui.runOnIdle { age.value=key }
            ui.onNodeWithContentDescription(ageMark(key)).assertIsDisplayed()
        }
    }
    @Test fun cinematicEditorOpensTheSameOptionsAndReturnsFromChannelPage(){
        lateinit var manager:CinemaChannelManagement
        lateinit var model:CinemaGuideViewModel
        val store=androidx.lifecycle.ViewModelStore()
        val context=ui.activity
        ui.runOnUiThread {
            val repo=CatalogRepository(context)
            model=androidx.lifecycle.ViewModelProvider(store,object:androidx.lifecycle.ViewModelProvider.Factory{
                @Suppress("UNCHECKED_CAST")
                override fun <T:androidx.lifecycle.ViewModel> create(modelClass:Class<T>):T=CinemaGuideViewModel(repo) as T
            })[CinemaGuideViewModel::class.java]
            manager=CinemaChannelManagement(context,repo,model,{}, {})
            val sample=cinemaSample()
            manager.setChannels(sample.channels,sample.live,null)
            manager.openMenu()
        }
        try{
            ui.setContent { one.tv.ui.theme.OneTheme { manager.Content() } }
            ui.onNodeWithText("Opciones de la parrilla").assertIsDisplayed()
            ui.onAllNodesWithText("Editar canal").onFirst().assertIsDisplayed()
            ui.onNodeWithText("Gestionar visibilidad").assertIsDisplayed()
            ui.onNodeWithText("Asignar EPG por lotes").assertIsDisplayed()
            ui.onNodeWithText("Reordenar canales").assertIsDisplayed()
            ui.runOnIdle {
                manager.editor.key(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_CENTER))
            }
            ui.onNodeWithText("EPG para fanart").assertIsDisplayed()
            ui.runOnIdle {
                manager.editor.key(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_BACK))
            }
            ui.onNodeWithText("Opciones de la parrilla").assertIsDisplayed()
            ui.runOnIdle {
                manager.editor.key(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_DOWN))
                manager.editor.key(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_CENTER))
                assertEquals(true,manager.batchActive)
                val before=manager.ui(model.state.value).marks[model.state.value.group!!.key]
                manager.batchKey(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_CENTER))
                manager.batchKey(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,android.view.KeyEvent.KEYCODE_DPAD_CENTER))
                assertEquals(if(before=="✓")"×" else "✓",manager.ui(model.state.value).marks[model.state.value.group!!.key])
            }
        }finally{ui.runOnUiThread { store.clear() }}
    }
}
