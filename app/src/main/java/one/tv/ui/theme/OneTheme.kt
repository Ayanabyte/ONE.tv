package one.tv.ui.theme

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import one.tv.system.preferences.OnePreferences

internal val Paper=Color(0xFFF6F6F7)
internal val Muted=Color(0xFFB6B7BD)
internal val Surface=Color(0xFF171719)
internal val Accent=Color(0xFF8EDAFF)
internal val Margin=36.dp
internal const val Motion=120
internal val Highlight=staticCompositionLocalOf { Accent }

@Composable internal fun OneTheme(content:@Composable ()->Unit){
    val context=LocalContext.current
    val prefs=OnePreferences.home(context)
    val scale=prefs.getString("scale","100 %")?.substringBefore("%")?.trim()?.toFloatOrNull() ?: 100f
    val metrics=context.resources.displayMetrics
    val density=minOf(metrics.widthPixels/960f,metrics.heightPixels/540f)
    val accent=when(prefs.getString("accent","Celeste")){"Blanco"->Paper;"Amarillo"->Color(0xFFFFCF00);else->Accent}
    CompositionLocalProvider(LocalDensity provides Density(density,scale.coerceIn(80f,120f)/100f),
        Highlight provides accent){ MaterialTheme { content() } }
}

    @Composable internal fun Label(s:String,size:Int,color:Color=Paper,bold:Boolean=false,lines:Int=1){
        Text(s,color=color,fontSize=size.sp,lineHeight=(size*1.22f).sp,
            fontWeight=if(bold) FontWeight.SemiBold else FontWeight.Normal,
            maxLines=lines,overflow=TextOverflow.Ellipsis)
    }

    @Composable internal fun Target(mod:Modifier,action:()->Unit,flat:Boolean=false,content:@Composable (Color,Boolean)->Unit){
        var focused by remember { mutableStateOf(false) }
        val zoom by animateFloatAsState(if(focused && !flat) 1.035f else 1f,tween(Motion),label="focus")
        val shape=RoundedCornerShape(if(flat) 7.dp else 12.dp)
        Box(mod.onFocusChanged { focused=it.isFocused }.scale(zoom).clip(shape)
            .background(if(focused) Paper else if(flat) Color.Transparent else Surface)
            .clickable(role=Role.Button,onClick=action),contentAlignment=Alignment.Center){
            content(if(focused) Color.Black else Paper,focused)
        }
    }

