package one.tv

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt

internal class TdtGuidePreview(private val video:View){
    private val callbacks=Handler(Looper.getMainLooper())
    private var lastResult:Int?=null
    private var emptyFrames=0
    private var reportedMissing=false

    suspend fun frame():Bitmap?=suspendCancellableCoroutine { continuation ->
        val surface=findSurfaces(video)
            .filter { it.isShown && it.holder.surface.isValid && !it.holder.surfaceFrame.isEmpty }
            .maxByOrNull { it.holder.surfaceFrame.let { frame -> frame.width().toLong()*frame.height() } }
        if(surface==null){
            if(!reportedMissing)Log.d("OneTdt","EPG preview: no hay superficie TDT válida")
            reportedMissing=true
            continuation.resume(null)
            return@suspendCancellableCoroutine
        }
        reportedMissing=false
        val frame=surface.holder.surfaceFrame
        val scale=minOf(320f/frame.width(),240f/frame.height(),1f)
        val bitmap=Bitmap.createBitmap((frame.width()*scale).roundToInt().coerceAtLeast(1),
            (frame.height()*scale).roundToInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
        try {
            // Copy the TIF producer's buffer rather than the scene or the cropped window.
            PixelCopy.request(surface.holder.surface,bitmap,{ result ->
                if(result!=lastResult){
                    Log.d("OneTdt","EPG preview PixelCopy result=$result")
                    lastResult=result
                }
                if(continuation.isActive){
                    if(result==PixelCopy.SUCCESS && hasPicture(bitmap))emptyFrames=0
                    else {
                        emptyFrames++
                        if(emptyFrames==3 && result==PixelCopy.SUCCESS)Log.d("OneTdt","EPG preview: superficie sin imagen visible")
                    }
                    continuation.resume(if(result==PixelCopy.SUCCESS && emptyFrames<3)bitmap else null)
                }
            },callbacks)
        }catch(_:IllegalArgumentException){
            if(continuation.isActive)continuation.resume(null)
        }
    }

    private fun hasPicture(bitmap:Bitmap):Boolean {
        for(y in 1..5)for(x in 1..5){
            val colour=bitmap.getPixel(bitmap.width*x/6,bitmap.height*y/6)
            if((colour shr 16 and 255)>9 || (colour shr 8 and 255)>9 || (colour and 255)>9)return true
        }
        return false
    }

    private fun findSurfaces(view:View):Sequence<SurfaceView> = sequence {
        if(view is SurfaceView)yield(view)
        if(view is ViewGroup)for(i in 0 until view.childCount)yieldAll(findSurfaces(view.getChildAt(i)))
    }
}
