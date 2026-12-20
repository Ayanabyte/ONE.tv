package one.tv

import android.content.Context
import android.util.Xml
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.*
import one.tv.data.logos.*
import one.tv.domain.models.Station
import org.xmlpull.v1.XmlPullParser as Pull

internal fun logoName(name:String)=Catalog.norm(name.replace("+","plus"))
    .replace(Regex("(fhd|(?<!u)hd|sd)$"),"")

internal class LogoIndex {
    private val byName=HashMap<String,String>()
    fun add(name:String,url:String){
        val id=logoName(name)
        if(id.isEmpty() || !(url.startsWith("https://") || url.startsWith("http://")))return
        if(byName.getOrPut(id){url}!=url)byName[id]=""
    }
    fun get(name:String)=byName[logoName(name)].orEmpty()
}

internal fun readChannelIcons(input:InputStream):LogoIndex {
    val stream=input.buffered()
    stream.mark(2)
    val gzip=stream.read()==31 && stream.read()==139
    stream.reset()
    val parser=Xml.newPullParser()
    parser.setInput(if(gzip)GZIPInputStream(stream) else stream,null)
    val index=LogoIndex()
    val names=mutableListOf<String>()
    var url=""
    var count=0
    while(parser.next()!=Pull.END_DOCUMENT && count++<150000){
        if(parser.eventType==Pull.START_TAG){
            if(parser.depth==2 && parser.name=="programme")break
            if(parser.depth==2 && parser.name=="channel"){
                names.clear()
                url=""
            }
            if(parser.depth==3)when(parser.name){
                "display-name" -> names.add(parser.nextText())
                "icon" -> url=parser.getAttributeValue(null,"src").orEmpty()
            }
        }else if(parser.eventType==Pull.END_TAG && parser.depth==2 && parser.name=="channel"){
            names.forEach { index.add(it,url) }
        }
    }
    return index
}

internal class ChannelLogos(context:Context){
    private val app=context.applicationContext
    val repo=LogoRepository(app)
    private val db by lazy { Catalog.open(app) }
    private val assets by lazy {
        app.assets.open("channel-logos.tsv").bufferedReader().useLines { lines ->
            lines.associate { it.substringBefore('\t') to it.substringAfter('\t') }
        }
    }
    private val assetCatalog=AssetCatalog(app)
    fun asset(channel:Station)=sequenceOf(channel.name,channel.alias,channel.id)
        .mapNotNull { assets[logoName(it)] }.firstOrNull()
        ?: assetCatalog.channelAsset(listOf(channel.id,channel.alias,channel.name))

    private val darkAssets by lazy {
        app.assets.open("channel-logos-dark.tsv").bufferedReader().useLines { lines ->
            lines.associate { it.substringBefore('\t') to it.substringAfter('\t') }
        }
    }

    private val indexes=mutableMapOf<String,LogoIndex>()
    @Synchronized private fun index(source:String)=indexes.getOrPut(source){
        val result=LogoIndex()
        db.db.rawQuery("SELECT name,alias,logo FROM channels WHERE s=? AND logo!=''",arrayOf(source)).use { cursor ->
            while(cursor.moveToNext()){
                val url=cursor.getString(2)
                result.add(cursor.getString(0).orEmpty(),url)
                result.add(cursor.getString(1).orEmpty(),url)
            }
        }
        result
    }

