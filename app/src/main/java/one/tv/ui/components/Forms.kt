package one.tv.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import one.tv.ui.theme.*

internal class Form(val title:String,val labels:List<String>,val masked:Set<Int> = emptySet(),
    val initial:String="",val submit:(List<String>)->String?)

@Composable internal fun EditSheet(form:Form,close:()->Unit){
    Sheet(form.title,close){ EditFields(form,close) }
}

@Composable internal fun EditFields(form:Form,close:()->Unit){
    key(form){
        val fields=remember { form.labels.mapIndexed { i,_ -> mutableStateOf(if(i==0)form.initial else "") } }
        var error by remember { mutableStateOf("") }
        val first=remember { FocusRequester() }
        Column(Modifier.fillMaxWidth()){
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(7.dp)){
                form.labels.forEachIndexed { i,label ->
                    val secret=i in form.masked
                    var focused by remember { mutableStateOf(false) }
                    Label(label,14,Muted)
                    BasicTextField(fields[i].value,{fields[i].value=it},
                        Modifier.fillMaxWidth().then(if(i==0)Modifier.focusRequester(first) else Modifier)
                            .onFocusChanged { focused=it.isFocused }.border(1.dp,if(focused)Paper else Color.Gray).padding(10.dp),
                        singleLine=true,textStyle=TextStyle(color=Paper,fontSize=16.sp),
                        keyboardOptions=KeyboardOptions(keyboardType=if(secret) KeyboardType.Password else KeyboardType.Text),
                        visualTransformation=if(secret) PasswordVisualTransformation() else VisualTransformation.None,
                        cursorBrush=SolidColor(Paper))
                }
                if(error.isNotBlank())Label(error,14,Color(0xFFFFAC99),false,3)
                Row(horizontalArrangement=Arrangement.spacedBy(14.dp)){
                    Target(Modifier.weight(1f).height(44.dp),close){ ink,_->Label("Cancelar",16,ink) }
                    Target(Modifier.weight(1f).height(44.dp),{
                        val result=form.submit(fields.map { it.value })
                        if(result==null)close() else error=result
                    }){ ink,_->Label("Aceptar",16,ink,true) }
                }
            }
        }
        LaunchedEffect(form){ first.requestFocus() }
    }
}
