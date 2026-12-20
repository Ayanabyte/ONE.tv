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
import one.tv.logoName

/** The asset paths are stable identifiers, independent of their file version. */
internal data class AssetEntry(val path:String,val sha:String,val label:String,val channelId:String="",val variant:Int=0){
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

    private val aliases by lazy {
        app.assets.open("channel-logos.tsv").bufferedReader().useLines { lines ->
            lines.associate { it.substringBefore('\t') to it.substringAfter('\t') }
        }
    }

    private fun idsFor(entries:List<AssetEntry>,names:List<String>):Set<String>{
        val keys=names.map(::logoName).filter(String::isNotBlank).toSet()
        val paths=keys.mapNotNull { aliases[it] }.toSet()
        return entries.filter { it.channelId.isNotBlank() &&
            (it.path in paths || logoName(it.channelId) in keys ||
                logoName(it.channelId.substringBeforeLast('.')) in keys) }
            .map { it.channelId }.toSet()
    }

    /** Exact XMLTV IDs and known aliases group logo variants before fuzzy text hits. */
    fun channelEntries(names:List<String>,query:String=""):List<AssetEntry>{
        val all=entries().filter { it.category=="canales" }
        val deleted=deletedPaths()
        val ids=idsFor(all,names)
        val queryIds=idsFor(all,listOf(query))
        val needle=logoName(query)
        return all.filter { it.path !in deleted && (needle.isBlank() || it.channelId in queryIds ||
            logoName(it.label).contains(needle) || logoName(it.path).contains(needle) ||
            logoName(it.channelId).contains(needle)) }
            .sortedWith(compareBy<AssetEntry> { if(it.channelId in ids)0 else if(it.channelId in queryIds)1 else 2 }
                .thenBy { it.channelId.ifBlank { it.label } }.thenBy { it.variant }.thenBy { it.label })
    }

    fun channelAsset(names:List<String>):String {
        val all=entries().filter { it.category=="canales" }
        val ids=idsFor(all,names)
        val deleted=deletedPaths()
        return all.filter { it.channelId in ids && it.path !in deleted }
            .minByOrNull { it.variant }?.path.orEmpty()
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
        val previous=entries().associateBy { it.path }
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
                        val old=previous[path]
                        val (id,variant)=numberedId(path)
                        add(AssetEntry(path,sha,old?.label ?: labelFor(path),
                            old?.channelId?.ifBlank { id } ?: id,old?.variant?.takeIf { it>0 } ?: variant))
                    }
                }
            }.distinctBy { it.path }
        }finally{connection.disconnect()}
        if(index.isEmpty())throw IOException("Catálogo vacío")
        val content=index.joinToString("\n"){ "${it.path}\t${it.sha}\t${it.label}\t${it.channelId}\t${it.variant}" }
        prefs.edit().putString(CACHE,content)
            .putString(CACHE_BASE,bundled.lineSequence().first()).apply()
        index.size
    }

    private fun parse(content:String):List<AssetEntry> = content.lineSequence().mapNotNull { line ->
        val parts=line.split('\t',limit=5)
        if(parts.size<3 || !validPath(parts[0]) || !SHA.matches(parts[1]))null
        else {
            val (id,variant)=numberedId(parts[0])
            AssetEntry(parts[0],parts[1],parts[2].ifBlank { labelFor(parts[0]) },
                parts.getOrNull(3)?.ifBlank { id } ?: id,parts.getOrNull(4)?.toIntOrNull()?.takeIf { it>0 } ?: variant)
        }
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

        private val numbered=Regex("^(.+\\.[A-Za-z]{2,8})-(\\d+)$")
        private fun numberedId(path:String):Pair<String,Int>{
            if(!path.startsWith("canales/"))return "" to 0
            val match=numbered.matchEntire(path.substringAfterLast('/').substringBeforeLast('.')) ?: return "" to 0
            return match.groupValues[1] to (match.groupValues[2].toIntOrNull() ?: 0)
        }

        private fun labelFor(path:String)=path.substringAfterLast('/').substringBeforeLast('.')
            .replace('-',' ').replace('_',' ')
    }
}
