package one.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import one.tv.data.cache.ImageStore

/** Trakt requires images to be downloaded to a local cache before display. */
internal object TraktArtwork {
    private const val LIMIT=5*1024*1024
    private const val CACHE=48L*1024*1024
    private val lock=Mutex()
    private val http=OkHttpClient.Builder().connectTimeout(6,TimeUnit.SECONDS).readTimeout(10,TimeUnit.SECONDS)
        .callTimeout(15,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    suspend fun load(context:Context,urls:List<String>,landscape:Boolean?=null,deadlineNanos:Long?=null,maxPixels:Int=1280):Bitmap?=withContext(Dispatchers.IO){
        lock.withLock {
            val dir=File(context.cacheDir,"trakt-artwork").apply { mkdirs() }
            for(raw in urls.distinct().take(12)){
                ensureActive()
                if(deadlineNanos!=null && System.nanoTime()>=deadlineNanos)return@withLock null
                val url=Trakt.imageUrl(raw)
                if(url.isBlank())continue
                val name=MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
                val file=File(dir,name)
                try{
                    if(!file.isFile){
                        val tmp=File.createTempFile("download-",".tmp",dir)
                        try {
                            val call=http.newCall(Request.Builder().url(url).header("User-Agent","ONE.tv").build())
                            if(deadlineNanos!=null)call.timeout().deadlineNanoTime(deadlineNanos)
                            call.execute().use { r ->
                                if(!r.isSuccessful)throw IOException("Trakt artwork HTTP "+r.code)
                                val body=r.body ?: throw IOException("Sin imagen")
                                if(body.contentLength()>LIMIT)throw IOException("Imagen demasiado grande")
                                body.byteStream().use { input -> tmp.outputStream().use { out ->
                                    val buf=ByteArray(8192);var total=0
                                    while(true){val n=input.read(buf);if(n<0)break;total+=n;if(total>LIMIT)throw IOException("Imagen demasiado grande");out.write(buf,0,n)}
                                } }
                            }
                            ensureActive()
                            if(!tmp.renameTo(file))throw IOException("No se pudo guardar imagen")
                        }finally{tmp.delete()}
                    }
                    val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                    BitmapFactory.decodeFile(file.path,bounds)
                    if(bounds.outWidth<=0 || bounds.outHeight<=0 || bounds.outWidth>12000 || bounds.outHeight>12000){
                        file.delete();continue
                    }
                    if(landscape!=null && !ImageStore.matchesArtworkFormat(bounds.outWidth,bounds.outHeight,landscape))continue
                    var sample=1
                    while(maxOf(bounds.outWidth,bounds.outHeight)/sample>maxPixels.coerceIn(320,1280))sample*=2
                    val bitmap=BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply { inSampleSize=sample })
                    if(bitmap==null){file.delete();continue}
                    file.setLastModified(System.currentTimeMillis())
                    val files=dir.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.lastModified() }
                    var size=files.sumOf { it.length() }
                    for(f in files){if(size<=CACHE)break;if(f!=file){val n=f.length();if(f.delete())size-=n}}
                    return@withLock bitmap
                }catch(e:CancellationException){throw e}
                catch(_:Exception){continue}
            }
            null
        }
    }
    suspend fun clear(context:Context)=withContext(Dispatchers.IO){
        lock.withLock { File(context.cacheDir,"trakt-artwork").deleteRecursively();Unit }
    }
}

internal object ArtworkPriority {
    val sources=listOf("epg","tmdb","trakt","tvdb","local")
    fun label(key:String)=when(key){"epg"->"EPG / Sincroguía";"tmdb"->"TMDB";"tvdb"->"TheTVDB";"local"->"OneTV-Ratings (IMDb)";else->"Trakt.tv"}
    private fun prefs(context:Context)=context.getSharedPreferences("artwork_priority",Context.MODE_PRIVATE)
    internal fun normalize(raw:String)= (raw.split(',').filter { it in sources }+sources).distinct()
    fun order(context:Context,kind:String)=normalize(prefs(context).getString(kind,"").orEmpty()).let { if(kind=="logo")it.filterNot { source -> source in setOf("epg","local") } else it }
    fun chosen(context:Context,kind:String):List<String> = order(context,kind).let {
        if(prefs(context).getBoolean("fallback",true))it else it.take(1)
    }
    fun move(context:Context,kind:String,index:Int,direction:Int){
        val items=order(context,kind).toMutableList()
        val dest=index+direction
        if(index in items.indices && dest in items.indices){java.util.Collections.swap(items,index,dest);prefs(context).edit().putString(kind,items.joinToString(",")).apply()}
    }
    fun fallback(context:Context)=prefs(context).getBoolean("fallback",true)
    fun setFallback(context:Context,value:Boolean){prefs(context).edit().putBoolean("fallback",value).apply()}
}
