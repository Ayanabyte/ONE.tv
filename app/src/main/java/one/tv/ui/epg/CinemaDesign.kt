package one.tv

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import java.time.*
import java.time.format.DateTimeFormatter

internal object CinemaDesign {
    const val width=1920
    const val height=1080
    const val margin=48
    const val top=40
    const val poster=229
    const val posterH=344
    const val info=317
    const val ratingX=1260
    const val detailH=344
    const val detailW=ratingX-info-28
    const val videoH=264
    const val videoW=videoH*16f/9
    const val videoX=width-margin-videoW
    const val labels=320
    const val labelH=64
    const val ageCardW=188
    const val descriptorCardW=187
    const val cardGap=8
    const val grid=labels+labelH+18
    const val header=44
    const val gridStart=header+2
    const val segments=3
    const val rows=6
    const val rowH=89
    const val spacing=10
    const val channel=140
    const val axis=200
    const val track=width-margin-axis
    const val gap=6
    const val thumbAt=400
    const val textAt=70
    const val interval=1800000L
    const val window=5*interval
    const val history=7*86400000L
    const val clockStep=30000L
    const val line=2
    const val radius=11
    const val title=58
    const val meta=22
    const val synopsis=20
    const val progress=360
    const val progressH=6
    val font=FontFamily(Font(R.font.inter_400),Font(R.font.inter_700,FontWeight.Bold))
    val muted=Color(0xFF9AA0A8)
    val amber=Color(0xFFFFC24D)
    val cyan=Color(0xFF4FC3F7)
    val pink=Color(0xFFFF4FA3)
    val red=Color(0xFFE5212B)
    val label=Color(0xFF8E949D)
    val description=Color(0xFFB6BBC4)
    val chip=Color(0xFF17181B)
    val number=Color(0xFF7D838C)
    val station=Color(0xFF0C0C0C)
    val progressTrack=Color(0xFF2A2C31)
    val card=Color(0xFF0D0D0D)
    val cardBorder=Color(0xFF9A9A9A)
    val normal=Color(0xFF181818)
    val past=Color(0xFF090909)
    val selected=Color(0xFFD8E45A)
    val selectedPast=Color(0xFFAAB544)
    val ink=Color(0xFF15160A)
    val inkTime=Color(0xFF3E4218)
    val faded=Color(0xFF5C6068)
    val fadedTime=Color(0xFF494D55)
    val navy=Color(0xFF111827)
    val outline=Color(0xFFBFC3CA)
    fun x(t:Long,start:Long)=((t-start).toDouble()*track/window).toFloat()
    fun span(p:GridProgramme,start:Long):Pair<Float,Float>? {
        val l=x(maxOf(start,p.start),start)
        val r=x(minOf(start+window,p.end),start)-gap
        return if(r>l)l to r else null
    }
    fun duration(minutes:Long):String=when {
        minutes<60 -> "$minutes min"
        minutes%60==0L -> "${minutes/60} h"
        else -> "${minutes/60} h ${minutes%60} min"
    }
    private val format=DateTimeFormatter.ofPattern("HH:mm")
    fun time(t:Long)=format.format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))
}
internal val Int.px get()=(this/2f).dp
internal val Float.px get()=(this/2f).dp
internal val Int.typeSize get()=(this/2f).sp
