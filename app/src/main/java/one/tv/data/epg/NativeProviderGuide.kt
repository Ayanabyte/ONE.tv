package one.tv

import android.content.Context
import android.media.tv.TvContract
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Android's read-only programme provider can expose EIT for other channels without tuning. */
internal object NativeProviderGuide {
    private const val HOUR=3600000L
    private val lock=Mutex()
    private val checked=mutableMapOf<String,Long>()

    @Composable fun Watch(context:Context,channels:List<Channels.Channel>,focused:List<Channels.Channel> = emptyList()){
        val keys=channels.map { it.input to it.id }
        val priority=focused.map { it.input to it.id }
        LaunchedEffect(keys,priority){
            if(channels.isEmpty() && focused.isEmpty())return@LaunchedEffect
            // Debounce key repeats while keeping the first focused row at the front of the queue.
            delay(180)
            while(isActive){
                try { refresh(context.applicationContext,(focused+channels).distinctBy { it.input to it.id }) }
                catch(e:CancellationException){throw e}
                catch(e:RuntimeException){Log.w("OneEpgNative","Provider update failed",e)}
                delay(60000)
            }
        }
    }

    suspend fun refreshNow(context:Context)=withContext(Dispatchers.IO){
        refresh(context,Channels.load(context),force=true)
    }

    private suspend fun refresh(context:Context,channels:List<Channels.Channel>,force:Boolean=false)=withContext(Dispatchers.IO){
        val catalog=Catalog.open(context)
        if(!NativeGuideStore.wantsRead(catalog))return@withContext
        var imported=0
        var queried=0
        for(batch in channels.chunked(8)){
            ensureActive()
            lock.withLock {
                val now=System.currentTimeMillis()
                val stations=mutableListOf<NativeStation>()
                for(channel in batch){
                    ensureActive()
                    if(!channel.input.startsWith("com.tcl.tvinput/") || channel.service!=Channels.Service.TV)continue
                    val key="tdt/${channel.input}/${channel.id}"
                    if(!force && now-(checked[key] ?: 0L)<25000L)continue
                    checked[key]=now
                    queried++
                    val events=read(context,channel.id,now)
                    if(events.isNotEmpty())stations.add(NativeStation(key,channel.name,events))
                }
                ensureActive()
                imported+=NativeGuideStore.mergeProvider(catalog,stations,now)
            }
            yield()
        }
        if(queried>0)Log.i("OneEpgNative","Provider: "+queried+" channels consulted, "+imported+" new programmes (no tune)")
    }

    private fun read(context:Context,id:Long,now:Long):List<NativeProgramme>{
        return try{
            val columns=arrayOf(TvContract.Programs.COLUMN_CHANNEL_ID,TvContract.Programs.COLUMN_START_TIME_UTC_MILLIS,
                TvContract.Programs.COLUMN_END_TIME_UTC_MILLIS,TvContract.Programs.COLUMN_TITLE,
                TvContract.Programs.COLUMN_SHORT_DESCRIPTION,TvContract.Programs.COLUMN_LONG_DESCRIPTION)
            val uri=TvContract.buildProgramsUriForChannel(id,now,now+24*HOUR)
            context.contentResolver.query(uri,columns,null,null,null)?.use { cursor ->
                buildList {
                    while(cursor.moveToNext() && size<256){
                        val a=cursor.getLong(1);val b=cursor.getLong(2)
                        val title=cursor.getString(3).orEmpty().trim()
                        val description=listOf(cursor.getString(5),cursor.getString(4)).firstOrNull { !it.isNullOrBlank() }.orEmpty()
                        if(cursor.getLong(0)==id && b>now && title.isNotBlank() && TclNativeEpgProbe.validInterval(a,b,now))
                            add(NativeProgramme(a,b,title.take(250),description.take(3000)))
                    }
                }
            }.orEmpty()
        }catch(e:RuntimeException){
            Log.d("OneEpgNative","Provider channel "+id+" unavailable: "+e.javaClass.simpleName)
            emptyList()
        }
    }
}
