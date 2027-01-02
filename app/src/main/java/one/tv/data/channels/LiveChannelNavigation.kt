package one.tv

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import one.tv.domain.models.SourceKind
import one.tv.system.preferences.OnePreferences

/** Resolve the same unified groups as PlaybackGuide, off the UI thread. */
internal object LiveChannelNavigation {
    suspend fun groups(context:android.content.Context,local:List<Channels.Channel>):List<ChannelGroup>{
        val online=try { CatalogRepository(context).entries(SourceKind.TV) }
            catch(_:android.database.SQLException){emptyList()}
        return withContext(Dispatchers.Default){
            unifyChannels(local,online,OnePreferences.sources(context),includeHidden=true)
        }
    }

    suspend fun local(context:android.content.Context):List<Channels.Channel> = withContext(Dispatchers.IO){
        val selection=TdtSelection(context)
        try {
            Channels.load(context).filter { selection.includes(it) && selection.type(it)==Channels.Service.TV }
                .map { if(it.service==Channels.Service.TV)it else Channels.Channel(it.id,it.input,it.number,it.name,it.serviceId,Channels.Service.TV) }
        }catch(_:RuntimeException){emptyList()}
    }

    private val tdtJobs=java.util.WeakHashMap<MainActivity,Job>()
    @JvmStatic fun stepTdt(host:MainActivity,local:List<Channels.Channel>,index:Int,step:Int){
        if(tdtJobs[host]?.isActive==true)return
        val current=local.getOrNull(index)?.let { Broadcast.Terrestrial(index,it) }
        tdtJobs[host]=host.lifecycleScope.launch {
            val groups=groups(host,local)
            if(!host.isTdtPlaying(index))return@launch
            when(val next=adjacentBroadcast(groups,current,step,GuideChannelSettings.hidden(OnePreferences.sources(host)))){
                is Broadcast.Terrestrial->host.dashboardTune(next.index)
                is Broadcast.Internet->StreamActivity.openChannel(host,next.entry)
                null->Unit
            }
        }
    }
}
