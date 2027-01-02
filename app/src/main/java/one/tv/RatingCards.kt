package one.tv

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil.ImageLoader
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import one.tv.ui.theme.*

private val colors=mapOf(
    "violencia" to 0xFFF05555,"sexo" to 0xFFF26AA7,"lenguaje" to 0xFFF7C451,
    "drogas" to 0xFF8AD64B,"miedo" to 0xFFAA83F2,"apuestas" to 0xFFF89A43,
    "compras" to 0xFF36C6BF,"desnudez" to 0xFFE89173,"tabaco" to 0xFFB3C4CC,
    "alcohol" to 0xFFE9A43B,"conductas-imitables" to 0xFF64D6D1,"discriminacion" to 0xFF61A5FA,
    "edad-0" to 0xFF35D45A,"edad-tp" to 0xFF35D45A,"edad-infantil" to 0xFFEC5EC6,
    "edad-7" to 0xFF22CBEA,"edad-12" to 0xFFF5D331,"edad-16" to 0xFFFF8A32,
    "edad-18" to 0xFFFF4148,"edad-x" to 0xFFD95AE8
)
private object IconLoader {
    private var shared:ImageLoader?=null
    @Synchronized fun get(c:android.content.Context)=shared ?: ImageLoader.Builder(c.applicationContext)
        .components { add(SvgDecoder.Factory()) }.build().also { shared=it }
}
@Composable internal fun RatingCard(item:Advisory,full:Boolean){
    val c=LocalContext.current
    val color=Color(colors[item.icon] ?: 0xFFFFFFFF)
    val age=item.icon.startsWith("edad-")
    val level=Ratings.level(item.severity)+(if(item.conflict)" *" else "")
    val image by key(item.icon){
        produceState<Bitmap?>(null){
            val req=ImageRequest.Builder(c).data("file:///android_asset/ratings/"+item.icon+".svg")
                .size(128,128).allowHardware(false).build()
            value=IconLoader.get(c).execute(req).drawable?.toBitmap()
        }
    }
    val shape=RoundedCornerShape(if(full)7.dp else 3.dp)
    val title=item.label
    Column(Modifier.width(if(full)96.dp else if(age)22.dp else 28.dp)
        .clearAndSetSemantics { contentDescription=if(age)title else "$title, $level" }
        .clip(shape).then(if(age)Modifier else Modifier.background(Color(0xFF10151B)).then(if(full)Modifier.border(1.dp,color,shape) else Modifier)),
        horizontalAlignment=Alignment.CenterHorizontally){
        Box(Modifier.size(if(full)46.dp else 18.dp),contentAlignment=Alignment.Center){
            val b=image
            if(b!=null)Image(b.asImageBitmap(),null,Modifier.fillMaxSize())
            else Label(if(age)item.icon.removePrefix("edad-").uppercase() else title.take(2),10,color,true)
        }
        if(!age){
            Row(Modifier.fillMaxWidth().padding(horizontal=if(full)9.dp else 1.dp),horizontalArrangement=Arrangement.spacedBy(2.dp)){
                for(i in 1..3)Box(Modifier.weight(1f).height(if(full)4.dp else 3.dp)
                    .background(if(item.severity==null)Color.Transparent else if(i<=item.severity)color else Color.DarkGray,RoundedCornerShape(2.dp)))
            }
            if(full)Label(level,11,color,true)
        }else if(full)Spacer(Modifier.height(4.dp))
        if(full)Box(Modifier.fillMaxWidth().height(30.dp).then(if(age)Modifier else Modifier.background(color)),contentAlignment=Alignment.Center){
            Label(title,10,if(age)color else Color.Black,true,2)
        }
    }
}
