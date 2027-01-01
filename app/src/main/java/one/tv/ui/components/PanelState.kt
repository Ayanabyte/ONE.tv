package one.tv.ui.components

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Option(val title:String,val detail:String="",val checked:Boolean?=null,
    val submenu:Boolean=false,val icon:Int=0,val right:(()->Unit)?=null,
    val previewUrl:String?=null,val rightLabel:String?=null,
    val moveDelta:((Int)->Unit)?=null,val cancelMove:(()->Unit)?=null,val action:(()->Unit)?=null)
data class Panel(val title:String="",val options:List<Option> = emptyList(),val focus:Int=0,
    val busy:Boolean=false,val message:String="",val revision:Long=0,val previewUrl:String?=null)

open class PanelState:ViewModel() {
    private val state=MutableStateFlow(Panel())
    val panel=state.asStateFlow()
    var cursor=0
    fun show(title:String,options:List<Option>,focus:Int=0,message:String="",busy:Boolean=false,previewUrl:String?=null) {
        cursor=focus.coerceIn(0,(options.size-1).coerceAtLeast(0))
        state.value=Panel(title,options.toList(),cursor,busy,message,state.value.revision+1,previewUrl)
    }
    fun reset(){ show("",emptyList()) }
}
