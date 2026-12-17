package one.tv

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import one.tv.data.logos.*
import one.tv.domain.models.Station

@Composable internal fun ChannelBadge(logos:ChannelLogos,key:LogoKey,station:Station){
    androidx.compose.runtime.key(key,station){
        val bitmap by produceState<android.graphics.Bitmap?>(null){
            value=logos.load(key,station)
        }
        bitmap?.let {
            Image(it.asImageBitmap(),null,Modifier.padding(end=8.dp).size(48.dp,30.dp)
                .background(Color(0xff242428),RoundedCornerShape(4.dp)).padding(2.dp))
        }
    }
}

@Composable internal fun ChannelBadge(logos:ChannelLogos,c:Channels.Channel){
    val medium=if(c.service==Channels.Service.RADIO)Medium.RADIO_TDT else Medium.TDT
    ChannelBadge(logos,LogoKey(medium,c.input,c.id.toString()),Station("",c.name))
}
