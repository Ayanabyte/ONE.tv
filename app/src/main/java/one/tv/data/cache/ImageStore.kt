package one.tv.data.cache

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import coil.ImageLoader
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.*
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import one.tv.data.logos.AssetCatalog
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okio.*

internal object ImageStore {
    private const val LIMIT=5L*1024*1024
    private var shared:ImageLoader?=null
    private fun network()=OkHttpClient.Builder()
        .connectTimeout(8,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS)
        .callTimeout(25,TimeUnit.SECONDS).addInterceptor { chain ->
            val response=chain.proceed(chain.request())
            val original=response.body ?: return@addInterceptor response
            if(original.contentLength()>LIMIT){
                response.close()
                throw IOException("Imagen demasiado grande")
            }
            val bounded=object:ForwardingSource(original.source()){
                private var total=0L
                override fun read(sink:Buffer,byteCount:Long):Long {
                    val n=super.read(sink,byteCount)
                    if(n>0)total+=n
                    if(total>LIMIT)throw IOException("Imagen demasiado grande")
                    return n
                }
            }.buffer()
            response.newBuilder().body(object:ResponseBody(){
                override fun contentType()=original.contentType()
                override fun contentLength()=original.contentLength()
                override fun source()=bounded
            }).build()
        }.build()
    @Synchronized private fun loader(app:Context):ImageLoader=shared ?: ImageLoader.Builder(app)
        .okHttpClient { network() }
        .components { add(SvgDecoder.Factory()) }
        .memoryCache { MemoryCache.Builder(app).maxSizeBytes(12*1024*1024).build() }
        .diskCache { DiskCache.Builder().directory(File(app.cacheDir,"one-images")).maxSizeBytes(64L*1024*1024).build() }
        .build().also { shared=it }

    internal fun matchesArtworkFormat(width:Int,height:Int,landscape:Boolean):Boolean =
        width>0 && height>0 && (if(landscape)width>height else height>width)

    suspend fun load(app:Context,urls:List<String>,cache:Boolean,includeDeletedAssets:Boolean=false,landscape:Boolean?=null,diagnostic:((String)->Unit)?=null):Bitmap?=withContext(Dispatchers.IO){
        val policy=if(cache)CachePolicy.ENABLED else CachePolicy.DISABLED
        for(url in urls.distinct()){
            if(!includeDeletedAssets && AssetCatalog.isDeletedUrl(app,url)){diagnostic?.invoke("Imagen eliminada");continue}
            if(!url.startsWith("https://") && !url.startsWith("http://") && !url.startsWith("content://")){diagnostic?.invoke("URL no soportada");continue}
            val request=ImageRequest.Builder(app).data(url).size(640,360).allowHardware(false)
                .apply { if(landscape!=null)scale(coil.size.Scale.FIT) }
                .memoryCachePolicy(policy).diskCachePolicy(policy).build()
            try {
                val result=loader(app).execute(request)
                if(result is SuccessResult && (includeDeletedAssets || !AssetCatalog.isDeletedUrl(app,url))){
                    val bitmap=result.drawable.toBitmap()
                    if(landscape==null || matchesArtworkFormat(bitmap.width,bitmap.height,landscape)){
                        diagnostic?.invoke("Imagen válida ${bitmap.width}x${bitmap.height}")
                        return@withContext bitmap
                    }
                    diagnostic?.invoke("Orientación incorrecta ${bitmap.width}x${bitmap.height}")
                }else if(result is ErrorResult)diagnostic?.invoke("Descarga/decodificación: "+result.throwable.javaClass.simpleName)
                else diagnostic?.invoke("Imagen no disponible")
            }catch(e:CancellationException){throw e}
            catch(e:Exception){diagnostic?.invoke("Error: "+e.javaClass.simpleName);continue}
        }
        null
    }
    suspend fun clear(context:Context)=withContext(Dispatchers.IO){
        one.tv.DashboardArtwork.clear()
        val engine=loader(context.applicationContext)
        engine.memoryCache?.clear()
        engine.diskCache?.clear()
        File(context.cacheDir,"art").listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }
}

