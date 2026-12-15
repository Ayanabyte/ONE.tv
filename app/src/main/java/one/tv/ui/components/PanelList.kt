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
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.painterResource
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
        key(panel.revision,active){
            val list=rememberLazyListState(panel.focus)
            val focus=remember { FocusRequester() }
            var restored by remember { mutableStateOf(false) }
            LazyColumn(Modifier.fillMaxWidth().weight(1f),state=list,
                verticalArrangement=Arrangement.spacedBy(5.dp),contentPadding=PaddingValues(10.dp,10.dp,10.dp,22.dp)){
                itemsIndexed(panel.options){ i,o->
                    val mod=Modifier.fillMaxWidth().heightIn(min=45.dp)
                        .then(if(i==panel.focus)Modifier.focusRequester(focus) else Modifier)
                        .focusProperties { canFocus=active }
                        .onFocusChanged { if(it.isFocused)onFocus(i) }
                        .onPreviewKeyEvent {
                            if(it.type!=KeyEventType.KeyDown) false
                            else when(it.key){
                                Key.DirectionLeft -> if(onLeft!=null){ onLeft();true } else false
                                Key.DirectionRight -> {
                                    (o.right ?: o.action?.takeIf { o.submenu })?.invoke()
                                    true
                                }
                                else -> false
                            }
                        }
                    Target(mod,{ o.action?.invoke() }){ ink,focused->
                        Row(Modifier.fillMaxWidth().padding(15.dp,9.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            if(o.icon!=0)Image(painterResource(o.icon),null,Modifier.size(28.dp))
                            Box(Modifier.weight(1f)){Label(o.title,16,ink,true,2)}
                            if(o.detail.isNotBlank())Box(Modifier.widthIn(max=260.dp)){
                                Label(o.detail,14,if(focused)Color.DarkGray else Muted,false,2)
                            }
                            o.checked?.let { checked->
                                Box(Modifier.size(36.dp,20.dp).background(if(checked)Color(0xff338264) else Color.Gray,CircleShape).padding(3.dp),
                                    contentAlignment=if(checked) Alignment.CenterEnd else Alignment.CenterStart){
                                    Box(Modifier.size(14.dp).background(Color.White,CircleShape))
                                }
                            }
                            if(o.submenu||o.right!=null)Label("›",20,ink)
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
