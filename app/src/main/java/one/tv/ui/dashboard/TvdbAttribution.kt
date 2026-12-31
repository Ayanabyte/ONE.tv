package one.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.FrameLayout
import android.widget.ImageView
import android.view.Gravity

internal const val TVDB_HOME="https://www.thetvdb.com/"
internal const val TVDB_API_INFO="https://www.thetvdb.com/api-information"

/** Open only apps advertising a browser entry point, not TV streaming apps
 * which register generic HTTPS links. A TV without a browser can scan the QR. */
internal fun openTvdbAttribution(host:Activity,url:String=TVDB_HOME){
    if(url!=TVDB_HOME && url!=TVDB_API_INFO)return
    val pm=host.packageManager
    val browserIntent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
    val browsers=pm.queryIntentActivities(browserIntent,0).mapNotNull { it.activityInfo?.packageName }.distinct()
    for(pkg in browsers){
        val view=Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg)
        if(view.resolveActivity(pm)==null)continue
        try {
            host.startActivity(view)
            return
        }catch(_:ActivityNotFoundException){}
        catch(_:SecurityException){}
    }
    val dialog=AlertDialog.Builder(host).setTitle("TheTVDB.com").setMessage(url)
        .setPositiveButton("Cerrar",null)
    val bitmap=runCatching { Transfer.qr(url) }.getOrNull()
    if(bitmap!=null){
        val size=(220*host.resources.displayMetrics.density).toInt()
        val container=FrameLayout(host)
        val image=ImageView(host).apply {
            setImageBitmap(bitmap)
            contentDescription="Código QR para abrir TheTVDB.com"
            scaleType=ImageView.ScaleType.FIT_CENTER
        }
        container.addView(image,FrameLayout.LayoutParams(size,size,Gravity.CENTER))
        dialog.setView(container)
    }
    dialog.show()
}
