package one.tv

import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.drop
import one.tv.domain.models.*
import one.tv.system.preferences.OnePreferences
import one.tv.ui.components.*
import one.tv.ui.theme.*
import java.util.Date
import java.text.SimpleDateFormat
import java.util.Locale

internal object GuideRefreshUi {
    fun suggestedUrl(name:String):String {
        val normalized=java.text.Normalizer.normalize(name,java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT)
        return if(normalized.contains("sincroguia"))"https://raw.githubusercontent.com/Ayanabyte/OneTV-EPG/main/output/epg.xml.gz" else ""
    }
}

internal object SourceLabels { @JvmField val names=arrayOf("Televisión IPTV","Radio IPTV","EPG") }

class SourceScreen:ComponentActivity(){
    private val repo by lazy { CatalogRepository(applicationContext) }
    private val actions by lazy { SourceActions(repo) }
    private val prefs by lazy { OnePreferences.sources(this) }
    private val model by viewModels<PanelState>()
    private val kind by lazy { intent.getIntExtra("section",0).coerceIn(0,2) }
    private var form by mutableStateOf<Form?>(null)
    private var qr by mutableStateOf<Bitmap?>(null)
    private var transfer:Transfer?=null
    private var qrJob:Job?=null
    private var loadJob:Job?=null
    private var pendingId=""
    private var pendingName=""
    private val stack=ArrayDeque<Pair<suspend ()->Panel,Int>>()
    private var route:suspend ()->Panel={root()}

