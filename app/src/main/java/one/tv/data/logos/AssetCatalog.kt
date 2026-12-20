package one.tv.data.logos

import android.content.Context
import android.net.Uri
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import one.tv.system.preferences.OnePreferences
import org.json.JSONObject

/** The asset paths are stable identifiers, independent of their file version. */
internal data class AssetEntry(val path:String,val sha:String,val label:String){
    val category:String get()=path.substringBefore('/')
    val previewUrl:String get()=AssetCatalog.url(path).orEmpty()+"?v="+sha
}

internal class AssetCatalog(context:Context){
    private val app=context.applicationContext
    private val prefs=OnePreferences.sources(app)
    private val bundled by lazy { app.assets.open("asset-library.tsv").bufferedReader().use { it.readText() } }

    fun entries():List<AssetEntry>{
        val saved=prefs.getString(CACHE,"").orEmpty()
        if(prefs.getString(CACHE_BASE,"")==bundled.lineSequence().first()){
            parse(saved).takeIf { it.isNotEmpty() }?.let { return it }
        }
        return parse(bundled)
    }

    fun deletedPaths():Set<String> = prefs.getStringSet(DELETED,emptySet()).orEmpty().toSet()

    fun setDeleted(path:String,deleted:Boolean){
        require(validPath(path))
        synchronized(AssetCatalog::class.java){
            val paths=deletedPaths().toMutableSet()
            val changed=if(deleted)paths.add(path) else paths.remove(path)
            if(changed)prefs.edit().putStringSet(DELETED,paths)
                .putInt(REVISION,prefs.getInt(REVISION,0)+1).apply()
        }
    }

    suspend fun refresh():Int = withContext(Dispatchers.IO){
        val labels=entries().associate { it.path to it.label }
        val connection=URL(TREE_URL).openConnection() as HttpURLConnection
        val index=try {
            connection.connectTimeout=8000
            connection.readTimeout=12000
            connection.setRequestProperty("Accept","application/vnd.github+json")
            connection.setRequestProperty("User-Agent","One.tv")
            if(connection.responseCode!=200)throw IOException("GitHub: HTTP "+connection.responseCode)
            val root=JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            if(root.optBoolean("truncated"))throw IOException("Catálogo incompleto")
            val tree=root.getJSONArray("tree")
            buildList {
                for(i in 0 until tree.length()){
                    val item=tree.getJSONObject(i)
                    val path=item.optString("path")
                    val sha=item.optString("sha")
                    if(item.optString("type")=="blob" && validPath(path) && SHA.matches(sha)){
                        add(AssetEntry(path,sha,labels[path] ?: labelFor(path)))
                    }
                }
            }.distinctBy { it.path }
        }finally{connection.disconnect()}
        if(index.isEmpty())throw IOException("Catálogo vacío")
        val content=index.joinToString("\n"){ "${it.path}\t${it.sha}\t${it.label}" }
        prefs.edit().putString(CACHE,content)
            .putString(CACHE_BASE,bundled.lineSequence().first()).apply()
        index.size
    }

    private fun parse(content:String):List<AssetEntry> = content.lineSequence().mapNotNull { line ->
        val parts=line.split('\t',limit=3)
        if(parts.size!=3 || !validPath(parts[0]) || !SHA.matches(parts[1]))null
        else AssetEntry(parts[0],parts[1],parts[2].ifBlank { labelFor(parts[0]) })
    }.distinctBy { it.path }.toList()

    companion object {
        private const val ROOT="https://raw.githubusercontent.com/Ayanabyte/OneTV-Assets/main/"
        private const val TREE_URL="https://api.github.com/repos/Ayanabyte/OneTV-Assets/git/trees/main?recursive=1"
        private const val CACHE="asset_catalog_cache"
        private const val CACHE_BASE="asset_catalog_base"
        private const val DELETED="asset_deleted_paths"
        private const val REVISION="asset_visibility_revision"
        private val SHA=Regex("[0-9a-f]{40}")
        private val extensions=setOf("svg","png","webp","jpg","jpeg")

        fun validPath(path:String)=path.isNotBlank() &&
            path.split('/').none { it.isEmpty() || it=="." || it==".." } &&
            path.none { it=='\t' || it=='\r' || it=='\n' || it=='\\' } &&
            path.substringAfterLast('.',"").lowercase() in extensions

        fun url(path:String):String?=path.takeIf(::validPath)?.let { ROOT+Uri.encode(it,"/") }

        fun pathFromUrl(url:String):String?{
            if(!url.startsWith(ROOT))return null
            return Uri.decode(url.substringAfter(ROOT).substringBefore('?').substringBefore('#'))
                .takeIf(::validPath)
        }

        fun isDeletedUrl(context:Context,url:String):Boolean{
            val path=pathFromUrl(url) ?: return false
            return path in OnePreferences.sources(context).getStringSet(DELETED,emptySet()).orEmpty()
        }

        fun revision(context:Context)=OnePreferences.sources(context).getInt(REVISION,0)

        private fun labelFor(path:String)=path.substringAfterLast('/').substringBeforeLast('.')
            .replace('-',' ').replace('_',' ')
    }
}
