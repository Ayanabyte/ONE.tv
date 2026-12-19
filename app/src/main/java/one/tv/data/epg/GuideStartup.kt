package one.tv

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.tv.domain.models.SourceKind
import one.tv.system.preferences.OnePreferences

internal object GuideStartup {
    @JvmStatic fun prepare(host:MainActivity,channels:List<Channels.Channel>,last:Int)=host.lifecycleScope.launch {
        try {
            val repository=CatalogRepository(host)
            val online=repository.entries(SourceKind.TV)
            val groups=withContext(Dispatchers.Default){ unifyChannels(channels,online,OnePreferences.sources(host)) }
            val index=groups.indexOfFirst { group ->
                group.broadcasts.any { it is Broadcast.Terrestrial && it.index==last }
            }.coerceAtLeast(0)
            val first=index.coerceAtMost((groups.size-8).coerceAtLeast(0))
            val visible=groups.drop(first).take(8)
            repository.prepareGuide(visible+groups.filterNot { it in visible })
        }catch(_:android.database.SQLException){ }
    }
}
