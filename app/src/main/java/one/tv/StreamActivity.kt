package one.tv

import one.tv.domain.models.*
import one.tv.data.logos.*

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.tv.material3.*
import kotlinx.coroutines.*

class NowBar(context: Context) : TextView(context) {
    init {
        val unit = resources.displayMetrics.density
        val pad = (12 * unit).toInt()
        setPadding(2*pad,pad,2*pad,pad)
        setTextColor(android.graphics.Color.WHITE)
        textSize = 18f
        maxLines = 3
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(0xE6101418.toInt())
        isFocusable = false
    }
}



class StreamActivity : ComponentActivity() {
    companion object {
        @JvmStatic fun open(host:Activity, section:String) {
            host.startActivity(Intent(host,StreamActivity::class.java).putExtra("section",section))
        }
        internal fun resumeLocal(host:Activity,item:LocalResume) {
            host.startActivity(Intent(host,StreamActivity::class.java)
                .putExtra("section",item.section).putExtra("localUri",item.uri)
                .putExtra("localTitle",item.title).putExtra("localPosition",item.position))
        }
        internal fun openChannel(host:Activity, entry:Entry, editOpacity:Boolean=false) {
            host.startActivityForResult(Intent(host,StreamActivity::class.java)
                .putExtra("liveSource",entry.source)
                .putExtra("liveChannel",entry.channel.id)
                .putExtra("editGuideOpacity",editOpacity),92)
        }
    }

