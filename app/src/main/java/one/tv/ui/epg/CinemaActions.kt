package one.tv

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.widget.Toast
import one.tv.CinemaDesign as D

private fun details(c:Context,p:GridProgramme,extra:String="")=AlertDialog.Builder(c)
    .setTitle(p.title)
    .setMessage(listOf(D.time(p.start)+" – "+D.time(p.end),p.genre,p.description,extra)
        .filter(String::isNotBlank).joinToString("\n\n"))
    .setNegativeButton("Cerrar",null)

internal fun cinemaDialog(context:Context,p:GridProgramme){ details(context,p).show() }

class CinemaReminder:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        val title=intent.getStringExtra("title") ?: return
        val message="Empieza ahora en "+intent.getStringExtra("station").orEmpty()
        Toast.makeText(context,"$message · $title",Toast.LENGTH_LONG).show()
        val manager=requireNotNull(context.getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel("cinema","Recordatorios de TV",NotificationManager.IMPORTANCE_HIGH))
        val notification=Notification.Builder(context,"cinema").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(message).setTimeoutAfter(600000L).build()
        try { manager.notify(intent.data.toString().hashCode(),notification) }catch(_:SecurityException){}
    }
}

internal fun archiveUrl(template:String,days:Int?,p:GridProgramme,now:Long):String?{
    if(p.end>now || p.end<=p.start || (days!=null && (days<=0 || now-p.start>days*86400000L)))return null
    if(!template.startsWith("https://") && !template.startsWith("http://"))return null
    var url=template
    for((token,value) in mapOf("utc" to p.start,"start" to p.start,"utcend" to p.end,"end" to p.end,
        "duration" to p.end-p.start,"timestamp" to now,"lutc" to now)){
        url=url.replace("\${$token}",(value/1000).toString()).replace("{$token}",(value/1000).toString())
    }
    return url.takeIf { it!=template && '{' !in it && '}' !in it }
}

internal suspend fun cinemaAction(context:Context,repo:CatalogRepository,g:ChannelGroup,p:GridProgramme,
    show:GridProgramme,dismiss:()->Unit){
    val now=System.currentTimeMillis()
    if(p.start>now){
        val alarm=requireNotNull(context.getSystemService(AlarmManager::class.java))
        val intent=Intent(context,CinemaReminder::class.java)
            .setData(Uri.Builder().scheme("onetv").authority("reminder").appendPath(g.key).appendPath(p.start.toString()).build())
            .putExtra("title",p.title).putExtra("station",g.name)
        val old=PendingIntent.getBroadcast(context,0,intent,PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        details(context,show).setPositiveButton(if(old==null)"Crear recordatorio" else "Quitar recordatorio"){_,_->
            if(old!=null){
                alarm.cancel(old)
                old.cancel()
                TvHistory.reminder(context,TvReminder(g.key,p.start,p.title,g.name),false)
            }else if(p.start>System.currentTimeMillis()){
                val pi=requireNotNull(PendingIntent.getBroadcast(context,0,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                try {
                    if(Build.VERSION.SDK_INT<31 || alarm.canScheduleExactAlarms())
                        alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,p.start,pi)
                    else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,p.start,pi)
                }catch(_:SecurityException){ alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,p.start,pi) }
                TvHistory.reminder(context,TvReminder(g.key,p.start,p.title,g.name),true)
            }
        }.show()
        return
    }
    val replay=try {
        repo.readGuide {
            g.broadcasts.filterIsInstance<Broadcast.Internet>().firstNotNullOfOrNull {
                val e=it.entry
                val row=rows("SELECT template,days FROM cinema_archive WHERE s=? AND id=?",e.source,e.channel.id)
                    .firstOrNull() ?: return@firstNotNullOfOrNull null
                archiveUrl(row[0],row[1].toIntOrNull(),p,now)?.let { url->e to url }
            }
        }
    }catch(_:android.database.SQLException){null}
    if(replay==null){
        details(context,show,"Repetición no disponible para esta emisión.").show()
        return
    }
    val (entry,url)=replay
    dismiss()
    context.startActivity(Intent(context,StreamActivity::class.java).putExtra("section","TV")
        .putExtra("liveSource",entry.source).putExtra("liveChannel",entry.channel.id).putExtra("cinemaReplay",url))
}
