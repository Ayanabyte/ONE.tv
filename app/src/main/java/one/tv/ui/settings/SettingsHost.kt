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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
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
    private val categories=listOf("Fuentes","Televisión","EPG","Widgets","Menú superior","Apariencia","Al encender","Sistema","Acerca de")
    private val model=PanelState()
    private val assetCatalog by lazy { AssetCatalog(host) }
    private var category by mutableIntStateOf(0)
    private var expanded by mutableStateOf(false)
    private var form by mutableStateOf<Form?>(null)
    private val tmdb by lazy { TmdbSettings(host) }
    private val trakt by lazy { TraktSettings(host) }
    private val omdb by lazy { TmdbSettings(host,"omdb") }
    private val ratingsKey by lazy { TmdbSettings(host,"ratings") }
    private var qrGithub by mutableStateOf(false)
    private var qrTvdb by mutableStateOf(false)
    private var qrTvdbPin by mutableStateOf(false)
    private var qrOmdb by mutableStateOf(false)
    private var qrMdbList by mutableStateOf(false)
    private var qrRatings by mutableStateOf(false)
    private var qrTrakt by mutableStateOf(false)
    private var traktCode by mutableStateOf<TraktDeviceCode?>(null)
    private var traktActivationQr by mutableStateOf<Bitmap?>(null)
    private var traktLinkJob:Job?=null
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
                        if(event==Lifecycle.Event.ON_STOP){closeTmdbQr();tmdbPending=null;closeTraktLink()}
                    }
                    host.lifecycle.addObserver(observer)
                    onDispose { host.lifecycle.removeObserver(observer);closeTmdbQr();tmdbPending=null;closeTraktLink();job.cancel() }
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
                    Sheet(if(qrGithub)"Token de GitHub mediante QR" else if(qrTvdbPin)"PIN de TheTVDB mediante QR" else if(qrTvdb)"Clave API de TheTVDB mediante QR" else if(qrMdbList)"Clave de MDBList" else if(qrOmdb)"Clave de OMDb" else if(qrRatings)"Importar OneTV-Ratings" else if(qrTrakt)"Introducir Client ID de Trakt" else "Introducir clave TMDB mediante QR",::closeTmdbQr){
                        Label(if(qrGithub)"Escanea y pega el token específico de OneTV-Ratings (Contents: Read-only). Solo red privada de confianza: HTTP local sin cifrar. 5 minutos." else if(qrRatings)"Escanea y envía el ZIP de OneTV-Ratings sin descomprimir. Red privada, HTTP sin cifrar. 5 minutos." else if(qrTrakt)"Escanea y pega solo el Client ID público. No envíes el Client Secret ni el token. 5 minutos." else "Escanea con el móvil. Solo red privada de confianza: HTTP local sin cifrar. 5 minutos.",14,Muted,false,4)
                        Image(qr.asImageBitmap(),"QR de configuración",Modifier.size(250.dp).align(Alignment.CenterHorizontally))
                        val cancelFocus=remember { FocusRequester() }
                        LaunchedEffect(Unit){cancelFocus.requestFocus()}
                        Target(Modifier.fillMaxWidth().height(44.dp).focusRequester(cancelFocus),::closeTmdbQr){ink,_->Label("Cancelar",16,ink)}
                    }
                }
                if(tmdbPending!=null)Sheet(if(qrGithub)"Token de GitHub recibido" else if(qrTvdbPin)"PIN de TheTVDB recibido" else if(qrTvdb)"Clave de TheTVDB recibida" else if(qrMdbList)"Clave de MDBList recibida" else if(qrOmdb)"Clave de OMDb recibida" else if(qrTrakt)"Client ID de Trakt recibido" else "Clave TMDB recibida",{tmdbPending=null}){
                    Label(if(qrTrakt)"¿Guardar el identificador de Trakt recibido?" else if(qrTvdbPin)"¿Guardar el PIN recibido desde el móvil?" else "¿Guardar la clave recibida desde el móvil?",16,Paper)
                    val confirmFocus=remember { FocusRequester() }
                    val cancelFocus=remember { FocusRequester() }
                    LaunchedEffect(Unit){confirmFocus.requestFocus()}
                    Target(Modifier.fillMaxWidth().height(44.dp).focusRequester(confirmFocus).focusProperties { down=cancelFocus },{tmdbPending?.let { if(qrGithub){if(ratingsKey.save(it.trim())){refresh();updateRatings()}else toast("Token no válido")}else if(qrMdbList){toast(if(TmdbSettings(host,"mdblist").save(it))"MDBList guardado" else "Clave no válida");refresh()}else if(qrOmdb){toast(if(omdb.save(it))"OMDb guardado" else "Clave no válida");refresh()}else if(qrTvdb || qrTvdbPin){val db=TvdbSettings(host);val ok=if(qrTvdbPin)db.savePin(it) else db.saveKey(it);toast(if(ok)"Credencial TheTVDB guardada" else "Credencial no válida");refresh()}else if(qrTrakt)saveTraktId(it) else saveTmdb(it) };tmdbPending=null}){ink,_->Label("Confirmar",16,ink)}
                    Target(Modifier.fillMaxWidth().height(44.dp).focusRequester(cancelFocus).focusProperties { up=confirmFocus },{tmdbPending=null}){ink,_->Label("Cancelar",16,ink)}
                }
                traktCode?.let { device ->
                    Sheet("Vincular cuenta Trakt.tv",::closeTraktLink){
                        Label("Abre desde el móvil e introduce este código:",14,Muted)
                        Label(device.user,32,Paper,true)
                        Label(device.verification,14,Paper,false,2)
                        traktActivationQr?.let { qr ->
                            Image(qr.asImageBitmap(),"Activación oficial de Trakt",Modifier.size(200.dp).align(Alignment.CenterHorizontally))
                        }
                        Label("Esperando autorización en Trakt…",14,Muted)
                        Target(Modifier.fillMaxWidth().height(44.dp),::closeTraktLink){ink,_->Label("Cancelar",16,ink)}
                    }
                }
            }
        }
    }
    init { section() }
    fun openFocusedPanel():Boolean {
        if(!expanded){expanded=true;section();return true}
        val row=model.panel.value.options.getOrNull(model.cursor) ?: return true
        if(row.cancelMove!=null)return true
        (row.right ?: row.action?.takeIf { row.submenu })?.invoke()
        return true
    }
    fun backPanel():Boolean {
        if(!expanded)return false
        model.panel.value.options.getOrNull(model.cursor)?.cancelMove?.let { it();return true }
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
    private fun <T> reorder(title:String,items:List<T>,label:(T)->String,save:(List<T>)->Unit){
        val editor=ReorderPanel(title,items,label,save){ panel ->
            page(panel.title,panel.options,panel.focus,panel.message)
        }
        val panel=editor.panel()
        page(panel.title,panel.options,panel.focus,panel.message)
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
        page(categories[category],when(categories[category]){
            "Menú superior" -> listOf(link("Apartados visibles"){tabs(false)},link("Orden de apartados"){tabs(true)},
                choice("Alineación","alignment","Centrado","Izquierda"),toggle("Mostrar logo","logo"),toggle("Mostrar reloj","clock",true))
            "Televisión" -> listOf(
                choice("Vista de TV","tv.layout","Widgets ligeros","Lista de canales"),
                interactiveTv()
            )
            "EPG" -> listOf(
                choice("Diseño de la guía","guideDesign","Clásica","Cinematográfica"),
                Option("Opacidad del panel","Ajustar sobre el vídeo",submenu=true){
                    (host as? MainActivity)?.previewGuideOpacity()
                }
            )
            "Widgets" -> listOf(
                Option("Mostrar último canal",checked=TvWidgetSettings.enabled(prefs,TvWidget.LIVE)){
                    prefs.edit().putBoolean("tv.widget.LIVE",!TvWidgetSettings.enabled(prefs,TvWidget.LIVE)).apply();refresh()
                },
                toggle("Mostrar imágenes en widgets","tv.widget.images",true),
                link("Personalizar widgets"){widgetsPage()},
                link("Restablecer widgets"){page("¿Restablecer widgets?",listOf(
                    Option("Cancelar"){backPanel()},Option("Restablecer"){TvWidgetSettings.reset(prefs);backPanel()}))}
            )
            "Apariencia" -> listOf(link("Icono del launcher",LauncherIcon.current(host).label){icons()},
                choice("Acento","accent","Amarillo","Celeste","Blanco"),
                choice("Escala de texto","scale","100 %","80 %","90 %","110 %","120 %"),
                choice("Tamaño de tarjetas","cards","Mediano","Pequeño","Grande"),
                choice("Tamaño del menú","menuSize","Compacto","Normal"),
                choice("Indicador del menú","indicator","Línea","Fondo","Texto"),
                link("Restablecer menú"){
                    page("¿Restablecer menú?",listOf(Option("Cancelar"){backPanel()},Option("Restablecer"){
                        prefs.edit().clear().apply();backPanel()
                    }))
                })
            "Al encender" -> listOf(Option("Abrir aplicación en","TV"))
            "Fuentes" -> listOf(
                link("Televisión","TDT e IPTV"){
                    page("Televisión",listOf(link("TDT","DVB-T2"){terrestrial(Service.TV)},link("IPTV","M3U y Xtream Codes"){source(Kind.CHANNELS)}))
                },link("Radio","TDT e IPTV"){source(Kind.RADIO)},
                link("Guía de programación","XMLTV y EPG nativo"){
                    page("Guía de programación",listOf(link("EPG de TV"){source(Kind.EPG)},link("EPG de radio"){source(Kind.EPG_RADIO)}))
                },
                link("Proveedores de metadatos","TheTVDB, TMDB, Trakt, OMDb y MDBList"){
                    page("Proveedores de metadatos",listOf(
                        link("TheTVDB","Imágenes y sinopsis de series, películas y capítulos"){tvdbPage()},
                        link("TMDB","Metadatos e imágenes"){tmdbPage()},
                        link("Trakt.tv","Metadatos, imágenes y cuenta"){traktPage()},
                        link("OMDb","IMDb, Rotten Tomatoes y Metacritic"){omdbPage()},
                        link("MDBList","Tomatometer y Popcornmeter · clave personal"){mdbListPage()}
                    ))
                },
                link("Imágenes de contenidos","Póster, fanart, episodios y logos"){
                    page("Imágenes de contenidos",listOf(
                        link("Prioridad de imágenes","EPG, TMDB, Trakt, TheTVDB y base local"){artworkPriorityPage()},
                        link("Diagnóstico de imágenes TV"){artworkDiagnosticsPage()}
                    ))
                },
                link("Prioridad de metadatos","Origen de cada dato"){metadataPriorityPage()},
                link("Clasificaciones y niveles",if(Ratings.installed(host))"OneTV-Ratings activo" else "Avisos XMLTV · Importar por QR"){
                    page("Clasificaciones y niveles",listOf(
                        Option("Diagnóstico de OneTV-Ratings"){ratingsDiagnostics()},
                        Option("Introducir token mediante QR"){startTmdbQr(forGithub=true)},
                        Option("Introducir token manualmente",if(ratingsKey.hasKey)"Guardado" else "OneTV-Ratings · Contents: Read-only"){
                            form=Form("Token de acceso específico",listOf("github_pat_…"),setOf(0)){values->
                                if(!ratingsKey.save(values.first().trim()))"Usa un token específico de solo lectura"
                                else {refresh();updateRatings();null}
                            }
                        },
                        Option("Actualizar ahora",OnlineRatings.status(host)){updateRatings()},
                        Option("Actualizar cada 23 h",checked=OnlineRatings.automatic(host)){OnlineRatings.toggle(host);refresh()},
                        Option("Eliminar token"){ratingsKey.remove();refresh()},
                        Option("Importar ZIP por QR","OneTV-Ratings v1 o v2"){startTmdbQr(ratings=true)},
                        Option("Volver"){backPanel()}
                    ),message="Los niveles van de 0 a 3. Sin datos indica intensidad desconocida. La base local se consulta por programa, sin aplicar niveles de serie a capítulos.")
                },
                link("Logotipos de canales","EPG, listas IPTV y OneTV-Assets"){
                    page("Logotipos de canales",listOf(
                        link("Prioridad de logos"){logoSettings()},
                        link("Gestionar assets","Logos, iconos y variantes"){assetLibrary()}
                    ))
                },
                link("Biblioteca local","USB y NAS"){source(Kind.LIBRARY)})
            "Sistema" -> listOf(Option("Actualizaciones","Versión y novedades",submenu=true){
                host.startActivity(Intent(host,UpdateActivity::class.java))
            })
            else -> listOf(link("Créditos","Fuentes y atribuciones"){tmdbCredits()})
        })
    }
    private fun ratingsDiagnostics(){
        val prefs=host.getSharedPreferences("ratings_sync",0)
        scope.launch {
            val stats=Ratings.stats(host)
            if(host.isFinishing || host.isDestroyed)return@launch
            val trace=prefs.getBoolean("trace",false)
            android.app.AlertDialog.Builder(host).setTitle("OneTV-Ratings")
                .setMessage(stats+"\n"+OnlineRatings.status(host)+"\n\nÚltima película · EPG cinematográfica\n"+Ratings.lastMovie)
                .setPositiveButton("Cerrar",null)
                .setNeutralButton(if(trace)"Desactivar registro" else "Registrar en OneRatings"){_,_->
                    prefs.edit().putBoolean("trace",!trace).apply()
                    toast(if(trace)"Registro desactivado" else "Registro de títulos activado en Logcat")
                }
                .setNegativeButton("Buscar película"){_,_->
                    form=Form("Buscar película",listOf("Título","Año (opcional)")){ values ->
                        val title=values.first().trim()
                        val year=values.getOrNull(1).orEmpty().trim()
                        if(title.isEmpty() || (year.isNotEmpty() && !year.matches(Regex("[0-9]{4}"))))"Revisa el título y el año"
                        else {
                            scope.launch {
                                val p=GridProgramme(0,0,title,"","","","","","","",genre="Cine",year=year)
                                val local=Ratings.resolve(host,p,null,null)
                                val t=if(local.levels.isEmpty() && tmdb.enabled)Tmdb.lookup(host,p) else null
                                val k=if(local.levels.isEmpty() && trakt.enabled)Trakt.lookup(host,p,t) else null
                                val m=if(t==null && k==null)local else Ratings.resolve(host,p,t,k)
                                if(!host.isFinishing && !host.isDestroyed)android.app.AlertDialog.Builder(host)
                                    .setTitle("Consulta de película").setMessage(Ratings.report(host,p,m,t,k,false))
                                    .setPositiveButton("Cerrar",null).show()
                            }
                            null
                        }
                    }
                }.show()
        }
    }
    private fun updateRatings(){
        scope.launch { toast("Comprobando OneTV-Ratings…");toast(OnlineRatings.sync(host));refresh() }
    }
    private fun omdbPage(){
        page("OMDb",listOf(
            Option("Activar OMDb",if(omdb.hasKey)"Clave guardada" else "Sin configurar",checked=omdb.enabled){
                if(omdb.hasKey){omdb.set("enabled",!omdb.enabled);refresh()}else toast("Añade la clave")
            },
            Option("Introducir clave mediante QR"){startTmdbQr(forOmdb=true)},
            Option("Introducir clave manualmente"){
                form=Form("Clave OMDb",listOf("Clave"),setOf(0)){v->
                    if(omdb.save(v.first().trim())){refresh();null}else "Clave incorrecta"
                }
            },
            Option("Comprobar conexión"){scope.launch {
                toast(if(OnlineRatings.fetch(host,"tt0111161",true)=="OK")"OMDb conectado" else "Revisa clave, cuota y red")
            }},
            Option("Eliminar clave"){omdb.remove();refresh()},
            Option("Volver"){backPanel()}
        ),message="Datos de OMDb · CC BY-NC 4.0 · www.omdbapi.com. Puntuaciones disponibles por ID de IMDb, en caché 23 h.")
    }
    private fun mdbListPage(){
        val settings=TmdbSettings(host,"mdblist")
        page("MDBList",listOf(
            Option("Activar MDBList",if(settings.hasKey)"Clave personal guardada" else "Sin configurar",checked=settings.enabled){
                if(settings.hasKey){settings.set("enabled",!settings.enabled);refresh()}else toast("Añade tu clave personal")
            },
            Option("Introducir clave mediante QR"){startTmdbQr(forMdbList=true)},
            Option("Introducir clave manualmente"){
                form=Form("Clave personal MDBList",listOf("Clave"),setOf(0)){v->
                    if(settings.save(v.first().trim())){refresh();null}else "Clave incorrecta"
                }
            },
            Option("Comprobar conexión"){scope.launch {
                toast(if(OnlineRatings.fetchMdb(host,"tt0111161","movie",true)=="OK")"MDBList conectado" else "Revisa clave, cuota y red")
            }},
            Option("Eliminar clave"){settings.remove();refresh()},
            Option("Volver"){backPanel()}
        ),message="Datos de MDBList · mdblist.com. Uso personal y familiar con tu propia clave API. Consulta bajo demanda y caché de 48 horas.")
    }
    private fun tmdbCredits(){
        page("Créditos",listOf(
            Option("The Movie Database (TMDB)","themoviedb.org",
                previewUrl="https://www.themoviedb.org/assets/2/v4/logos/v2/blue_square_2-d537fb228cf3ded904ef09b136fe3fec72548ebc1fea3fbbd1ad9e36364db38b.svg"){
                toast("https://www.themoviedb.org")
            },Option("Trakt.tv","trakt.tv"){toast("https://trakt.tv")},link("TheTVDB.com","Datos e imágenes"){tvdbCredits()},Option("Volver"){backPanel()}
        ),message="This product uses the TMDB API but is not endorsed or certified by TMDB.")
    }
    private fun tvdbCredits(){
        page("Atribución TheTVDB",listOf(
            Option("TheTVDB.com",TVDB_HOME){openTvdbAttribution(host)},
            Option("Información de la API",TVDB_API_INFO){openTvdbAttribution(host,TVDB_API_INFO)},
            Option("Volver"){backPanel()}
        ),message="Datos e imágenes proporcionados por TheTVDB.com.")
    }
    private fun tvdbPage(){
        val settings=TvdbSettings(host)
        page("TheTVDB",buildList {
            add(Option("Activar TheTVDB",if(settings.hasKey)"Clave guardada" else "Añade la clave API del proyecto",checked=settings.enabled){
                if(settings.hasKey){settings.enable(!settings.enabled);refresh()}else toast("Añade primero la clave API")
            })
            add(Option("Clave API v4",if(settings.hasKey)"••••••••" else "Sin configurar",submenu=true){
                form=Form("Clave API de TheTVDB",listOf("Clave"),setOf(0)){values->
                    if(settings.saveKey(values.first())){refresh();null}else "No se pudo guardar la clave"
                }
            })
            add(Option("Introducir clave API mediante QR",submenu=true){startTmdbQr(forTvdb=true)})
            add(Option("PIN de suscriptor (si se requiere)",if(settings.hasPin)"••••••••" else "Opcional",submenu=true){
                form=Form("PIN de TheTVDB",listOf("PIN"),setOf(0)){values->
                    if(settings.savePin(values.first())){refresh();null}else "PIN incorrecto"
                }
            })
            add(Option("Introducir PIN mediante QR",submenu=true){startTmdbQr(forTvdbPin=true)})
            if(settings.hasPin)add(Option("Eliminar PIN"){settings.removePin();refresh()})
            if(settings.hasKey)add(Option("Comprobar conexión"){
                scope.launch { toast(if(TvdbArtwork.check(host))"Conexión TheTVDB correcta" else "No se pudo conectar: revisa la clave, PIN y red") }
            })
            add(Option("Sinopsis y datos de episodios","Español primero; inglés si no existe traducción",checked=settings.metadataEnabled){
                settings.metadata(!settings.metadataEnabled);refresh()
            })
            add(Option("Preferir imagen exacta del episodio", "Antes de imágenes generales; se respeta la opción de completar imágenes", checked=settings.preferEpisode){
                settings.prefer(!settings.preferEpisode);refresh()
            })
            add(link("TheTVDB.com","Información de API y atribución"){tvdbCredits()})
            if(settings.hasKey)add(link("Eliminar credenciales"){
                page("¿Eliminar credenciales de TheTVDB?",listOf(Option("Cancelar"){backPanel()},Option("Eliminar"){settings.remove();backPanel()}))
            })
        },message="Fuente opcional para todos los canales de TV. Metadatos e imágenes de películas, series y episodios proporcionados por TheTVDB.com. Requiere una clave de proyecto y, según la licencia, PIN de suscriptor.")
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
    private fun startTmdbQr(forTrakt:Boolean=false,ratings:Boolean=false,forOmdb:Boolean=false,forGithub:Boolean=false,forTvdb:Boolean=false,forTvdbPin:Boolean=false,forMdbList:Boolean=false){
        closeTmdbQr();tmdbPending=null;qrMdbList=forMdbList;qrTrakt=forTrakt;qrRatings=ratings;qrOmdb=forOmdb;qrGithub=forGithub;qrTvdb=forTvdb;qrTvdbPin=forTvdbPin
        tmdbQrJob=scope.launch {
            try{
                withContext(Dispatchers.IO){
                    val server=Transfer()
                    try{
                        val qr=server.code()
                        withContext(Dispatchers.Main){tmdbTransfer=server;tmdbQr=qr}
                        if(ratings){
                            var imported=false
                            server.serve(Catalog.open(host),0,{imported=true}){input->Ratings.install(host,input)}
                            withContext(Dispatchers.Main){
                                if(tmdbTransfer===server){
                                    toast(if(imported)"OneTV-Ratings instalado" else "Sesión finalizada")
                                    refresh()
                                }
                            }
                            return@withContext
                        }
                        val value=server.serveCredential(forTrakt,forOmdb,forGithub,forTvdb,forTvdbPin,forMdbList)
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

    private fun saveTraktId(value:String){
        if(trakt.saveId(value)){refresh();toast("Client ID de Trakt guardado")}
        else toast("No se pudo guardar el Client ID")
    }
    private fun traktPage(){
        val has=trakt.clientId.isNotBlank()
        val linked=trakt.tokens()!=null
        fun flag(label:String,key:String)=Option(label,checked=trakt.on(key)){trakt.set(key,!trakt.on(key));refresh()}
        page("Trakt.tv",buildList {
            add(Option("Activar Trakt",if(has)"Client ID guardado" else "Sin configurar",checked=trakt.enabled){
                if(has){trakt.set("enabled",!trakt.enabled);refresh()}else toast("Añade primero el Client ID")
            })
            add(Option("Introducir Client ID manualmente",if(has)"Configurado" else "Sin configurar",submenu=true){
                form=Form("Client ID de Trakt",listOf("Client ID")){values->
                    val id=values.first().trim()
                    if(!Trakt.validId(id))"Client ID incorrecto" else {saveTraktId(id);null}
                }
            })
            add(Option("Introducir Client ID mediante QR",submenu=true){startTmdbQr(true)})
            add(Option("Comprobar conexión"){ 
                val id=trakt.clientId
                if(id.isBlank())toast("Añade primero el Client ID") else scope.launch {
                    toast(if(Trakt.check(id))"Conexión Trakt correcta" else "No se pudo conectar: revisa el Client ID y la red")
                }
            })
            add(Option(if(linked)"Volver a vincular cuenta" else "Vincular cuenta",if(linked)"Cuenta vinculada" else "Código de activación",submenu=true){
                if(has)startTraktLink() else toast("Añade primero el Client ID")
            })
            if(linked)add(link("Desvincular cuenta"){
                page("¿Desvincular cuenta de Trakt?",listOf(Option("Cancelar"){backPanel()},Option("Desvincular"){
                    scope.launch {
                        val ok=Trakt.disconnect(trakt)
                        backPanel();toast(if(ok)"Cuenta desvinculada" else "Cuenta eliminada del televisor; no se pudo revocar en Trakt")
                    }
                }))
            })
            add(link("Idioma preferido",trakt.language){
                page("Idioma Trakt",listOf("es" to "Español","ca" to "Catalán","en" to "Inglés").map { (code,label)->
                    Option(label,checked=trakt.language==code){trakt.language(code);backPanel()}
                })
            })
            add(flag("Sinopsis","synopsis"))
            add(flag("Póster","poster"))
            add(flag("Fanart","fanart"))
            add(flag("Imágenes de temporadas","season"))
            add(flag("Imágenes de episodios","still"))
            add(flag("Logos de películas y series","logo"))
            add(flag("Fotos de reparto (futura biblioteca)","headshots"))
            add(flag("Banners y clearart (futura biblioteca)","other_art"))
            add(flag("Género, año y país","metadata"))
            add(flag("Reparto y directores","credits"))
            add(flag("Clasificación por edades (ES)","age"))
            add(flag("Valoraciones","score"))
            add(Option("Borrar caché de Trakt"){
                scope.launch { Trakt.clear();TraktArtwork.clear(host);toast("Caché de Trakt borrada") }
            })
            if(has)add(link("Eliminar configuración"){
                page("¿Eliminar Trakt del televisor?",listOf(Option("Cancelar"){backPanel()},Option("Eliminar"){
                    scope.launch {
                        val ok=Trakt.disconnect(trakt)
                        trakt.remove();TraktArtwork.clear(host);backPanel()
                        toast(if(ok)"Configuración eliminada" else "Eliminada localmente; no se pudo revocar en Trakt")
                    }
                }))
            })
        },message="Imágenes en caché local obligatoria. La cuenta prepara la futura biblioteca; todavía no sincroniza reproducciones.")
    }
    private fun closeTraktLink(){
        traktLinkJob?.cancel();traktLinkJob=null;traktCode=null;traktActivationQr=null
    }
    private fun startTraktLink(){
        closeTraktLink()
        traktLinkJob=scope.launch {
            try{
                toast("Solicitando código de activación…")
                val id=trakt.clientId
                val device=Trakt.device(trakt)
                traktActivationQr=withContext(Dispatchers.IO){Transfer.qr(device.verification)}
                traktCode=device
                val tokens=Trakt.awaitDevice(trakt,device)
                ensureActive()
                if(tokens!=null && trakt.clientId==id && trakt.saveTokens(tokens)){
                    refresh();toast("Cuenta Trakt vinculada")
                }else toast("Código expirado o autorización pendiente. Inténtalo de nuevo.")
            }catch(e:CancellationException){throw e}
            catch(e:TraktHttpError){toast("Trakt: error ${e.code}. Revisa la configuración de la aplicación.")}
            catch(_:Exception){toast("No se pudo vincular la cuenta. Comprueba la red.")}
            finally{if(traktLinkJob===coroutineContext[Job]){traktCode=null;traktActivationQr=null;traktLinkJob=null}}
        }
    }
    private fun metadataPriorityPage(){
        page("Prioridad de metadatos",MetadataPriority.fields.map { (field,title) ->
            link(title){metadataOrder(title,field)}
        },message="Orden independiente por metadato. Si falta un dato, se utiliza la siguiente fuente. Se priorizan las sinopsis del capítulo frente a la sinopsis general.")
    }
    private fun metadataOrder(title:String,field:String){
        reorder(title,MetadataPriority.order(host,field),MetadataPriority::label){ order ->
            host.getSharedPreferences("metadata_priority",Context.MODE_PRIVATE).edit()
                .putString(field,order.joinToString(",")).apply()
        }
    }
    private fun artworkDiagnosticsPage(){
        val recent=DashboardArtwork.recentDiagnostics()
        page("Diagnóstico de imágenes TV",buildList {
            add(Option("Actualizar"){artworkDiagnosticsPage()})
            if(recent.isEmpty())add(Option("Sin consultas todavía","Abre TV y vuelve a este apartado"){})
            for((name,messages) in recent){
                add(link(name,messages.lastOrNull().orEmpty()){
                    page(name,messages.map { message->Option(message){} }+Option("Volver"){backPanel()})
                })
            }
        },message="Últimos intentos de los widgets. Indica la fuente, correspondencia, orientación y resultado. No contiene las claves API.")
    }
    private fun artworkPriorityPage(){
        page("Prioridad de imágenes",listOf(
            link("Póster"){artworkOrder("Póster","poster")},
            link("Fanart"){artworkOrder("Fanart","fanart")},
            link("Imágenes de episodios"){artworkOrder("Imágenes de episodios","episode")},
            link("Logotipos de contenidos"){artworkOrder("Logotipos de contenidos","logo")},
            Option("Completar imágenes con otras fuentes",checked=ArtworkPriority.fallback(host)){
                ArtworkPriority.setFallback(host,!ArtworkPriority.fallback(host));refresh()
            }
        ),message="Selecciona una categoría para ordenar fuentes. Se respeta la desactivación de imágenes por canal.")
    }
    private fun artworkOrder(title:String,kind:String){
        reorder(title,ArtworkPriority.order(host,kind),ArtworkPriority::label){ order ->
            host.getSharedPreferences("artwork_priority",Context.MODE_PRIVATE).edit()
                .putString(kind,order.joinToString(",")).apply()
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
            add(link("Orden de orígenes",ordered.joinToString(" · "){labels.getValue(it)}){
                reorder("Prioridad de logos",repo.order().filter { it in labels },{labels.getValue(it)}){ order ->
                    repo.priority(listOf(Origin.MANUAL,Origin.CUSTOM)+order)
                }
            })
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
    private fun tabs(reordering:Boolean){
        val order=TvWidgetSettings.tabs(prefs)
        if(reordering){
            reorder("Orden de apartados",order,{it}){ tabs ->
                prefs.edit().putString("tabs",tabs.joinToString(",")).apply()
            }
        }else page("Apartados visibles",order.map { tab ->
            if(tab=="TV")Option("TV","Siempre visible") else toggle(tab,"tab.$tab")
        })
    }
    private fun widgetsPage(){
        page("Personalizar widgets",listOf(link("Orden de widgets"){
            reorder("Orden de widgets",TvWidgetSettings.order(prefs),{it.title}){ order ->
                prefs.edit().putString("tv.widgets.order",order.joinToString("|"){it.name}).apply()
            }
        })+TvWidgetSettings.order(prefs).map { widget->
            link(widget.title,if(TvWidgetSettings.enabled(prefs,widget))TvWidgetSettings.size(prefs,widget) else "Oculto"){
                widgetPage(widget)
            }
        },message="Activa, ordena y cambia el tamaño de cada widget de TV.")
    }
    private fun widgetPage(widget:TvWidget){
        page(widget.title,buildList {
            add(Option("Mostrar widget",checked=TvWidgetSettings.enabled(prefs,widget)){
                prefs.edit().putBoolean("tv.widget.${widget.name}",!TvWidgetSettings.enabled(prefs,widget)).apply();refresh()
            })
            add(choice("Tamaño","tv.widget.size.${widget.name}","Mediano","Pequeño","Grande"))
            add(Option("Volver"){backPanel()})
        })
    }
    private fun icons(){
        val current=LauncherIcon.current(host)
        page("Icono del launcher",LauncherIcon.values().map { icon ->
            Option(icon.label,if(icon==current)"Seleccionado" else "",icon=icon.banner){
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
                    if(kind==Kind.EPG)add(Option("Fuentes XMLTV y TDT","QR, URL o archivo",submenu=true){network(2)})
                    add(Option("Añadir XMLTV por URL"){edit(kind,false)})
                    add(Option("Elegir archivo XMLTV"){pick.accept(kind)})
                    if(entries.isNotEmpty()){
                        add(link("Orden de fuentes"){
                            reorder("Orden de fuentes",sources.list(kind),{it.name()}){ order ->
                                order.forEachIndexed { index,item ->
                                    var current=sources.list(kind).indexOf(item)
                                    while(current>index){sources.moveGuide(kind,item,-1);current--}
                                }
                            }
                        })
                        add(link("Comprobar asignación"){assignments(kind)})
                    }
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
        page(item.name(),buildList {
            add(Option("Volver"){backPanel()})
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
