package one.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.*
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

internal object TvUpdates {
    const val ROOT="https://github.com/Ayanabyte/ONE.tv/releases/"
    const val CERT="ad8414fe53c5f9b8f187acd744b21456c1c5900f7bf11dfcf79843b1aec62086"
    private const val MAX=200L*1024*1024
    data class Release(val code:Long,val version:String,val url:String,val size:Long,val hash:String,val notes:String)
    fun parse(json:String):Release {
        val o=JSONObject(json)
        val r=Release(o.getLong("versionCode"),o.getString("versionName"),o.getString("url"),
            o.getLong("size"),o.getString("sha256"),o.optString("notes").take(1500))
        require(o.getString("package")=="one.tv" && r.code in 1..Int.MAX_VALUE.toLong())
        require(r.version.matches(Regex("""\d+\.\d+\.\d+""")))
        require(r.url==ROOT+"download/v"+r.version+"/OneTV.apk")
        require(r.size in 1..MAX && r.hash.matches(Regex("[a-f0-9]{64}")))
        return r
    }
    private fun <T> read(url:String, block:(java.io.InputStream)->T):T {
        val conn=URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout=10000
            conn.readTimeout=20000
            conn.useCaches=false
            conn.setRequestProperty("Accept-Encoding","identity")
            if(conn.responseCode!=200 || conn.url.protocol!="https") throw IOException()
            return conn.inputStream.use(block)
        } finally { conn.disconnect() }
    }
    fun latest():Release=read(ROOT+"latest/download/update.json") { input ->
        val bytes=java.io.ByteArrayOutputStream()
        val buffer=ByteArray(4096)
        while(true){
            val n=input.read(buffer)
            if(n<0)break
            require(bytes.size()+n<=65536)
            bytes.write(buffer,0,n)
        }
        parse(bytes.toString("UTF-8"))
    }
    fun prefs(c:Context)=c.getSharedPreferences("updates",Context.MODE_PRIVATE)
    fun installed(c:Context):PackageInfo=c.packageManager.getPackageInfo(c.packageName,PackageManager.GET_SIGNING_CERTIFICATES)
    private fun hex(bytes:ByteArray)=bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun signer(info:PackageInfo):String {
        val cert=requireNotNull(info.signingInfo).apkContentsSigners.single()
        return hex(MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()))
    }
    fun verify(c:Context,r:Release,file:File) {
        require(file.length()==r.size)
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer=ByteArray(65536)
            while(true){
                val n=input.read(buffer)
                if(n<0)break
                digest.update(buffer,0,n)
            }
        }
        require(hex(digest.digest())==r.hash)
        val archive=requireNotNull(c.packageManager.getPackageArchiveInfo(file.path,PackageManager.GET_SIGNING_CERTIFICATES))
        require(archive.packageName==c.packageName && archive.longVersionCode==r.code && archive.versionName==r.version)
        val current=installed(c)
        require(r.code>current.longVersionCode && signer(archive)==CERT && signer(current)==CERT)
    }
    suspend fun download(c:Context,r:Release,progress:(Int)->Unit):File {
        val job=currentCoroutineContext()
        val dir=File(c.cacheDir,"updates").apply { mkdirs() }
        val target=File(dir,r.code.toString()+".apk")
        if(target.exists()){
            if(runCatching { verify(c,r,target) }.isSuccess)return target
            target.delete()
        }
        val tmp=File.createTempFile("upload",".apk",dir)
        try {
            read(r.url) { input ->
                tmp.outputStream().use { out ->
                    val buffer=ByteArray(65536)
                    var total=0L
                    var last=-1
                    while(true){
                        job.ensureActive()
                        val n=input.read(buffer)
                        if(n<0)break
                        total+=n
                        require(total<=r.size)
                        out.write(buffer,0,n)
                        val pct=(total*100/r.size).toInt()
                        if(pct!=last){progress(pct);last=pct}
                    }
                }
            }
            job.ensureActive()
            verify(c,r,tmp)
            check(tmp.renameTo(target))
            return target
        } finally { tmp.delete() }
    }
    @JvmStatic fun startup(host:Activity) {
        val context=host.applicationContext
        val weak=java.lang.ref.WeakReference(host)
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val current=installed(context).longVersionCode
                File(context.cacheDir,"updates").listFiles()?.forEach {
                    if((it.nameWithoutExtension.toLongOrNull() ?: Long.MAX_VALUE)<=current) it.delete()
                }
                val prefs=prefs(context)
                if(!prefs.getBoolean("auto",true))return@runCatching
                val release=latest()
                if(release.code>current) withContext(Dispatchers.Main) {
                    if(weak.get()?.hasWindowFocus()==true && prefs.getBoolean("auto",true))
                        Toast.makeText(context,"One.tv "+release.version+" disponible en Ajustes › Sistema › Actualizaciones",Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}

class UpdateActivity:Activity() {
    private val scope=MainScope()
    private var running:Job?=null
    private var release:TvUpdates.Release?=null
    private var apk:File?=null
    private lateinit var status:TextView
    private lateinit var notes:TextView
    private lateinit var button:TextView
    private lateinit var progress:ProgressBar
    private var awaiting=false

    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        val pref=getSharedPreferences("home_ui",MODE_PRIVATE)
        val theme=TvTheme(this,if(pref.getString("accent","")=="Blanco") TvTheme.TEXT else TvTheme.CYAN,1f)
        val page=theme.column()
        val pad=theme.px(72f)
        page.setPadding(pad,pad,pad,pad)
        val scroll=ScrollView(this)
        scroll.setBackgroundColor(android.graphics.Color.BLACK)
        scroll.addView(page)
        setContentView(scroll)
        page.addView(theme.text("Actualizaciones",54,TvTheme.TEXT,true))
        theme.gap(page,24)
        page.addView(theme.text("One.tv   ·   Instalada "+TvUpdates.installed(this).versionName,30,TvTheme.MUTED,false))
        status=theme.text("",31,TvTheme.TEXT,true)
        page.addView(status)
        theme.gap(page,18)
        progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal)
        progress.visibility=View.GONE
        page.addView(progress,LinearLayout.LayoutParams(-1,theme.px(24f)))
        button=theme.button("Buscar actualizaciones"){ action() }
        page.addView(button,LinearLayout.LayoutParams(-1,theme.px(76f)))
        theme.gap(page,16)
        val prefs=TvUpdates.prefs(this)
        fun caption()="Buscar al abrir One.tv   ·   "+if(prefs.getBoolean("auto",true))"Sí" else "No"
        lateinit var toggle:TextView
        toggle=theme.button(caption()){
            prefs.edit().putBoolean("auto",!prefs.getBoolean("auto",true)).apply()
            toggle.text=caption()
        }
        page.addView(toggle,LinearLayout.LayoutParams(-1,theme.px(76f)))
        theme.gap(page,28)
        notes=theme.text("",27,TvTheme.MUTED,false)
        page.addView(notes)
        button.requestFocus()
        action()
    }
    private fun action(){
        if(running?.isActive==true){
            running?.cancel()
            status.text="Operación cancelada"
            progress.visibility=View.GONE
            button.text=if(release==null)"Buscar actualizaciones" else if(apk!=null)"Instalar actualización" else "Descargar actualización"
            return
        }
        val item=release
        val local=apk
        running=scope.launch {
            button.text="Cancelar"
            try {
                when {
                    item==null -> {
                        status.text="Buscando actualizaciones…"
                        val r=withContext(Dispatchers.IO){TvUpdates.latest()}
                        if(r.code>TvUpdates.installed(this@UpdateActivity).longVersionCode){
                            release=r
                            status.text=String.format(Locale.getDefault(),"Disponible %s   ·   %.1f MB",r.version,r.size/1000000.0)
                            notes.text="Novedades\n"+r.notes
                            button.text="Descargar actualización"
                        } else {
                            status.text="Estás al día   ·   Última versión publicada "+r.version
                            button.text="Buscar actualizaciones"
                        }
                    }
                    local==null -> {
                        progress.visibility=View.VISIBLE
                        progress.progress=0
                        status.text="Descargando…"
                        val task=currentCoroutineContext()
                        apk=withContext(Dispatchers.IO){
                            TvUpdates.download(applicationContext,item){ percent ->
                                progress.post {
                                    if(task.isActive && progress.visibility==View.VISIBLE){
                                        progress.progress=percent
                                        status.text=if(percent==100)"Verificando firma…" else "Descargando   $percent %"
                                    }
                                }
                            }
                        }
                        progress.visibility=View.GONE
                        status.text="One.tv "+item.version+"   ·   Firma verificada"
                        button.text="Instalar actualización"
                    }
                    else -> {
                        status.text="Verificando actualización…"
                        withContext(Dispatchers.IO){ TvUpdates.verify(applicationContext,item,local) }
                        button.text="Instalar actualización"
                        if(!hasWindowFocus()){ status.text="Pulsa Instalar para continuar";return@launch }
                        if(!packageManager.canRequestPackageInstalls()){
                            status.text="Autoriza a One.tv a instalar aplicaciones y vuelve aquí"
                            awaiting=true
                            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)))
                        } else {
                            val uri=FileProvider.getUriForFile(this@UpdateActivity,packageName+".ota",local)
                            status.text="Confirma la instalación en Android TV"
                            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }
                    }
                }
            } catch(e:CancellationException){throw e}
            catch(e:Exception){
                awaiting=false
                progress.visibility=View.GONE
                status.text=when(e){
                    is android.content.ActivityNotFoundException -> "El televisor no ofrece el instalador o el ajuste de permisos"
                    is IOException -> "No se pudo completar la descarga. Comprueba la red y el espacio disponible."
                    else -> "No se pudo validar la actualización. Vuelve a buscarla."
                }
                apk=null
                release=null
                notes.text=""
                button.text="Buscar actualizaciones"
            }
        }
    }
    override fun onResume(){
        super.onResume()
        if(awaiting){
            awaiting=false
            status.text=if(packageManager.canRequestPackageInstalls())"Permiso concedido. Pulsa Instalar." else "Se necesita permiso de instalación"
        }
    }
    override fun onDestroy(){scope.cancel();super.onDestroy()}
}