    private fun guide(key:LogoKey,ch:Station):String {
        if(key.medium==Medium.TDT){
            val resolver=GuideResolver(db)
            val station=arrayOf("tdt/${key.list}/${key.channel}",ch.name,"","")
            for(source in resolver.ranked("tdt",3)){
                val id=resolver.match("tdt",station,source)
                if(id.isBlank())continue
                val url=db.rows("SELECT logo FROM channels WHERE s=? AND id=?",source,id)
                    .firstOrNull()?.first().orEmpty()
                if(url.isNotBlank())return url
            }
        }
        if(key.medium==Medium.TDT || key.medium==Medium.RADIO_TDT){
            val catalog=SourceCatalog(app)
            val kind=if(key.medium==Medium.TDT)SourceCatalog.Kind.EPG else SourceCatalog.Kind.EPG_RADIO
            for(entry in catalog.list(kind)){
                val url=legacy(catalog,entry).get(ch.name)
                if(url.isNotBlank())return url
            }
            return if(key.medium==Medium.RADIO_TDT)lookup(2,ch.name) else ""
        }
        for(source in GuideResolver(db).ranked(key.list,3)){
            val manual=db.prefs.getString("map/${key.list}/$source/${ch.id}","").orEmpty()
            if(manual=="-")continue
            val auto=db.flag("auto"+key.list)
            if(manual.isBlank() && !auto)continue
            val exact=db.rows("SELECT logo FROM channels WHERE s=? AND id=?",source,manual.ifBlank {ch.id}).firstOrNull()
            val url=when {
                exact!=null -> exact[0]
                manual.isNotBlank() -> ""
                else -> {
                    val names=index(source)
                    listOf(names.get(ch.name),names.get(ch.alias)).filter(String::isNotBlank).distinct().singleOrNull().orEmpty()
                }
            }
            if(url.isNotBlank())return url
        }
        return ""
    }
    private fun lookup(kind:Int,name:String):String {
        for(source in db.order(kind,if(kind==2)3 else -1)){
            val match=index(source).get(name)
            if(match.isNotEmpty())return match
        }
        return ""
    }
    private fun source(origin:Origin,key:LogoKey,ch:Station)=when(origin){
        Origin.ASSETS -> LogoSources(assetPath=asset(ch))
        Origin.GUIDE -> LogoSources(guide=guide(key,ch))
        Origin.PLAYLIST -> LogoSources(playlist=when(key.medium){
            Medium.TDT -> lookup(0,ch.name)
            Medium.RADIO_TDT -> lookup(1,ch.name)
            else -> ch.logo
        })
        else -> LogoSources()
    }
    suspend fun programme(key:LogoKey,ch:Station,show:one.tv.domain.models.Programme):android.graphics.Bitmap? {
        return repo.programme(key,LogoSources(),show,"player")
            ?: if(repo.playerFallback())load(key,ch) else null
    }
    private data class LogoMemoryKey(val key:LogoKey,val station:Station,val dark:Boolean,val source:String?,val manual:String?,val revision:Int,val assetRevision:Int)
    private val preferences=one.tv.system.preferences.OnePreferences.sources(app)
    private val memory=object:android.util.LruCache<LogoMemoryKey,android.graphics.Bitmap>(10*1024*1024){
        override fun sizeOf(key:LogoMemoryKey,value:android.graphics.Bitmap)=value.allocationByteCount
    }
    private var logoRevision=0
    fun invalidateLogos(){ logoRevision++;memory.evictAll() }
    private fun memoryKey(key:LogoKey,ch:Station,dark:Boolean)=
        LogoMemoryKey(key,ch,dark,preferences.getString("editor.logo/"+key.pref(),null),preferences.getString(key.pref(),null),logoRevision,AssetCatalog.revision(app))
    fun cachedLogo(key:LogoKey,ch:Station,dark:Boolean)=memory.get(memoryKey(key,ch,dark))

    suspend fun load(key:LogoKey,ch:Station,darkBackground:Boolean=false)=withContext(Dispatchers.IO){
        val cacheKey=memoryKey(key,ch,darkBackground)
        memory.get(cacheKey)?.let { return@withContext it }
        val preferred=Origin.entries.firstOrNull { it.name==cacheKey.source }
        val origins=repo.active()
        val darkVariant=if(darkBackground && Origin.ASSETS in origins)darkAssets[asset(ch)] else null
        val order=if(darkVariant!=null){
            origins.sortedBy { when(it){
                Origin.MANUAL, Origin.CUSTOM -> 0
                Origin.ASSETS -> 1
                else -> 2
            } }
        } else origins
        for(origin in (listOf(Origin.MANUAL)+listOfNotNull(preferred)+order).distinct()){
            ensureActive()
            if(origin==Origin.CUSTOM)continue
            try {
                val values=source(origin,key,ch)
                val image=if(origin==Origin.ASSETS && darkVariant!=null){
                    repo.single(key,origin,values.copy(assetPath=darkVariant))
                        ?: repo.single(key,origin,values)
                } else repo.single(key,origin,values)
                if(image!=null){
                    val ratio=192f/maxOf(image.width,image.height)
                    val icon=if(ratio<1f)android.graphics.Bitmap.createScaledBitmap(image,
                        (image.width*ratio).toInt().coerceAtLeast(1),(image.height*ratio).toInt().coerceAtLeast(1),true)
                        else image
                    memory.put(cacheKey,icon)
                    return@withContext icon
                }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){continue}
        }
        null
    }
    companion object {
        private val cached=android.util.LruCache<String,Pair<Long,LogoIndex>>(6)
        @Synchronized private fun legacy(catalog:SourceCatalog,entry:SourceCatalog.Entry):LogoIndex {
            val now=android.os.SystemClock.elapsedRealtime()
            cached.get(entry.address())?.let { if(now<it.first)return it.second }
            val result=try {catalog.openGuide(entry).use(::readChannelIcons)}
                catch(_:Exception){return LogoIndex().also {cached.put(entry.address(),now+60000L to it)}}
            cached.put(entry.address(),now+3600000L to result)
            return result
        }
    }
}
