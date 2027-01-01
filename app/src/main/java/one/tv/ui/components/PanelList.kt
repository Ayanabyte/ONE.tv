package one.tv.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import android.graphics.Bitmap
import one.tv.data.cache.ImageStore
import androidx.compose.ui.input.key.*
import androidx.compose.ui.viewinterop.AndroidView
import android.widget.ImageView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import one.tv.ui.theme.*

@Composable internal fun PanelList(panel:Panel,modifier:Modifier=Modifier,active:Boolean=true,
    onFocus:(Int)->Unit={},onLeft:(()->Unit)?=null){
    Column(modifier){
        Label(panel.title,24,Paper,true)
        Spacer(Modifier.height(10.dp))
        if(panel.busy) Label("Cargando…",16,Highlight.current)
        if(panel.message.isNotEmpty()) Label(panel.message,15,Muted,false,3)
        panel.previewUrl?.let { url ->
            Spacer(Modifier.height(8.dp))
            AssetPreviewPair(url,Modifier.fillMaxWidth(),134.dp,labels=true)
            Spacer(Modifier.height(8.dp))
        }
        key(panel.revision,active){
            val list=rememberLazyListState(panel.focus)
            val focus=remember { FocusRequester() }
            var restored by remember { mutableStateOf(false) }
            LazyColumn(Modifier.fillMaxWidth().weight(1f),state=list,
                verticalArrangement=Arrangement.spacedBy(5.dp),contentPadding=PaddingValues(10.dp,10.dp,10.dp,22.dp)){
                itemsIndexed(panel.options){ i,o->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                    val moving=o.cancelMove!=null
                    val mod=Modifier.weight(1f).heightIn(min=45.dp)
                        .then(if(i==panel.focus)Modifier.focusRequester(focus) else Modifier)
                        .focusProperties { canFocus=active }
                        .onFocusChanged { if(it.isFocused)onFocus(i) }
                        .onPreviewKeyEvent {
                            if(it.type!=KeyEventType.KeyDown) false
                            else if(moving)when(it.key){
                                Key.DirectionUp -> {o.moveDelta?.invoke(-1);true}
                                Key.DirectionDown -> {o.moveDelta?.invoke(1);true}
                                Key.DirectionLeft,Key.DirectionRight -> true
                                else -> false
                            }
                            else when(it.key){
                                Key.DirectionLeft -> if(onLeft!=null){ onLeft();true } else false
                                Key.DirectionRight -> {
                                    if(o.rightLabel!=null)false
                                    else {
                                        (o.right ?: o.action?.takeIf { o.submenu })?.invoke()
                                        true
                                    }
                                }
                                else -> false
                            }
                        }
                    Target(mod,{ o.action?.invoke() }){ normalInk,focused->
                        val ink=if(moving)Color.Black else normalInk
                        Row(Modifier.fillMaxWidth().then(if(moving)Modifier.background(Color(0xFFD8E45A)) else Modifier).padding(15.dp,9.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            if(o.icon!=0){
                                // ImageView supports adaptive icons as well as bitmap and vector drawables.
                                val wide=panel.title=="Icono del launcher"
                                AndroidView(factory={ context ->
                                    ImageView(context).apply {
                                        scaleType=ImageView.ScaleType.FIT_CENTER
                                        importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                    }
                                },modifier=if(wide)Modifier.size(96.dp,54.dp) else Modifier.size(28.dp),
                                    update={ view ->
                                        try { view.setImageResource(o.icon) }
                                        catch(_:RuntimeException){view.setImageDrawable(null)}
                                    })
                            }
                            Box(Modifier.weight(1f)){Label(o.title,16,ink,true,2)}
                            if(o.detail.isNotBlank())Box(Modifier.widthIn(max=260.dp)){
                                Label(o.detail,14,if(focused || moving)Color.DarkGray else Muted,false,2)
                            }
                            o.previewUrl?.let { AssetPreviewPair(it,Modifier.width(176.dp),52.dp) }
                            o.checked?.let { checked->
                                Box(Modifier.size(36.dp,20.dp).background(if(checked)Color(0xff338264) else Color.Gray,CircleShape).padding(3.dp),
                                    contentAlignment=if(checked) Alignment.CenterEnd else Alignment.CenterStart){
                                    Box(Modifier.size(14.dp).background(Color.White,CircleShape))
                                }
                            }
                            if(o.submenu||(o.right!=null && o.rightLabel==null))Label("›",20,ink)
                        }
                    }
                    o.rightLabel?.let { label ->
                        Target(Modifier.width(140.dp).heightIn(min=45.dp)
                            .focusProperties { canFocus=active }
                            .onFocusChanged { if(it.isFocused)onFocus(i) },
                            { o.right?.invoke() }){ ink,_ ->
                            Label(label,15,ink,true,2)
                        }
                    }
                    }
                    if(active && i==panel.focus && !restored) LaunchedEffect(Unit){
                        focus.requestFocus()
                        restored=true
                    }
                }
            }
        }
    }
}

@Composable internal fun Sheet(title:String,close:()->Unit,content:@Composable ColumnScope.()->Unit){
    Dialog(onDismissRequest=close){
        Column(Modifier.widthIn(max=570.dp).background(Surface,RoundedCornerShape(16.dp))
            .border(1.dp,Color.DarkGray,RoundedCornerShape(16.dp)).padding(22.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(title.isNotBlank())Label(title,21,Paper,true)
            content()
        }
    }
}

@Composable private fun AssetPreviewPair(url:String,modifier:Modifier,height:Dp,labels:Boolean=false){
    val app=LocalContext.current.applicationContext
    val image by produceState<Pair<Boolean,Bitmap?>>(false to null,url){
        value=false to null
        value=true to ImageStore.load(app,listOf(url),true,includeDeletedAssets=true)
    }
    val (loaded,bitmap)=image
    Row(modifier,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        listOf("Fondo negro" to Color.Black,"Fondo blanco" to Color.White).forEach { (label,background) ->
            Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally){
                if(labels){
                    Label(label,14,Muted,true)
                    Spacer(Modifier.height(4.dp))
                }
                Box(Modifier.fillMaxWidth().height(height)
                    .background(background,RoundedCornerShape(6.dp))
                    .border(1.dp,Color(0xFF68686C),RoundedCornerShape(6.dp)).padding(6.dp),
                    contentAlignment=Alignment.Center){
                    if(bitmap!=null){
                        Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                    }else if(labels){
                        Label(if(loaded)"Imagen no disponible" else "Cargando…",13,
                            if(background==Color.Black)Paper else Color.DarkGray)
                    }
                }
            }
        }
    }
}
