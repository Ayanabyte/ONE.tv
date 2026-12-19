package one.tv

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt

internal class TdtGuidePreview(private val video:View){
    private val callbacks=Handler(Looper.getMainLooper())

    suspend fun frame():Bitmap?=suspendCancellableCoroutine { continuation ->
        val surface=findSurface(video)
        val frame=surface?.holder?.surfaceFrame
        if(surface==null || frame==null || frame.isEmpty || !surface.holder.surface.isValid){
            continuation.resume(null)
            return@suspendCancellableCoroutine
        }
        val scale=minOf(320f/frame.width(),240f/frame.height(),1f)
        val bitmap=Bitmap.createBitmap((frame.width()*scale).roundToInt().coerceAtLeast(1),
            (frame.height()*scale).roundToInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(surface,bitmap,{ result ->
                if(continuation.isActive)continuation.resume(if(result==PixelCopy.SUCCESS)bitmap else null)
            },callbacks)
        }catch(_:IllegalArgumentException){
            if(continuation.isActive)continuation.resume(null)
        }
    }

    private fun findSurface(view:View):SurfaceView? {
        if(view is SurfaceView)return view
        if(view is ViewGroup)for(i in 0 until view.childCount){
            findSurface(view.getChildAt(i))?.let { return it }
        }
        return null
    }
}
