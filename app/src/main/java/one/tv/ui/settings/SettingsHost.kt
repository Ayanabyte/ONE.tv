package one.tv

import android.content.*
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import one.tv.data.logos.*
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*
import one.tv.ui.components.*
import one.tv.ui.theme.*
import one.tv.SourceCatalog.Kind
import one.tv.Channels.Service
import java.util.function.BiConsumer
import java.util.function.Consumer

internal class SettingsHost(
    val host:androidx.activity.ComponentActivity,val prefs:SharedPreferences,val exit:Runnable,val reload:Runnable,
    val sources:SourceCatalog,val pick:Consumer<Kind>,val selection:TdtSelection,val applyTdt:Runnable,
    val assign:BiConsumer<Kind,Consumer<EpgMatcher.Result>>
) {
    private val categories=listOf("Menú superior","Contenido de Inicio","Apariencia","Al encender","Fuentes","Sistema")
    private val model=PanelState()
    private val assetCatalog by lazy { AssetCatalog(host) }
    private var category by mutableIntStateOf(0)
    private var expanded by mutableStateOf(false)
    private var form by mutableStateOf<Form?>(null)
    private val tmdb by lazy { TmdbSettings(host) }
    private var tmdbQr by mutableStateOf<Bitmap?>(null)
    private var tmdbTransfer:Transfer?=null
    private var tmdbQrJob:Job?=null
    private var tmdbPending by mutableStateOf<String?>(null)
    private val history=ArrayDeque<Pair<()->Unit,Int>>()
    private var rebuild:()->Unit={section()}
    private var restore:Int?=null
    private var scan:Service?=null
    private var terrestrial=listOf<Channels.Channel>()
    private var sourcePage:Kind?=null
    private var epoch=0
    private val job=SupervisorJob(host.lifecycleScope.coroutineContext[Job])
    private val scope=CoroutineScope(job+Dispatchers.Main.immediate)

    fun view():View=ComposeView(host).apply {
        setContent {
            OneTheme {
                val panel by model.panel.collectAsStateWithLifecycle()
                DisposableEffect(Unit){
                    val observer=LifecycleEventObserver { _,event ->
                        if(event==Lifecycle.Event.ON_STOP){closeTmdbQr();tmdbPending=null}
                    }
                    host.lifecycle.addObserver(observer)
                    onDispose { host.lifecycle.removeObserver(observer);closeTmdbQr();tmdbPending=null;job.cancel() }
                }
                Row(Modifier.fillMaxSize().background(Color.Black).padding(Margin,26.dp)){
                    if(!expanded){
                        val sidebar=remember { Panel("Ajustes",categories.mapIndexed { i,title ->
                            Option(title,submenu=true){ category=i;openFocusedPanel() }
                        },category) }
                        PanelList(sidebar,Modifier.width(262.dp).fillMaxHeight(),onFocus={
                            if(category!=it){category=it;section()}
                        })
                        Spacer(Modifier.width(22.dp))
                    }
                    PanelList(panel,Modifier.weight(1f).fillMaxHeight(),expanded,onFocus={model.cursor=it})
                }
                form?.let { EditSheet(it){form=null} }
                tmdbQr?.let { qr ->
                    Sheet("Introducir clave TMDB mediante QR",::closeTmdbQr){
                        Label("Escanea con el móvil. Solo red privada de confianza: HTTP local sin cifrar. 5 minutos.",14,Muted,false,4)
                        Image(qr.asImageBitmap(),"QR de configuración TMDB",Modifier.size(250.dp).align(Alignment.CenterHorizontally))
                        Target(Modifier.fillMaxWidth().height(44.dp),::closeTmdbQr){ink,_->Label("Cancelar",16,ink)}
                    }
                }
                if(tmdbPending!=null)Sheet("Clave TMDB recibida",{tmdbPending=null}){
                    Label("¿Guardar la clave recibida desde el móvil?",16,Paper)
                    Target(Modifier.fillMaxWidth().height(44.dp),{tmdbPending?.let { saveTmdb(it) };tmdbPending=null}){ink,_->Label("Confirmar",16,ink)}
                    Target(Modifier.fillMaxWidth().height(44.dp),{tmdbPending=null}){ink,_->Label("Cancelar",16,ink)}
                }
            }
        }
    }
    init { section() }
    fun openFocusedPanel():Boolean {
        if(!expanded){expanded=true;section();return true}
        val row=model.panel.value.options.getOrNull(model.cursor) ?: return true
        (row.right ?: row.action?.takeIf { row.submenu })?.invoke()
        return true
    }
    fun backPanel():Boolean {
        if(!expanded)return false
        epoch++
        scan=null
        sourcePage=null
        val last=history.removeLastOrNull()
        if(last==null){expanded=false;section()}
        else {rebuild=last.first;restore=last.second;rebuild()}
        return true
    }
    private fun page(title:String,options:List<Option>,at:Int=0,message:String="",previewUrl:String?=null){
        model.show(title,options,restore ?: at,message,previewUrl=previewUrl)
        restore=null
    }
    private fun enter(next:()->Unit) {
        history.addLast(rebuild to model.cursor)
        epoch++
        sourcePage=null
        rebuild=next
        next()
    }
    private fun link(title:String,detail:String="",next:()->Unit)=Option(title,detail,submenu=true){enter(next)}
    private fun refresh(at:Int=model.cursor){restore=at;rebuild()}
    private fun toast(msg:String)=Toast.makeText(host,msg,Toast.LENGTH_LONG).show()
    private fun section(){
        rebuild={section()}
        page(categories[category],when(category){
            0 -> listOf(link("Apartados visibles"){tabs(false)},link("Orden de apartados"){tabs(true)},
                choice("Alineación","alignment","Centrado","Izquierda"),toggle("Mostrar logo","logo"),toggle("Mostrar reloj","clock",false))
            1 -> listOf(toggle("Contenido destacado","featured"),toggle("Continuar viendo","continue"),toggle("Canales","channels"),
                choice("Orden de filas","rowOrder","Destacado primero","Canales primero"),
                choice("Tamaño del destacado","banner","Compacto","Grande","Sin banner"))
            2 -> listOf(link("Icono del launcher",LauncherIcon.current(host).label){icons()},
                Option("Opacidad del panel","Ajustar sobre el vídeo",submenu=true){
                    (host as? MainActivity)?.previewGuideOpacity()
                },
                choice("Acento","accent","Celeste","Blanco"),
                choice("Escala de texto","scale","100 %","80 %","90 %","110 %","120 %"),
                choice("Tamaño de tarjetas","cards","Mediano","Pequeño","Grande"),
                choice("Tamaño del menú","menuSize","Compacto","Normal"),
                choice("Indicador del menú","indicator","Línea","Fondo","Texto"),
                link("Restablecer Inicio"){
                    page("¿Restablecer Inicio?",listOf(Option("Cancelar"){backPanel()},Option("Restablecer"){
                        prefs.edit().clear().apply();backPanel()
                    }))
                })
            3 -> listOf(choice("Abrir aplicación en","startup","Inicio","TV","Música","Películas","Series"))
            4 -> listOf(link("Canales","TDT e IPTV"){
                    page("Canales",listOf(link("TDT","DVB-T2"){terrestrial(Service.TV)},link("IPTV","M3U y Xtream Codes"){source(Kind.CHANNELS)}))
                },link("Radio"){source(Kind.RADIO)},link("EPG","TV y radio"){
                    page("EPG",listOf(link("EPG de TV"){source(Kind.EPG)},link("EPG de radio"){source(Kind.EPG_RADIO)}))
                },link("Logotipos de canales","EPG, listas IPTV y OneTV-Assets"){logoSettings()},
                link("Gestionar assets","Logos, iconos y variantes"){assetLibrary()},
                link("TMDB","Metadatos e imágenes"){tmdbPage()},
                link("Biblioteca local","USB y NAS"){source(Kind.LIBRARY)})
            else -> listOf(interactiveTv(),link("Créditos","Fuentes y atribuciones"){tmdbCredits()},Option("Actualizaciones","Versión y novedades",submenu=true){
                host.startActivity(Intent(host,UpdateActivity::class.java))
            })
        })
    }
    private fun tmdbCredits(){
        page("Créditos",listOf(
            Option("The Movie Database (TMDB)","themoviedb.org",
                previewUrl="https://www.themoviedb.org/assets/2/v4/logos/v2/blue_square_2-d537fb228cf3ded904ef09b136fe3fec72548ebc1fea3fbbd1ad9e36364db38b.svg"){
                toast("https://www.themoviedb.org")
            },Option("Volver"){backPanel()}
        ),message="This product uses the TMDB API but is not endorsed or certified by TMDB.")
    }
    private fun tmdbPage(){
        val has=tmdb.hasKey
        fun flag(label:String,key:String)=Option(label,checked=tmdb.on(key)){tmdb.set(key,!tmdb.on(key));refresh()}
        page("TMDB",buildList {
            add(Option("Activar TMDB",if(has)"Clave guardada" else "Añade una clave",checked=tmdb.enabled){
                if(has){tmdb.set("enabled",!tmdb.enabled);refresh()}else toast("Añade primero la clave API")
            })
            add(Option("Introducir clave manualmente",if(has)"••••••••" else "Sin configurar",submenu=true){
                form=Form("Clave API o token TMDB",listOf("Clave"),setOf(0)){values->
                    val key=values.first().trim()
                    if(!Tmdb.validCredential(key))"Formato de clave incorrecto"
                    else {saveTmdb(key);null}
                }
            })
            add(Option("Introducir clave mediante QR",submenu=true){startTmdbQr()})
            add(Option("Comprobar conexión"){ 
                val key=tmdb.credential()
                if(key==null)toast("Añade primero la clave API")
                else scope.launch {
                    toast(if(Tmdb.check(key))"Conexión TMDB correcta" else "No se pudo conectar: revisa la clave y la red")
                }
            })
            if(has)add(link("Eliminar clave"){
                page("¿Eliminar clave TMDB?",listOf(Option("Cancelar"){backPanel()},Option("Eliminar"){tmdb.remove();backPanel()}))
            })
            add(link("Idioma preferido",tmdb.language){
                page("Idioma TMDB",listOf("es-ES" to "Español (España)","ca-ES" to "Catalán","en-US" to "Inglés").map { (code,label)->
                    Option(label,checked=tmdb.language==code){tmdb.language(code);backPanel()}
                })
            })
            add(flag("Sinopsis","synopsis"))
            add(flag("Póster","poster"))
            add(flag("Fanart","fanart"))
            add(flag("Logos de películas y series","logo"))
            add(flag("Imágenes de episodios","still"))
            add(flag("Género, año y país","metadata"))
            add(flag("Reparto y directores","credits"))
            add(flag("Clasificación por edades (ES)","age"))
            add(flag("Valoraciones","score"))
        },message="Completa datos del EPG. This product uses the TMDB API but is not endorsed or certified by TMDB.")
    }
    private fun saveTmdb(value:String){
        if(tmdb.save(value)){refresh();toast("Clave TMDB guardada")}
        else toast("No se pudo guardar la clave")
    }
    private fun closeTmdbQr(){
        tmdbTransfer?.close();tmdbTransfer=null
        tmdbQrJob?.cancel();tmdbQrJob=null;tmdbQr=null
    }
    private fun startTmdbQr(){
        closeTmdbQr()
        tmdbQrJob=scope.launch {
            try{
                withContext(Dispatchers.IO){
                    val server=Transfer()
                    try{
                        val qr=server.code()
                        withContext(Dispatchers.Main){tmdbTransfer=server;tmdbQr=qr}
                        val value=server.serveCredential()
                        withContext(Dispatchers.Main){
                            if(tmdbTransfer===server){tmdbQr=null;tmdbTransfer=null;tmdbPending=value}
                        }
                    }finally{server.close()}
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){toast("No se pudo abrir QR. Comprueba la red local")}
            finally{if(tmdbQrJob===coroutineContext[Job]){tmdbQr=null;tmdbTransfer=null;tmdbQrJob=null}}
        }
    }

    private fun interactiveTv():Option {
        val settings=host.getSharedPreferences("playback",Context.MODE_PRIVATE)
        val enabled=settings.getBoolean("interactive_tv",true)
        return Option("LOVEStv y HbbTV","Servicios interactivos de los canales TDT",checked=enabled){
            settings.edit().putBoolean("interactive_tv",!enabled).apply()
            refresh()
        }
    }

    private fun logoSettings(){
        val repo=LogoRepository(host)
        val labels=mapOf(Origin.GUIDE to "EPG · XMLTV",Origin.PLAYLIST to "Lista IPTV · tvg-logo",
            Origin.ASSETS to "OneTV-Assets")
        val ordered=repo.order().filter { it in labels }
        val fallback=repo.fallbackEnabled
        page("Logotipos de canales",buildList {
            ordered.forEachIndexed { index,origin ->
                add(Option(labels.getValue(origin),when {
                    index==0 -> if(fallback)"Preferido" else "Único origen"
                    fallback -> "Prioridad ${index+1} · OK para poner primero"
                    else -> "OK para seleccionar"
                }){
                    repo.priority(listOf(Origin.MANUAL,Origin.CUSTOM,origin)+(ordered-origin))
                    refresh(0)
                })
            }
            add(Option("Usar otros orígenes si falta el logo",checked=fallback){
                repo.fallbackEnabled=!fallback
                refresh()
            })
        })
    }


    private fun assetCategoryName(category:String)=when(category){
        "canales" -> "Canales de TV"
        "radio" -> "Radios"
        "plataformas" -> "Plataformas"
        "productoras" -> "Productoras"
        "grupos-audiovisuales" -> "Grupos audiovisuales"
        "tecnicos" -> "Formatos y distintivos técnicos"
        "clasificaciones" -> "Clasificaciones"
        "idiomas" -> "Idiomas"
        "accesibilidad" -> "Accesibilidad"
        "servicios" -> "Servicios"
        else -> category.replace('-',' ')
    }

    private fun assetLibrary(){
        val entries=assetCatalog.entries()
        val deleted=assetCatalog.deletedPaths()
        val available=entries.filter { it.path !in deleted }
        page("Gestionar assets",buildList {
            add(Option("Buscar logo",submenu=true){assetSearch(null,false,"")})
            add(Option("Actualizar catálogo","OneTV-Assets"){refreshAssetCatalog()})
            add(link("Todos los assets","${available.size}"){assetList(null,false,"")})
            available.groupBy { it.category }.toSortedMap().forEach { (category,items) ->
                add(link(assetCategoryName(category),items.size.toString()){assetList(category,false,"")})
            }
            add(link("Eliminados",entries.count { it.path in deleted }.toString()){assetList(null,true,"")})
        })
    }

    private fun refreshAssetCatalog(){
        val token=++epoch
        model.show("Gestionar assets",listOf(Option("Volver"){backPanel()}),
            message="Consultando OneTV-Assets…",busy=true)
        scope.launch {
            val result=try {
                "Catálogo actualizado · ${assetCatalog.refresh()} archivos"
            }catch(e:CancellationException){throw e}
            catch(_:Exception){"No se pudo actualizar el catálogo. Se conserva la última lista."}
            if(token!=epoch)return@launch
            refresh(0)
            toast(result)
        }
    }

    private fun assetSearch(category:String?,deleted:Boolean,query:String){
        form=Form("Buscar logo",listOf("Nombre del logo"),initial=query){ values ->
            enter { assetList(category,deleted,values.first().trim()) }
            null
        }
    }

    private fun assetList(category:String?,deleted:Boolean,query:String){
        val removed=assetCatalog.deletedPaths()
        val needle=Catalog.norm(query)
        val items=assetCatalog.entries().filter { entry ->
            (category==null || entry.category==category) && ((entry.path in removed)==deleted) &&
                (needle.isBlank() || Catalog.norm(entry.label).contains(needle) ||
                    Catalog.norm(entry.path).contains(needle))
        }.sortedWith(compareBy<AssetEntry> { it.label.lowercase() }.thenBy { it.path })
        val title=when {
            deleted -> "Assets eliminados"
            category!=null -> assetCategoryName(category)
            else -> "Todos los assets"
        }
        page(title,buildList {
            add(Option("Buscar logo",query,submenu=true){assetSearch(category,deleted,query)})
            items.forEach { entry ->
                add(Option(entry.label,assetCategoryName(entry.category),submenu=true,
                    previewUrl=entry.previewUrl){enter { assetDetail(entry) }})
            }
            if(items.isEmpty())add(Option("Volver"){backPanel()})
        },message="${items.size} archivos · Fondo negro y fondo blanco")
    }

    private fun assetDetail(entry:AssetEntry){
        val deleted=entry.path in assetCatalog.deletedPaths()
        page(entry.label,listOf(
            if(deleted) Option("Restaurar logo"){
                assetCatalog.setDeleted(entry.path,false)
                backPanel()
                toast("Logo restaurado")
            }else link("Eliminar logo"){confirmAssetDeletion(entry)},
            Option("Volver"){backPanel()}
        ),message=entry.path,previewUrl=entry.previewUrl)
    }

    private fun confirmAssetDeletion(entry:AssetEntry){
        page("¿Eliminar este logo?",listOf(
            Option("Cancelar"){backPanel()},
            Option("Eliminar de One.tv"){
                assetCatalog.setDeleted(entry.path,true)
                backPanel()
                backPanel()
                toast("Logo eliminado")
            }
        ),message="Se retirará del catálogo y de los canales de este dispositivo.",
            previewUrl=entry.previewUrl)
    }

    private fun toggle(title:String,key:String,default:Boolean=true):Option {
        val checked=prefs.getBoolean(key,default)
        return Option(title,checked=checked){prefs.edit().putBoolean(key,!checked).apply();refresh()}
    }
    private fun choice(title:String,key:String,vararg choices:String):Option {
        val current=prefs.getString(key,choices.first()).orEmpty()
        return link(title,current){
            page(title,choices.map { value->Option(value,if(value==current)"Seleccionado" else ""){
                prefs.edit().putString(key,value).apply();backPanel()
            } },choices.indexOf(current))
        }
    }
    private fun tabs(reorder:Boolean){
        val order=prefs.getString("tabs","TV,Música,Películas,Series").orEmpty().split(",").toMutableList()
        page(if(reorder)"Orden de apartados" else "Apartados visibles",order.mapIndexed { i,tab->
            if(!reorder)toggle(tab,"tab.$tab") else Option(tab,if(i==0)"Primero" else "Mover a la izquierda"){
                if(i>0){
                    java.util.Collections.swap(order,i,i-1)
                    prefs.edit().putString("tabs",order.joinToString(",")).apply()
                    refresh(i-1)
                }
            }
        })
    }
    private fun icons(){
        val current=LauncherIcon.current(host)
        page("Icono del launcher",LauncherIcon.values().map { icon ->
            Option(icon.label,if(icon==current)"Seleccionado" else "",icon=icon.drawable){
                runCatching { icon.select(host) }.onSuccess { backPanel() }.onFailure { toast("No se pudo cambiar el icono") }
            }
        },current.ordinal)
    }
    fun updateTerrestrial(items:List<Channels.Channel>,loading:Boolean,error:String){
        terrestrial=items
        val service=scan ?: return
        if(loading)return
        scan=null
        if(error.isNotBlank()){
            page("Escaneo TDT",listOf(Option("Reintentar"){startScan(service)},Option("Volver"){backPanel()}),message=error)
        }else{
            val choices=selection.review(items,service)
            rebuild={review(service,choices)}
            rebuild()
        }
    }
    private fun terrestrial(service:Service){
        val radio=service==Service.RADIO
        val count=terrestrial.count { selection.type(it)==service && selection.includes(it) }
        page(if(radio)"Radios TDT" else "Canales TDT",listOf(
            link(if(radio)"Escanear radios TDT" else "Escanear canales TDT","$count seleccionados"){startScan(service)},
            link(if(radio)"Añadir desde canales TDT" else "Mover desde radios TDT",
                if(radio)"Clasificar como radio cualquier servicio TDT" else "Recuperar los servicios clasificados como radio"){
                val choices=selection.transferCandidates(terrestrial,service)
                rebuild={transferServices(service,choices)}
                rebuild()
            },
            Option("Volver"){backPanel()}))
    }
    private fun transferServices(target:Service,items:List<TdtSelection.Choice>){
        val radio=target==Service.RADIO
        val count=items.count { it.selected }
        page(if(radio)"Añadir canales a Radio TDT" else "Mover emisoras a TV",buildList {
            if(items.isNotEmpty())add(Option(if(radio)"Mover a Radio TDT" else "Mover a TV TDT","$count seleccionados"){
                if(count==0)toast("Selecciona al menos un servicio")
                else {
                    selection.transfer(target,items)
                    applyTdt.run()
                    toast(if(radio)"Canales añadidos a Radio TDT" else "Servicios añadidos a TV TDT")
                    backPanel()
                }
            })
            items.forEach { choice ->
                val origin=if(selection.type(choice.channel)==Service.TV)"TV" else "Radio"
                add(Option(choice.channel.label(),origin,checked=choice.selected){
                    choice.selected=!choice.selected;refresh()
                })
            }
            add(Option("Cancelar"){backPanel()})
        },message=if(items.isEmpty())"No hay servicios en la otra categoría. Escanea la TDT primero." else
            "Marca los servicios que quieras trasladar. Solo cambiarán los seleccionados.")
    }

    private fun startScan(service:Service){
        scan=service
        page("Escaneo TDT",listOf(Option("Cancelar"){backPanel()}),message="Leyendo la lista del televisor…")
        reload.run()
    }
    private fun review(service:Service,items:List<TdtSelection.Choice>){
        val count=items.count { it.selected }
        page(if(service==Service.TV)"Elegir canales TDT" else "Elegir emisoras TDT",buildList {
            if(items.isNotEmpty()){
                add(Option("Guardar selección","$count de ${items.size}"){
                    selection.save(service,items);applyTdt.run();backPanel()
                })
                add(Option(if(count==items.size)"Desmarcar todos" else "Marcar todos"){
                    items.forEach { it.selected=count!=items.size };refresh()
                })
            }
            items.forEach { choice ->
                val change:()->Unit={ enter {
                    page(choice.channel.label(),listOf(Service.TV,Service.RADIO).map { type ->
                        Option(if(type==Service.TV)"TV" else "Radio",checked=type==choice.service){
                            choice.service=type;backPanel()
                        }
                    },if(choice.service==Service.TV)0 else 1)
                } }
                add(Option(choice.channel.label(),if(choice.service==service)"" else choice.service.name,
                    checked=choice.selected,right=change){choice.selected=!choice.selected;refresh()})
            }
            add(Option("Cancelar"){backPanel()})
        },message=if(items.isEmpty())"No se encontraron servicios" else "OK marca · Derecha cambia el tipo")
    }
    fun refreshSources(kind:Kind){if(sourcePage==kind)refresh()}
    private fun network(id:Int)=host.startActivity(Intent(host,SourceScreen::class.java).putExtra("section",id))
    private fun source(kind:Kind){
        sourcePage=kind
        val entries=sources.list(kind)
        page(if(kind==Kind.CHANNELS)"IPTV" else kind.title,buildList {
            when(kind){
                Kind.CHANNELS -> {
                    add(Option("Listas IPTV","QR, URL o archivo",submenu=true){network(0)})
                    add(Option("Añadir Xtream Codes"){edit(kind,true)})
                }
                Kind.RADIO -> {
                    add(link("Radios TDT",terrestrial.count { selection.type(it)==Service.RADIO }.toString()){terrestrial(Service.RADIO)})
                    add(Option("Radio IPTV","QR, URL o archivo",submenu=true){network(1)})
                }
                Kind.EPG,Kind.EPG_RADIO -> {
                    if(kind==Kind.EPG)add(Option("EPG de IPTV","QR, URL o archivo",submenu=true){network(2)})
                    add(Option("Añadir XMLTV por URL"){edit(kind,false)})
                    add(Option("Elegir archivo XMLTV"){pick.accept(kind)})
                    if(entries.isNotEmpty())add(link("Comprobar asignación"){assignments(kind)})
                }
                Kind.LIBRARY -> {
                    add(Option("Elegir carpeta USB o local"){pick.accept(kind)})
                    add(Option("Añadir NAS por SMB"){edit(kind,false)})
                }
            }
            entries.forEachIndexed { i,item ->
                val type=when {
                    kind.isGuide -> "Prioridad "+(i+1)
                    item.isXtream -> "Xtream Codes"
                    item.isDocument -> if(kind==Kind.LIBRARY)"Carpeta" else "Archivo"
                    kind==Kind.LIBRARY -> "SMB"
                    else -> "URL"
                }
                add(link(item.name(),type){details(kind,item)})
            }
        })
    }
    private fun assignments(kind:Kind){
        val token=epoch
        page(kind.title,listOf(Option("Volver"){backPanel()}),message="Comprobando asignaciones…")
        assign.accept(kind){ result ->
            if(token==epoch && job.isActive)page(kind.title,buildList {
                add(Option("Volver"){backPanel()})
                result.matches().forEach { add(Option(it.channel(),it.guide()?:"Sin guía")) }
            },message=when{
                result.unavailable()>0 -> "Fuentes sin leer: "+result.unavailable()
                result.matches().isEmpty()->"No hay servicios sintonizados"
                else -> ""
            })
        }
    }
    private fun details(kind:Kind,item:SourceCatalog.Entry){
        val entries=sources.list(kind)
        val index=entries.indexOf(item)
        page(item.name(),buildList {
            add(Option("Volver"){backPanel()})
            if(kind.isGuide){
                for(dir in listOf(-1,1))if(index+dir in entries.indices){
                    add(Option(if(dir<0)"Subir prioridad" else "Bajar prioridad"){
                        sources.moveGuide(kind,item,dir)
                        val parent=history.removeLast()
                        history.addLast(parent.first to (parent.second+dir))
                        refresh()
                    })
                }
            }
            add(Option("Quitar fuente"){sources.remove(kind,item);backPanel()})
        })
    }
    private fun edit(kind:Kind,xtream:Boolean){
        val nas=kind==Kind.LIBRARY
        val labels=if(xtream)listOf("Nombre (opcional)","Servidor HTTP o HTTPS","Usuario","Contraseña")
            else listOf("Nombre (opcional)",if(nas)"smb://servidor/carpeta" else "URL XMLTV")
        form=Form(if(xtream)"Xtream Codes" else kind.title,labels,if(xtream)setOf(3) else setOf(1)){ values ->
            if(xtream && values.drop(1).any { it.isBlank() })"Completa los datos de acceso"
            else {
                scope.launch {
                    try {
                        val ok=withContext(Dispatchers.IO){
                            if(xtream){sources.addXtream(values[0],values[1],values[2],values[3]);true}
                            else sources.addLink(kind,values[0],values[1])
                        }
                        if(!ok)toast("La fuente ya está guardada")
                        refreshSources(kind)
                    } catch(e:CancellationException){throw e}
                    catch(e:Exception){toast("Comprueba la dirección y los datos de acceso")}
                }
                null
            }
        }
    }
}
