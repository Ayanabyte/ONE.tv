package one.tv.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
        val fieldFocus=remember { List(form.labels.size){ FocusRequester() } }
        val cancel=remember { FocusRequester() }
        val accept=remember { FocusRequester() }
        val keyboard=LocalSoftwareKeyboardController.current
        fun moveTo(target:FocusRequester,hideKeyboard:Boolean=false):Boolean {
            if(hideKeyboard)keyboard?.hide()
            target.requestFocus()
            return true
        }
        fun cancelForm(){ keyboard?.hide(); close() }
        fun submitForm(){
            keyboard?.hide()
            val result=form.submit(fields.map { it.value })
            if(result==null)close() else error=result
        }
        Column(Modifier.fillMaxWidth()){
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(7.dp)){
                form.labels.forEachIndexed { i,label ->
                    val secret=i in form.masked
                    var focused by remember { mutableStateOf(false) }
                    Label(label,14,Muted)
                    BasicTextField(fields[i].value,{fields[i].value=it},
                        Modifier.fillMaxWidth().focusRequester(fieldFocus[i])
                            .focusProperties {
                                up=fieldFocus.getOrNull(i-1) ?: FocusRequester.Cancel
                                down=fieldFocus.getOrNull(i+1) ?: accept
                            }
                            .onPreviewKeyEvent { event ->
                                if(event.type!=KeyEventType.KeyDown)false else when(event.key){
                                    Key.DirectionDown -> moveTo(fieldFocus.getOrNull(i+1) ?: accept,i==fields.lastIndex)
                                    Key.DirectionUp -> fieldFocus.getOrNull(i-1)?.let { moveTo(it) } ?: true
                                    else -> false
                                }
                            }
                            .onFocusChanged { focused=it.isFocused }.border(1.dp,if(focused)Paper else Color.Gray).padding(10.dp),
                        singleLine=true,textStyle=TextStyle(color=Paper,fontSize=16.sp),
                        keyboardOptions=KeyboardOptions(
                            keyboardType=if(secret) KeyboardType.Password else KeyboardType.Text,
                            imeAction=if(i==fields.lastIndex) ImeAction.Done else ImeAction.Next),
                        keyboardActions=KeyboardActions(
                            onNext={ moveTo(fieldFocus.getOrNull(i+1) ?: accept,i==fields.lastIndex) },
                            onDone={ moveTo(accept,true) }),
                        visualTransformation=if(secret) PasswordVisualTransformation() else VisualTransformation.None,
                        cursorBrush=SolidColor(Paper))
                }
                if(error.isNotBlank())Label(error,14,Color(0xFFFFAC99),false,3)
                Row(horizontalArrangement=Arrangement.spacedBy(14.dp)){
                    Target(Modifier.weight(1f).height(44.dp).focusRequester(cancel)
                        .focusProperties { right=accept; up=fieldFocus.lastOrNull() ?: FocusRequester.Cancel },::cancelForm){
                        ink,_->Label("Cancelar",16,ink)
                    }
                    Target(Modifier.weight(1f).height(44.dp).focusRequester(accept)
                        .focusProperties { left=cancel; up=fieldFocus.lastOrNull() ?: FocusRequester.Cancel },::submitForm){
                        ink,_->Label("Aceptar",16,ink,true)
                    }
                }
            }
        }
        LaunchedEffect(form){ (fieldFocus.firstOrNull() ?: accept).requestFocus() }
    }
}