    private var previewBounds by mutableStateOf<android.graphics.Rect?>(null)
    private var playbackGuide by mutableStateOf<PlaybackGuide?>(null)
    private val guideKeys=mutableSetOf<Int>()
    private var zapJob:Job?=null

    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        val code=event.keyCode
        if(playbackGuide?.key(event)==true){
            if(event.action==KeyEvent.ACTION_DOWN)guideKeys.add(code)
            else if(event.action==KeyEvent.ACTION_UP)guideKeys.remove(code)
            return true
        }
        if(event.action==KeyEvent.ACTION_UP && guideKeys.remove(code)) return true
        if(playing && section=="TV" && code in setOf(KeyEvent.KEYCODE_CHANNEL_UP,KeyEvent.KEYCODE_CHANNEL_DOWN)){
            if(event.action==KeyEvent.ACTION_DOWN && playbackGuide==null)zap(if(code==KeyEvent.KEYCODE_CHANNEL_UP)1 else -1)
            return true
        }
        if(playing && section=="TV" && (code==KeyEvent.KEYCODE_DPAD_UP || code==KeyEvent.KEYCODE_DPAD_RIGHT || code==KeyEvent.KEYCODE_GUIDE || code==KeyEvent.KEYCODE_INFO) &&
            event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0){
            openPlaybackGuide(full=code==KeyEvent.KEYCODE_DPAD_RIGHT || code==KeyEvent.KEYCODE_GUIDE)
            guideKeys.add(code)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun zap(step:Int){
        if(zapJob?.isActive==true)return
        val current=entries.getOrNull(selected) ?: return
        zapJob=lifecycleScope.launch {
            val groups=LiveChannelNavigation.groups(this@StreamActivity,LiveChannelNavigation.local(this@StreamActivity))
            if(!playing || !resumed || playbackGuide!=null || entries.getOrNull(selected)!=current)return@launch
            adjacentBroadcast(groups,Broadcast.Internet(current),step,
                GuideChannelSettings.hidden(one.tv.system.preferences.OnePreferences.sources(this@StreamActivity)))?.let(::tuneLive)
        }
    }

    private fun tuneLive(next:Broadcast){
        when(next){
            is Broadcast.Internet -> {
                intent.removeExtra("cinemaReplay")
                if(directSource!=null){ entries=listOf(next.entry);play(0) }
                else {
                    val index=entries.indexOfFirst { it.source==next.entry.source && it.channel.id==next.entry.channel.id }
                    if(index>=0)play(index) else { entries=entries+next.entry;play(entries.lastIndex) }
                }
            }
            is Broadcast.Terrestrial -> {
                setResult(Activity.RESULT_OK,Intent().putExtra("guideTdtChannel",next.channel.id))
                finish()
            }
        }
    }

    private fun openPlaybackGuide(editOpacity:Boolean=false,full:Boolean=false){
        val current=entries[selected]
        playbackGuide=PlaybackGuide(this,{LiveChannelNavigation.local(this)},
            { !intent.hasExtra("cinemaReplay") && it is Broadcast.Internet && it.entry.source==current.source && it.entry.channel.id==current.channel.id },
            ::tuneLive,{playbackGuide=null; previewBounds=null},
            { it is Broadcast.Internet && it.entry.source==current.source && it.entry.channel.id==current.channel.id })
        if(editOpacity) playbackGuide?.startOpacityEdit()
        if(full) playbackGuide?.startFullGuide { previewBounds=it }
    }

    private val directSource by lazy { intent.getStringExtra("liveSource") }
    private val directLocal by lazy { intent.getStringExtra("localUri") }
    private fun closePlayer() {
        engine?.let { saveLocal(it) }
        if(directSource!=null || directLocal!=null) finish() else playing=false
    }

    private val badges by lazy { ChannelLogos(applicationContext) }
    private val repository by lazy { CatalogRepository(applicationContext) }
    private val section by lazy { intent.getStringExtra("section") ?: "TV" }
    private val local get() = section=="Series" || section=="Películas"
    private var playing by mutableStateOf(false)
    private var selected by mutableIntStateOf(0)
    private var entries by mutableStateOf<List<Entry>>(emptyList())
    private var resumed by mutableStateOf(false)
    private var position=0L
    private var autoPlay=true
    private var engine:ExoPlayer?=null

    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        setContent {
            one.tv.ui.theme.OneTheme {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    if (playing) {
                        BackHandler { closePlayer() }
                        if(resumed) PlayerScreen(entries[selected])
                        playbackGuide?.GuidePanel()
                    } else if(directSource!=null) DirectChannel() else if(directLocal!=null) DirectLocal() else Browser()
                }
            }
        }
    }

    override fun onResume() { super.onResume(); resumed=true }
    override fun onPause() {
        zapJob?.cancel()
        playbackGuide=null
        previewBounds=null
        guideKeys.clear()
        resumed=false
        engine?.let {
            saveLocal(it)
            position=if(it.isCurrentMediaItemLive) 0 else it.currentPosition
            autoPlay=it.playWhenReady
            it.pause()
        }
        super.onPause()
    }
    override fun onStop() {
        engine?.release()
        engine=null
        super.onStop()
    }

    private fun saveLocal(player:ExoPlayer){
        if(!local)return
        val item=entries.getOrNull(selected) ?: return
        val uri=Uri.parse(item.uri)
        if(contentResolver.persistedUriPermissions.none { it.uri==uri && it.isReadPermission })return
        val duration=player.duration
        if(duration>0)TvHistory.saveLocal(this,LocalResume(item.uri,item.name,section,
            player.currentPosition.coerceAtLeast(0L),duration))
    }

    @Composable private fun DirectLocal(){
        LaunchedEffect(Unit){
            val uri=directLocal.orEmpty()
            entries=listOf(Entry("",section,Station("",intent.getStringExtra("localTitle").orEmpty().ifBlank { section }),uri))
            selected=0
            position=intent.getLongExtra("localPosition",0L).coerceAtLeast(0L)
            autoPlay=true
            playing=true
        }
    }

    private fun play(index:Int) {
        position=0
        autoPlay=true
        selected=index
        playing=true
    }

    @Composable private fun DirectChannel(){
        var status by remember { mutableStateOf("Abriendo canal…") }
        LaunchedEffect(Unit){
            val entry=try {
                repository.televisionEntry(directSource.orEmpty(),intent.getStringExtra("liveChannel").orEmpty())
            } catch(_:android.database.SQLException){ null }
            if(entry==null) status="El canal ya no está disponible"
            else {
                entries=listOf(intent.getStringExtra("cinemaReplay")?.let { entry.copy(uri=it) } ?: entry)
                play(0)
                if(intent.getBooleanExtra("editGuideOpacity",false)) openPlaybackGuide(editOpacity=true)
            }
        }
        Column(Modifier.padding(40.dp)){
            Text(status,color=Color.White)
            Button(onClick={finish()}){Text("Volver a LiveTV")}
        }
    }

    @Composable private fun Browser() {
        var message by remember { mutableStateOf("Cargando…") }
        val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri:Uri? ->
            if(uri!=null) {
                try { contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) }catch(_:RuntimeException){}
                val title=runCatching {
                    contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                        if(it.moveToFirst())it.getString(0) else null
                    }
                }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: section
                entries=listOf(Entry("",section,Station("",title),uri.toString()))
                play(0)
            }
        }
        LaunchedEffect(section) {
            if(!local && entries.isEmpty()) {
                try {
                    entries=repository.entries(if(section=="TV") SourceKind.TV else SourceKind.RADIO)
                    message="Añade o activa una lista en Ajustes › Fuentes"
                } catch(e:android.database.SQLException) {
                    message="No se pudieron leer las listas"
                }
            }
        }
        val focus=remember { FocusRequester() }
        Column(Modifier.fillMaxSize().padding(40.dp,28.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Text(if(local) section else if(section=="TV") "Televisión IPTV" else "Radio IPTV",
                style=MaterialTheme.typography.headlineMedium,color=Color.White)
            if(local) {
                Button(onClick={
                    try { pick.launch(arrayOf("video/*")) }
                    catch(e:android.content.ActivityNotFoundException){message="Este televisor no tiene selector de archivos"}
                },modifier=Modifier.focusRequester(focus)) { Text("Abrir vídeo") }
                if(message!="Cargando…") Text(message,color=Color.White)
                LaunchedEffect(Unit){focus.requestFocus()}
            } else if(entries.isEmpty()) Text(message,color=Color.White)
            else {
                val list=rememberLazyListState(selected)
                LazyColumn(state=list,contentPadding=PaddingValues(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(entries) { index,item ->
                        Button(onClick={play(index)},modifier=Modifier.fillMaxWidth()
                            .then(if(index==selected) Modifier.focusRequester(focus) else Modifier)) {
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                                ChannelBadge(badges,LogoKey(if(section=="TV")Medium.IPTV else Medium.RADIO_IPTV,item.source,item.channel.id),item.channel)
                                Text(item.name,Modifier.weight(1f),maxLines=1)
                                Text(item.group,maxLines=1,modifier=Modifier.widthIn(max=200.dp))
                            }
                        }
                        if(index==selected) LaunchedEffect(index){focus.requestFocus()}
                    }
                }
            }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Composable private fun PlayerScreen(item:Entry) {
        key(item) {
            val context=this@StreamActivity
            val player=remember { ExoPlayer.Builder(context).build() }
            var status by remember { mutableStateOf("Conectando…") }
            var visible by remember { mutableStateOf(true) }
            var program by remember { mutableStateOf("") }
            var artwork by remember { mutableStateOf<Bitmap?>(null) }
            var error by remember { mutableStateOf(false) }
            val focus=remember { FocusRequester() }
            DisposableEffect(player) {
                engine=player
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                player.addListener(object: Player.Listener {
                    override fun onPlaybackStateChanged(state:Int) {
                        if(state==Player.STATE_READY && section=="TV" && !intent.hasExtra("cinemaReplay"))
                            TvHistory.tunedIptv(context,item.source,item.channel.id)
                        if(state==Player.STATE_ENDED && local)saveLocal(player)
                        status=when(state) {
                            Player.STATE_READY -> ""
                            Player.STATE_BUFFERING -> "Cargando…"
                            Player.STATE_ENDED -> "Finalizado"
                            else -> status
                        }
                    }
                    override fun onPlayerError(e:PlaybackException) {
                        error=true
                        status="No se pudo reproducir · OK para reintentar"
                    }
                })
                player.setAudioAttributes(AudioAttributes.DEFAULT,true)
                player.setMediaItem(MediaItem.fromUri(item.uri),position)
                player.playWhenReady=autoPlay
                player.prepare()
                onDispose {
                    if(engine===player) {
                        saveLocal(player)
                        player.release()
                        engine=null
                    }
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            LaunchedEffect(item) {
                if(section=="TV") while(isActive) {
                    try {
                        val show=repository.current(item,System.currentTimeMillis())
                        program=show.title
                        artwork=badges.programme(LogoKey(Medium.IPTV,item.source,item.channel.id),item.channel,show)
                    } catch(e:android.database.SQLException) {
                        artwork=null
                    }
                    delay(60000)
                }
            }
            var origin by remember { mutableStateOf(IntOffset.Zero) }
            val bounds=previewBounds
            val videoModifier=if(bounds==null)Modifier.fillMaxSize() else with(LocalDensity.current){
                Modifier.offset { IntOffset(bounds.left-origin.x,bounds.top-origin.y) }
                    .requiredSize(bounds.width().toDp(),bounds.height().toDp())
            }
            Box(Modifier.fillMaxSize().onGloballyPositioned {
                val point=it.positionInWindow()
                origin=IntOffset(point.x.roundToInt(),point.y.roundToInt())
            }) {
                AndroidView(factory={ ctx ->
                    PlayerView(ctx).apply {
                        this.player=player
                        setShowSubtitleButton(true)
                        setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visible=it==View.VISIBLE })
                        controllerShowTimeoutMs=4000
                        requestFocus()
                    }
                },modifier=videoModifier.focusRequester(focus).onPreviewKeyEvent { event ->
                    val key=event.nativeKeyEvent
                    when(key.keyCode) {
                        KeyEvent.KEYCODE_BACK -> {
                            if(key.action==KeyEvent.ACTION_UP) closePlayer()
                            true
                        }
                        KeyEvent.KEYCODE_CHANNEL_UP,KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                            if(key.action==KeyEvent.ACTION_DOWN && section!="TV" && entries.size>1) {
                                val step=if(key.keyCode==KeyEvent.KEYCODE_CHANNEL_UP) 1 else -1
                                play((selected+entries.size+step)%entries.size)
                            }
                            true
                        }
                        KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_DPAD_CENTER -> {
                            if(error && key.action==KeyEvent.ACTION_DOWN) {
                                error=false
                                player.prepare()
                                player.play()
                                true
                            } else false
                        }
                        else -> false
                    }
                },onReset=null,onRelease={it.player=null},update={ it.useController=bounds==null })
                if(bounds==null && (visible || status.isNotEmpty() || section=="Música")) {
                    Row(Modifier.fillMaxWidth().align(Alignment.TopStart).background(Color(0xE6101418)),
                        verticalAlignment=Alignment.CenterVertically) {
                        artwork?.let { Image(it.asImageBitmap(),null,Modifier.size(110.dp,64.dp)) }
                        AndroidView(factory={NowBar(it)},modifier=Modifier.weight(1f),
                            update={it.text=listOf(item.name,program,status).filter(String::isNotBlank).joinToString("   ·   ")})
                    }
                }
            }
        }
    }
}