    private val picker=registerForActivityResult(ActivityResultContracts.OpenDocument()){ uri ->
        if(uri!=null){
            runCatching { contentResolver.takePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            save(pendingId,pendingName,uri.toString())
        }
    }

    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        pendingId=state?.getString("id").orEmpty()
        pendingName=state?.getString("name").orEmpty()
        setContent {
            OneTheme {
                val panel by model.panel.collectAsStateWithLifecycle()
                val editor=form
                BackHandler { if(editor!=null)form=null else back() }
                if(editor==null){
                    PanelList(panel.copy(focus=model.cursor),Modifier.fillMaxSize().background(Color.Black).padding(Margin,24.dp),
                        onFocus={model.cursor=it},onLeft={back()})
                } else {
                    Column(Modifier.fillMaxSize().background(Color.Black).padding(56.dp,38.dp)){
                        Label(editor.title,24,Paper,true)
                        Spacer(Modifier.height(18.dp))
                        EditFields(editor){form=null}
                    }
                }
                qr?.let { image ->
                    Sheet(SourceLabels.names[kind],::closeQr){
                        Label("Red privada · HTTP sin cifrar · 5 minutos",14,Muted)
                        Image(image.asImageBitmap(),"QR de importación",Modifier.size(260.dp).align(Alignment.CenterHorizontally))
                        Target(Modifier.fillMaxWidth().height(42.dp),::closeQr){ink,_->Label("Cancelar",16,ink)}
                    }
                }
            }
        }
        render(0)
        if(kind==2) lifecycleScope.launch {
            ManualGuideRefresh.running.drop(1).collect {
                loadJob?.join()
                render()
            }
        }
    }
    override fun onSaveInstanceState(out:Bundle){
        out.putString("id",pendingId);out.putString("name",pendingName)
        super.onSaveInstanceState(out)
    }
    override fun onStop(){closeQr();super.onStop()}
    override fun onDestroy(){model.reset();super.onDestroy()}
    private fun toast(msg:String)=Toast.makeText(this,msg,Toast.LENGTH_LONG).show()
    private fun render(index:Int=model.cursor,operation:suspend ()->Unit={}){
        loadJob?.cancel()
        loadJob=lifecycleScope.launch {
            val current=route
            val progress=launch { delay(250);model.show(SourceLabels.names[kind],emptyList(),busy=true) }
            try{
                operation()
                val next=current()
                ensureActive()
                model.show(next.title,next.options,index,next.message)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                model.show("No se pudo completar",listOf(Option("Volver"){back()},Option("Recargar"){render(0)}),
                    message="Comprueba el formato, la conexión y los permisos del archivo.")
            }finally{progress.cancel()}
        }
    }
    private fun open(next:suspend ()->Panel){
        stack.addLast(route to model.cursor)
        route=next
        render(0)
    }
    private fun back(){
        val parent=stack.removeLastOrNull()
        if(parent==null)finish() else { route=parent.first;render(parent.second) }
    }
    private fun option(label:String,desc:String="",next:suspend ()->Panel)=Option(label,desc,submenu=true){open(next)}
    private fun toggle(title:String,key:String):Option{
        val value=prefs.getBoolean(key,true)
        return Option(title,checked=value){prefs.edit().putBoolean(key,!value).apply();render()}
    }
    private fun choose(title:String,items:List<String>,select:(Int)->Unit){
        open { Panel(title,items.mapIndexed { i,name->Option(name){back();select(i)} }) }
    }
    private fun input(label:String,secret:Boolean=false,initial:String="",accept:(String)->Unit){
        form=Form(label,listOf(if(secret)"URL HTTP o HTTPS" else "Nombre"),if(secret)setOf(0) else emptySet(),initial){ fields->
            val v=fields[0].trim()
            if(v.isEmpty() || (if(secret)!v.matches(Regex("""https?://\S+""")) else "://" in v))"Valor incorrecto"
            else { lifecycleScope.launch { yield();accept(v) };null }
        }
    }
    private fun url(id:String,name:String,initial:String="")=input("URL",true,initial){save(id,name,it)}
    private fun file(id:String,name:String){
        pendingId=id;pendingName=name
        try{picker.launch(arrayOf("*/*"))}catch(e:android.content.ActivityNotFoundException){toast("Usa QR o URL en este televisor")}
    }
    private fun save(id:String,name:String,url:String)=render {
        actions.save(kind,id,name,url)
        toast("Fuente actualizada")
    }
    private suspend fun root():Panel{
        val sources=repo.sources(kind)
        return Panel(SourceLabels.names[kind],buildList {
            add(Option("Añadir mediante QR"){startQr()})
            add(Option("Añadir URL"){input("Nueva fuente"){url("",it)}})
            add(Option("Añadir archivo"){input("Nueva fuente"){file("",it)}})
            if(kind==2){
                if(sources.none { it.url==NativeGuideStore.URL })
                    add(Option("Añadir EPG nativo (DVB-T/T2)"){render { actions.addNative();toast("Sintoniza un canal TDT para recibir su guía") }})
                add(option("Configuración EPG TDT"){Panel("EPG TDT",listOf(
                    guideChoice("tdt",0,actions.ranked(2,0)),
                    guideChoice("tdt",2,actions.ranked(2,2)),
                    guideChoice("tdt",4,actions.ranked(2,4)),
                    toggle("Completar programación con otras fuentes","fillprogramtdt"),
                    toggle("Completar imágenes con otras fuentes","filltdt")
                ))})
                add(option("Miniaturas de programas"){images()})
                Catalog.fields.forEachIndexed { field,title->add(option("Prioridad · $title"){rank(field)}) }
            }else add(option("Prioridad de listas"){rank(-1)})
            for(s in sources){
                val enabled=prefs.getBoolean("on"+s.id,true)
                val refreshing=kind==2 && s.id in ManualGuideRefresh.running.value
                val status=if(!enabled)"Desactivada" else if(refreshing)"Actualizando…" else s.status
                if(kind==2){
                    val origin=if(s.url.isBlank())" · Sin URL" else ""
                    val date=if(s.stamp>0)" · "+SimpleDateFormat("dd/MM HH:mm",Locale("es","ES")).format(Date(s.stamp)) else ""
                    add(Option(s.name,status+origin+date,submenu=true,
                        rightLabel=if(refreshing)"Actualizando…" else "Actualizar",
                        right={ if(!refreshing)refreshGuide(s.id,s.name,s.url) }){open { detail(s.id) }})
                }else add(option(s.name,status+(if(s.stamp>0)" · "+Date(s.stamp) else "")){ detail(s.id) })
            }
        })
    }
    private fun refreshGuide(id:String,name:String,address:String){
        if(id in ManualGuideRefresh.running.value)return
        when {
            address==NativeGuideStore.URL -> {
                if(!prefs.getBoolean("on"+id,true))toast("Activa el EPG nativo para recibir programación")
                else {
                    ManualGuideRefresh.enqueueNative(this,id)
                    toast("Consultando la programación TDT disponible")
                }
            }
            address.isBlank() -> choose("Actualizar "+name,listOf("Introducir URL","Importar archivo actualizado")){ i ->
                if(i==0)url(id,name,GuideRefreshUi.suggestedUrl(name)) else file(id,name)
            }
            else -> ManualGuideRefresh.enqueue(this,id,address)
        }
    }
    private suspend fun detail(id:String):Panel {
        val s=repo.sources(kind).first { it.id==id }
        val guides=if(kind==0)listOf(0,2,4).associateWith { actions.ranked(2,it) } else emptyMap()
        return Panel(s.name,buildList {
            add(toggle("Activada","on$id"))
            if(kind==2){
                val refreshing=id in ManualGuideRefresh.running.value
                add(Option(if(refreshing)"Actualizando en segundo plano" else "Actualizar ahora",
                    if(s.url.isBlank())"Archivo importado · añade una URL para hacerlo automáticamente" else "",
                    action={if(!refreshing)refreshGuide(id,s.name,s.url)}))
            }
            if(s.url==NativeGuideStore.URL){
                add(Option("Actualización automática","Al sintonizar · cada 10 min",action={
                    toast("ONE.tv recoge y guarda el EPG del canal TDT sintonizado. Cambia de canal para cargar otra guía.")
                }))
                add(option("Canales recibidos"){ stations(id){toast(it.name)} })
            }else if(s.url.isNotBlank()){
                if(kind!=2)add(Option("Actualizar ahora",action={save(id,s.name,s.url)}))
                val hours=listOf(0,1,6,12,24,48)
                val labels=hours.map { if(it==0)"Manual" else "$it h" }
                val current=hours.indexOf(prefs.getInt("hours$id",24))
                add(Option("Actualización automática",labels.getOrNull(current).orEmpty()){
                    choose("Intervalo",labels){prefs.edit().putInt("hours$id",hours[it]).apply();render()}
                })
            }
            add(Option("Cambiar nombre"){input("Cambiar nombre",initial=s.name){render { actions.rename(id,it) }}})
            if(s.url!=NativeGuideStore.URL){
                add(Option("Sustituir por URL"){url(id,s.name)})
                add(Option("Sustituir por archivo"){file(id,s.name)})
            }
            if(kind==2)Catalog.fields.forEachIndexed { i,title->
                if(s.url!=NativeGuideStore.URL || i<2)add(toggle(title,"$i/$id"))
            }
            if(kind==0){
                guides.forEach { (field,available)->add(guideChoice(id,field,available)) }
                add(toggle("Completar con otras fuentes","fill$id"))
                add(toggle("Asignar automáticamente","auto$id"))
                if(s.embedded.matches(Regex("""https?://\S+""")))add(Option("Usar EPG incluido"){
                    render { actions.embedded(id,s.name,s.embedded) }
                })
                add(option("Canales y asignación EPG"){stations(id){channel->open { mappings(id,channel) }}})
            }
            if(kind==1)add(option("Emisoras"){stations(id){toast(it.name)}})
            add(Option("Eliminar"){choose("¿Eliminar "+s.name+"?",listOf("Cancelar","Eliminar")){
                if(it==1){back();render { actions.delete(id) }}
            }})
        })
    }
    private suspend fun stations(id:String,select:(Station)->Unit):Panel{
        val stations=repo.stations(id)
        return Panel("Seleccionar canal",stations.map { station->Option(station.name,station.id){select(station)} },
            message=if(stations.isEmpty())"Sin canales" else "")
    }
    private suspend fun mappings(id:String,ch:Station):Panel{
        val (title,all)=actions.associations(id,ch.columns())
        return Panel(ch.name+" · "+title,all.map { (source,name)->Option(name,submenu=true){
            val key="map/$id/$source/${ch.id}"
            choose("Asignación",listOf("Automática","Manual","Sin asociación")){i->
                if(i==1)open { stations(source){prefs.edit().putString(key,it.id).apply();back()} }
                else {prefs.edit().putString(key,if(i==0)"" else "-").apply();render()}
            }
        } },message=if(all.isEmpty())"Añade una guía EPG activa" else "")
    }
    private suspend fun rank(field:Int):Panel{
        val entries=actions.ranked(kind,field)
        return Panel("Prioridad · Selecciona para mover",entries.mapIndexed { i,pair->
            Option("${i+1} · ${pair.second}"){
                choose(pair.second,listOf("Subir","Bajar")){ direction->
                    val pos=i+if(direction==0)-1 else 1
                    if(pos in entries.indices){
                        val ids=entries.map { it.first }.toMutableList()
                        java.util.Collections.swap(ids,i,pos)
                        prefs.edit().putString("${kind}rank$field",ids.joinToString(",")).apply()
                        render(pos)
                    }
                }
            }
        },message=if(entries.isEmpty())"Sin fuentes activas para este apartado" else "")
    }
    private fun guideChoice(id:String,field:Int,available:List<Pair<String,String>>):Option{
        val title=when(field){0 -> "EPG principal";2 -> "EPG para póster";else -> "EPG para fanart"}
        val key=(when(field){0 -> "guide";2 -> "thumb";else -> "fanart"})+id
        val values=listOf("" to "Automático","-" to (if(field==0)"Sin EPG" else "Desactivado"))+available
        val value=values.firstOrNull { it.first==prefs.getString(key,"") }?.second?:"No disponible"
        return Option(title,value,submenu=true){
            choose(title,values.map { it.second }){prefs.edit().putString(key,values[it].first).apply();render()}
        }
    }
    private suspend fun images():Panel{
        val wide=prefs.getString("epg_artwork","poster")=="fanart"
        return Panel("Imágenes de programas",listOf(toggle("Activadas","images"),toggle("Live TV","live"),
            toggle("Guía EPG","epg"),
            Option("Imagen en la guía EPG",if(wide)"Fanart (horizontal)" else "Póster (vertical)",submenu=true){
                choose("Imagen en la guía EPG",listOf("Póster (vertical)","Fanart (horizontal)")){
                    prefs.edit().putString("epg_artwork",if(it==1)"fanart" else "poster").apply();render()
                }
            },
            option("Fuentes de imágenes TDT"){Panel("Imágenes TDT",listOf(
                guideChoice("tdt",2,actions.ranked(2,2)),
                guideChoice("tdt",4,actions.ranked(2,4)),
                toggle("Completar con otras fuentes","filltdt")
            ))},
            toggle("Información del reproductor","player"),
            toggle("Usar logotipo si falta la miniatura","fallback"),toggle("Guardar en caché","cache"),
            Option("Limpiar caché"){render { one.tv.data.cache.ImageStore.clear(applicationContext);toast("Caché vaciada") }}))
    }
    private fun closeQr(){
        qrJob?.cancel();qrJob=null
        transfer?.close();transfer=null;qr=null
    }
    private fun startQr(){
        closeQr()
        qrJob=lifecycleScope.launch {
            try{
                val db=withContext(Dispatchers.IO){repo.store}
                withContext(Dispatchers.IO){
                        val server=Transfer()
                        try {
                            val code=server.code()
                            withContext(Dispatchers.Main){transfer=server;qr=code}
                            server.serve(db,kind){
                                runOnUiThread { if(transfer===server){toast("Importación correcta");render()} }
                            }
                        } finally {server.close()}
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){toast("Comprueba la red local")}
            finally { if(qrJob===coroutineContext[Job]){qr=null;transfer=null} }
        }
    }
}

