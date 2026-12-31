package one.tv

import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.*
import android.graphics.Bitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import one.tv.data.logos.*
import one.tv.CinemaDesign as D
import kotlin.math.roundToInt

@Composable internal fun CinemaLogo(logos:ChannelLogos,b:Broadcast,revision:Int){
    if(androidx.compose.ui.platform.LocalInspectionMode.current)return
    when(b){
        is Broadcast.Terrestrial->ChannelBadge(logos,b.channel,true,revision)
        is Broadcast.Internet->ChannelBadge(logos,LogoKey(Medium.IPTV,b.entry.source,b.entry.channel.id),b.entry.channel,true,revision)
    }
}

internal fun safeTextArea(left:Float,right:Float,cut:Float,needed:Float):Pair<Float,Float>{
    if(cut<left-4 || cut>right+4)return left to right
    val before=cut-6-left
    val after=right-cut-6
    return when{
        before>=needed -> left to cut-6
        after>=needed || after>before -> cut+6 to right
        else -> left to cut-6
    }
}

@Composable internal fun CinemaTimeline(s:CinemaState,logos:ChannelLogos,repo:CatalogRepository,management:CinemaManagementUi=CinemaManagementUi()){
    val nowX=D.x(s.now,s.start)
    val context=LocalContext.current
    val landscape=cinemaGridLandscape(one.tv.system.preferences.OnePreferences.sources(context).getString("epg_artwork","poster"))
    val bold=remember { context.resources.getFont(R.font.inter_700) }
    val normal=remember { context.resources.getFont(R.font.inter_400) }
    val height=D.gridStart+D.rows*D.rowH+(D.rows-1)*D.spacing
    Box(Modifier.width((D.width-2*D.margin).px).height(height.px)){
        Box(Modifier.offset(x=(D.axis-D.margin).px).width(D.track.px).height(D.header.px)){
            for(i in 0..5){
                val x=D.x(s.start+i*D.interval,s.start)
                val labelX=(x-38).coerceIn(0f,D.track-76f)
                if(nowX !in 0f..D.track.toFloat() || kotlin.math.abs(labelX+38-nowX.coerceIn(41f,D.track-41f))>82)
                    CinemaText(D.time(s.start+i*D.interval),21,D.muted,Modifier.offset(labelX.px,4.px).width(76.px),center=true)
                Box(Modifier.offset((x-1).coerceIn(0f,D.track-2f).px,34.px).size(2.px,9.px).background(D.muted))
            }
        }
        LazyColumn(Modifier.offset(y=D.gridStart.px).height((height-D.gridStart).px).fillMaxWidth(),
            verticalArrangement=Arrangement.spacedBy(D.spacing.px),userScrollEnabled=false){
            itemsIndexed(s.visible,key={_,g->g.key}){i,g->
                val active=i+s.first==s.focus
                val list=s.rows[g.key]
                Row(Modifier.height(D.rowH.px).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Row(Modifier.size(D.channel.px,D.rowH.px).background(D.station,RoundedCornerShape(D.radius.px))
                        .then(if(management.editing && active)Modifier.border(2.px,D.selected,RoundedCornerShape(D.radius.px)) else Modifier)
                        .padding(horizontal=6.px),
                        verticalAlignment=Alignment.CenterVertically){
                        val number=(g.preferred as? Broadcast.Terrestrial)?.channel?.number.orEmpty()
                        CinemaText(number.ifBlank { (i+s.first+1).toString() },22,D.number,Modifier.width(44.px),center=true)
                        Box(Modifier.weight(1f).height(62.px),contentAlignment=Alignment.Center){
                            CinemaLogo(logos,g.preferred,s.revision)
                        }
                        management.marks[g.key]?.let { mark->CinemaText(mark,20,D.selected,bold=true) }
                    }
                    Spacer(Modifier.width((D.axis-D.margin-D.channel).px))
                    Box(Modifier.width(D.track.px).fillMaxHeight().clipToBounds()){
                        val programmes=list.orEmpty().filter { it.start<s.start+D.window && it.end>s.start }
                        val focused=if(active)s.selected else null
                        for(p in programmes)key(g.key,p.start,p.end){
                            val span=D.span(p,s.start)
                            if(span!=null){
                                val image=if(span.second-span.first>=D.thumbAt)CinemaThumbnail(p,g,s.revision,repo,landscape) else null
                                CinemaBlock(p,span.first,span.second,nowX.coerceIn(span.first-8,span.second+8),
                                    p==focused,s.now>=p.end,bold,normal,bitmap=image,landscape=landscape)
                            }
                        }
                        if(programmes.isEmpty() || (active && focused==null)){
                            val a=if(programmes.isEmpty())s.start else programmes.filter { it.end<=s.cursor }.maxOfOrNull { it.end } ?: s.start
                            val b=if(programmes.isEmpty())s.start+D.window else programmes.filter { it.start>s.cursor }.minOfOrNull { it.start } ?: s.start+D.window
                            if(b>a){
                                val empty=GridProgramme(a,b,when {s.error->"Error de lectura"; list==null->"Cargando…";else->"Sin programación disponible"},"","","","","","","")
                                D.span(empty,s.start)?.let { CinemaBlock(empty,it.first,it.second,nowX,active && focused==null,b<=s.now,bold,normal,true) }
                            }
                        }
                    }
                }
            }
        }
        if(nowX>=0 && nowX<D.track){
            val offset=D.axis-D.margin
            Canvas(Modifier.fillMaxSize()){
                val x=(offset+nowX).px.toPx().roundToInt().toFloat()
                drawRect(D.pink,Offset(x,28.px.toPx()),Size(D.line.px.toPx(),size.height-28.px.toPx()))
            }
            Box(Modifier.offset((offset+(nowX-41).coerceIn(0f,D.track-82f)).px,0.dp)
                .size(82.px,34.px).background(D.pink,RoundedCornerShape(17.px)),contentAlignment=Alignment.Center){
                CinemaText(D.time(s.now),21,Color.Black,bold=true)
            }
        }
    }
}

