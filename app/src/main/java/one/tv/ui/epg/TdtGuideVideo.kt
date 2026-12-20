package one.tv

import android.content.Context
import android.graphics.Rect
import android.media.tv.TvView
import android.util.Log
import android.view.View

/**
 * Fits the existing TDT picture into the guide while keeping the tuner and its
 * full-resolution SurfaceView alive. TCL can render the tuner on a separate
 * hardware video plane, so moving the Android view alone can expose a crop.
 */
internal class TdtGuideVideo(private val video: TvView, private val root: View) {
    private var slot: Rect? = null
    private var input = ""
    private var nativeWindow: TclVideoWindow? = null
    private var nativeApplied = false
    private var nativeUnavailable = false

    fun position(bounds: Rect?, inputId: String) {
        if (bounds == null) {
            restore()
            return
        }
        if (bounds.isEmpty || video.width == 0 || video.height == 0) return
        slot = Rect(bounds)
        input = inputId
        refresh()
    }

    fun refresh() {
        val bounds = slot ?: return
        val windowOrigin = IntArray(2)
        root.getLocationInWindow(windowOrigin)

        if (input.startsWith("com.tcl.tvinput/") && !nativeUnavailable) {
            val screenOrigin = IntArray(2)
            root.getLocationOnScreen(screenOrigin)
            val destination = Rect(bounds).apply {
                offset(screenOrigin[0] - windowOrigin[0], screenOrigin[1] - windowOrigin[1])
            }
            if (displayNative(destination)) {
                nativeApplied = true
                return
            }
            if (nativeApplied) nativeApplied = !displayNative(fullscreenBounds())
            nativeUnavailable = true
        }

        // Standard Android fallback: scale the entire view without shrinking
        // the producer buffer or throwing away the tuned TvInput session.
        val scale = minOf(
            bounds.width().toFloat() / video.width,
            bounds.height().toFloat() / video.height
        )
        video.pivotX = 0f
        video.pivotY = 0f
        video.scaleX = scale
        video.scaleY = scale
        video.translationX = bounds.left - windowOrigin[0] - video.left +
            (bounds.width() - video.width * scale) / 2f
        video.translationY = bounds.top - windowOrigin[1] - video.top +
            (bounds.height() - video.height * scale) / 2f
        Log.i(TAG, "EPG Android video scale=$scale slot=$bounds")
    }

    fun restore() {
        if (slot == null && !nativeApplied) return
        slot = null
        if (nativeApplied) nativeApplied = !displayNative(fullscreenBounds())
        nativeUnavailable = false
        video.scaleX = 1f
        video.scaleY = 1f
        video.translationX = 0f
        video.translationY = 0f
        video.resetPivot()
    }

    private fun fullscreenBounds(): Rect {
        val origin = IntArray(2)
        root.getLocationOnScreen(origin)
        val left = origin[0] + video.left
        val top = origin[1] + video.top
        return Rect(left, top, left + video.width, top + video.height)
    }

    private fun displayNative(bounds: Rect): Boolean {
        return try {
            val controller = nativeWindow ?: TclVideoWindow(video.context).also {
                nativeWindow = it
            }
            controller.display(bounds)
            Log.i(TAG, "EPG TCL video window=$bounds")
            true
        } catch (failure: Exception) {
            Log.w(TAG, "TCL video window unavailable", failure)
            false
        } catch (failure: LinkageError) {
            Log.w(TAG, "TCL video window unavailable", failure)
            false
        }
    }

    private class TclVideoWindow(context: Context) {
        private val managerType = Class.forName(
            "com.tcl.tvmanager.TTvPictureManager", true, context.classLoader
        )
        private val windowType = Class.forName(
            "com.tcl.tvmanager.vo.EnTCLWindow", true, context.classLoader
        )
        private val rectType = Class.forName(
            "com.tcl.tvmanager.vo.VideoWindowRect", true, context.classLoader
        )
        private val manager = managerType.getMethod("getInstance", Context::class.java)
            .invoke(null, context)
        private val mainWindow = windowType.getField("EN_TCL_MAIN").get(null)
        private val rectangle = rectType.getConstructor(
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
        )
        private val display = managerType.getMethod("displayVideoWindow", windowType, rectType)

        fun display(bounds: Rect) {
            val rect = rectangle.newInstance(bounds.left, bounds.top, bounds.width(), bounds.height())
            display.invoke(manager, mainWindow, rect)
        }
    }

    private companion object {
        const val TAG = "OneTdt"
    }
}
