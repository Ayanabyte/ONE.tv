package one.tv

import android.content.Context
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/** One bounded queue for manual and automatic XMLTV refreshes, never the main thread. */
internal object ManualGuideRefresh {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO.limitedParallelism(1))
    private val pending=MutableStateFlow(emptySet<String>())
    private val scanning=AtomicBoolean(false)
    val running=pending.asStateFlow()

    internal data class Due(val id:String,val url:String)

    internal fun dueSources(catalog:Catalog,now:Long):List<Due> =
        catalog.rows("SELECT id,url,stamp FROM sources WHERE k=2 AND url!='' AND url!='native://tdt' ORDER BY stamp,id")
            .mapNotNull { row ->
                val hours=catalog.prefs.getInt("hours"+row[0],24)
                val updated=row[2].toLongOrNull() ?: 0L
                if(hours>0 && catalog.flag("on"+row[0]) &&
                    now-updated>=hours*3_600_000L) Due(row[0],row[1]) else null
            }

    /** Called on resume and periodically while ONE.tv is visible. */
    @JvmStatic fun refreshDue(context:Context){
        if(!scanning.compareAndSet(false,true))return
        val app=context.applicationContext
        scope.launch {
            try {
                dueSources(Catalog.open(app),System.currentTimeMillis()).forEach {
                    enqueue(app,it.id,it.url,automatic=true)
                }
            } catch(e:Exception){
                Log.w("OneEpgRefresh","Could not check automatic EPG updates",e)
            } finally {
                scanning.set(false)
            }
        }
    }

    fun enqueue(context:Context,id:String,url:String)=enqueue(context,id,url,automatic=false)

    @Synchronized fun enqueueNative(context:Context,id:String){
        if(id in pending.value)return
        val app=context.applicationContext
        pending.value=pending.value+id
        scope.launch {
            try {
                NativeProviderGuide.refreshNow(app)
            } catch(e:Exception){
                Log.w("OneEpgRefresh","Native EPG refresh failed: "+e.javaClass.simpleName)
            } finally {
                synchronized(this@ManualGuideRefresh){pending.value=pending.value-id}
            }
        }
    }

    @Synchronized private fun enqueue(context:Context,id:String,url:String,automatic:Boolean){
        if(id in pending.value)return
        val app=context.applicationContext
        pending.value=pending.value+id
        scope.launch {
            try {
                val catalog=Catalog.open(app)
                // A manual refresh, source edit, or interval change may have occurred
                // while this job was waiting for another feed to finish importing.
                if(!automatic || Due(id,url) in dueSources(catalog,System.currentTimeMillis())){
                    catalog.update(2,id,"",url,null,true)
                }
            } catch(e:Exception){
                // Failed imports retain the previous data; automatic checks retry later.
                Log.w("OneEpgRefresh","EPG #$id refresh failed: "+e.javaClass.simpleName)
            } finally {
                synchronized(this@ManualGuideRefresh){pending.value=pending.value-id}
            }
        }
    }
}