internal fun cinemaMarqueeDistance(selected:Boolean,titleWidth:Float,available:Float,gap:Float):Float =
    if(selected && available>0f && titleWidth>available)titleWidth+gap else 0f

@Composable internal fun CinemaBlock(p:GridProgramme,l:Float,r:Float,nowX:Float,selected:Boolean,ended:Boolean,
    bold:Typeface,normal:Typeface,empty:Boolean=false,bitmap:Bitmap?=null,landscape:Boolean=true){
    val width=r-l
    val thumb=if(empty)0f else cinemaThumbnailWidth(width,bitmap?.width ?: 0,bitmap?.height ?: 0,landscape)
    val titlePaint=remember(bold){TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{typeface=bold}}
    val timePaint=remember(normal){TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{typeface=normal}}
    val clock=remember(p.start,p.end){D.time(p.start)+"–"+D.time(p.end)}
    val title=p.title.replace('\n',' ').replace('\r',' ')
    val scale=with(LocalDensity.current){1.px.toPx()}
    val titleWidth=remember(title,bold,scale){
        TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface=bold;textSize=22*scale }.measureText(title)
    }
    val clockWidth=remember(clock,normal,scale){
        TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface=normal;textSize=16*scale }.measureText(clock)
    }
    val needed=titleWidth+12*scale+clockWidth
    val (a,b)=safeTextArea(thumb+12,width-9,nowX-l,needed/scale)
    val available=(b-a)*scale
    val distance=cinemaMarqueeDistance(selected && !empty && width>=D.textAt,titleWidth,available,36*scale)
    val scroll=remember(title,selected,distance){Animatable(0f)}
    val preview=LocalInspectionMode.current
    LaunchedEffect(scroll,preview){
        if(!preview && distance>0f){
            while(true){
                delay(1100L)
                scroll.animateTo(distance,tween(durationMillis=(distance/(45*scale)*1000).toInt().coerceAtLeast(600),easing=LinearEasing))
                scroll.snapTo(0f)
            }
        }
    }
    Box(Modifier.layout { measurable,constraints->
        val left=l.px.roundToPx()
        val w=(r.px.roundToPx()-left).coerceAtLeast(1)
        val child=measurable.measure(Constraints.fixed(w,constraints.maxHeight))
        layout(constraints.maxWidth,constraints.maxHeight){child.place(left,0)}
    }.clip(RoundedCornerShape(D.radius.px)).drawBehind {
        val cut=(nowX.px.roundToPx()-l.px.roundToPx()).toFloat().coerceIn(0f,size.width)
        drawRect(if(selected)D.selected else D.normal)
        if(cut>0)drawRect(if(selected)D.selectedPast else D.past,size=Size(cut,size.height))
    }){
        if(bitmap!=null && thumb>0f)Box(Modifier.width(thumb.px).fillMaxHeight()){
            Image(bitmap.asImageBitmap(),"Miniatura: "+p.title,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
            if(ended)Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.65f)))
        }
        if(width>=D.textAt)Canvas(Modifier.fillMaxSize()){
            val tp=titlePaint.apply {
                textSize=22*scale
                color=(if(selected)D.ink else if(ended)D.faded else Color.White).toArgb()
            }
            val sp=timePaint.apply {
                textSize=16*scale
                color=(if(selected)D.inkTime else if(ended)D.fadedTime else D.muted).toArgb()
            }
            if(available>0){
                val baseline=size.height/2-(tp.ascent()+tp.descent())/2
                clipRect(a*scale,0f,b*scale,size.height){
                    if(distance>0f){
                        val x=a*scale-scroll.value
                        drawContext.canvas.nativeCanvas.drawText(title,x,baseline,tp)
                        drawContext.canvas.nativeCanvas.drawText(title,x+distance,baseline,tp)
                    }else{
                        val display=TextUtils.ellipsize(title,tp,available,TextUtils.TruncateAt.END).toString()
                        drawContext.canvas.nativeCanvas.drawText(display,a*scale,baseline,tp)
                        if(needed<=available)drawContext.canvas.nativeCanvas.drawText(clock,a*scale+titleWidth+12*scale,baseline,sp)
                    }
                }
            }
        }
    }
}
