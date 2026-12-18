package one.tv

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object ManualGuideRefresh {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO.limitedParallelism(1))
    private val pending=MutableStateFlow(emptySet<String>())
    val running=pending.asStateFlow()

    @Synchronized fun enqueue(context:Context,id:String,url:String){
        if(id in pending.value)return
        val app=context.applicationContext
        pending.value=pending.value+id
        scope.launch {
            try {
                Catalog.open(app).update(2,id,"",url,null,true)
            } catch(_:Exception){
                // The catalog records the error and keeps the previous successful import.
            } finally {
                synchronized(this@ManualGuideRefresh){pending.value=pending.value-id}
            }
        }
    }
}
