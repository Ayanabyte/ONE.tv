package one.tv

import android.app.AlertDialog
import android.content.Context
import android.view.KeyEvent
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import one.tv.data.cache.ImageStore
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import one.tv.data.logos.*
import one.tv.system.preferences.OnePreferences
import one.tv.ui.theme.*

internal class GuideChannelEditor(
    private val context:Context,
    private val repository:CatalogRepository,
    private val changed:(Broadcast)->Unit,
    private val startBatch:(GuideBatch)->Unit,
    private val toggleFilter:()->Unit,
    private val showProgramme:()->Unit
){
    private val prefs=OnePreferences.sources(context)
    private val logos=LogoRepository(context)
    private data class Action(val title:String,val imageUrl:String?=null,val subtitle:String?=null,val run:()->Unit)
    private data class Page(val title:String,val actions:List<Action>,val index:Int)
    private val history=ArrayDeque<Page>()
    private var page by mutableStateOf<Page?>(null)
    private var load by mutableStateOf<(suspend ()->List<Action>)?>(null)
    private var serial by mutableIntStateOf(0)
    val open get()=page!=null

    fun showMenu(group:ChannelGroup,groups:List<ChannelGroup>,filtered:Boolean,hasProgramme:Boolean){
        close()
        page=Page("Opciones de la parrilla",buildList {
            add(Action("Editar canal"){showChannel(group,groups)})
            add(Action("Gestionar visibilidad"){close();startBatch(GuideBatch.Visibility)})
            add(Action("Asignar EPG por lotes"){close();startBatch(GuideBatch.Epg)})
            add(Action("Reordenar canales"){close();startBatch(GuideBatch.Order)})
            add(Action("Gestionar favoritos"){close();startBatch(GuideBatch.Favourites)})
            add(Action(if(filtered)"Mostrar todos los canales" else "Solo canales sin EPG"){close();toggleFilter()})
            if(hasProgramme)add(Action("Ver ficha del programa"){close();showProgramme()})
            add(Action("Cerrar"){close()})
        },0)
    }

    private fun showChannel(group:ChannelGroup,groups:List<ChannelGroup>){
        val channel=group.preferred
        val key=when(channel){
            is Broadcast.Terrestrial -> LogoKey(Medium.TDT,channel.channel.input,channel.channel.id.toString())
            is Broadcast.Internet -> LogoKey(Medium.IPTV,channel.entry.source,channel.entry.channel.id)
        }
        showPage(group.name,listOf(
            Action("Asignar EPG"){ searchEpg(group) },
            Action("EPG para descripción"){ imageSource(group,1) },
            Action("EPG para póster"){ imageSource(group,2) },
            Action("EPG para fanart"){ imageSource(group,4) },
            Action("EPG para logotipo"){ imageSource(group,3) },
            Action("Ocultar canal"){
                prefs.edit().putStringSet("editor.hidden",GuideChannelSettings.hidden(prefs)+group.key).apply()
                finish(channel)
            },
            Action(if(group.key in GuideChannelSettings.favourites(prefs))"Quitar de favoritos" else "Añadir a favoritos"){
                val current=GuideChannelSettings.favourites(prefs)
                prefs.edit().putStringSet("editor.favourites",GuideChannelSettings.toggle(current,group.key)).apply()
                finish(channel)
            },
            Action("Elegir logo"){ logoPicker(channel,key,"") },
            Action("Cambiar nombre"){
                val input=EditText(context).apply { setSingleLine();setText(group.name);selectAll() }
                AlertDialog.Builder(context).setTitle("Nombre del canal").setView(input)
                    .setNegativeButton("Cancelar",null)
                    .setNeutralButton("Restablecer"){ _,_ ->
                        prefs.edit().remove("editor.name/${group.key}").apply();finish(channel)
                    }
                    .setPositiveButton("Guardar"){ _,_ ->
                        val title=input.text.toString().trim().take(80)
                        if(title.isNotEmpty()){
                            prefs.edit().putString("editor.name/${group.key}",title).apply();finish(channel)
                        }
                    }.show()
            },
            Action("Mover canal"){close();startBatch(GuideBatch.Move)},
            Action("Agrupar con otro canal"){
                showPage("Agrupar con…",groups.filter { it.key!=group.key }.map { target ->
                    Action(target.name){
                        val edit=prefs.edit()
                        group.broadcasts.forEach { edit.putString("editor.group/"+it.editorId(),target.key) }
                        edit.apply()
                        finish(channel)
                    }
                })
            },
            Action("Separar emisiones"){
                if(group.broadcasts.size>1)showPage("Separar emisión",group.broadcasts.map { item ->
                    Action(item.name+" · "+if(item is Broadcast.Terrestrial)"TDT" else "IPTV"){
                        prefs.edit().putString("editor.group/"+item.editorId(),"single:"+item.editorId()).apply()
                        finish(item)
                    }
                }) else showPage("Este canal tiene una sola emisión",emptyList())
            },
            Action("Volver a agrupar automáticamente"){
                prefs.edit().apply {
                    group.broadcasts.forEach { remove("editor.group/"+it.editorId()) }
                }.apply()
                finish(channel)
            },
            Action("Volver al menú"){back()}
        ))
    }

    private fun logoPicker(channel:Broadcast,key:LogoKey,query:String){
        showQuery(if(query.isBlank()) "Elegir logo" else "Logos · $query"){
            val identities=repository.logoGuideIds(channel)+channel.name+
                (if(channel is Broadcast.Internet)listOf(channel.entry.channel.id,channel.entry.channel.alias) else emptyList())
            val actions=withContext(kotlinx.coroutines.Dispatchers.IO){
                AssetCatalog(context).channelEntries(identities,query)
            }
            val current=prefs.getString(key.pref(),"")
            listOf(
                Action("Buscar logo"){
                    val field=EditText(context).apply { setSingleLine();setText(query);selectAll() }
                    AlertDialog.Builder(context).setTitle("Buscar logo").setView(field)
                        .setNegativeButton("Cancelar",null)
                        .setPositiveButton("Buscar"){ _,_ -> logoPicker(channel,key,field.text.toString().trim()) }.show()
                },
                Action("Volver al logo automático"){
                    logos.assign(key,null)
                    prefs.edit().remove("editor.logo/"+key.pref()).apply()
                    finish(channel)
                }
            )+actions.map { entry ->
                val url=AssetCatalog.url(entry.path).orEmpty()
                val selected=AssetCatalog.pathFromUrl(current.orEmpty())==entry.path
                val identity=if(entry.channelId.isNotBlank())" · ${entry.channelId} #${entry.variant}" else ""
                Action((if(selected)"✓ " else "")+entry.label+identity,entry.previewUrl){
                    logos.assign(key,url)
                    prefs.edit().remove("editor.logo/"+key.pref()).apply()
                    finish(channel)
                }
            }
        }
    }


    private fun imageSource(group:ChannelGroup,field:Int){
        val title=when(field){1 -> "EPG para descripción";2 -> "EPG para póster";3 -> "EPG para logotipo";else -> "EPG para fanart"}
        val (list,station)=group.preferred.guideStation()
        val key="map/field/$field/$list/"+station[0]
        showQuery(title){
            val chosen=prefs.getString(key,"").orEmpty()
            (listOf("" to "Automático","-" to "Desactivado")+repository.imageSources(field)).map { (id,name) ->
                Action((if(chosen==id)"✓ " else "")+name){
                    if(id.isNotEmpty() && id!="-"){ imageChannel(group,field,id,name); return@Action }
                    val edit=prefs.edit()
                    for(broadcast in group.broadcasts){
                        val (kind,ch)=broadcast.guideStation()
                        val pref="map/field/$field/$kind/"+ch[0]
                        if(id.isEmpty()){
                            edit.remove(pref)
                            prefs.all.keys.filter { it.startsWith("map/image/$field/$kind/") && it.endsWith("/"+ch[0]) }
                                .forEach { edit.remove(it) }
                        } else edit.putString(pref,id)
                    }
                    edit.apply()
                    finish(group.preferred)
                }
            }
        }
    }

    private fun imageChannel(group:ChannelGroup,field:Int,source:String,name:String,query:String=""){
        fun save(id:String?){
            val edit=prefs.edit()
            for(broadcast in group.broadcasts){
                val (kind,ch)=broadcast.guideStation()
                edit.putString("map/field/$field/$kind/${ch[0]}",source)
                val key="map/image/$field/$kind/$source/${ch[0]}"
                if(id==null)edit.remove(key) else edit.putString(key,id)
            }
            edit.apply()
            finish(group.preferred)
        }
        showQuery(name+" · Elegir canal"){
            val stations=repository.fieldCandidates(group,source,field,query)
            buildList {
                add(Action("Buscar por nombre o ID"){
                    val input=EditText(context).apply { setSingleLine();setText(query);selectAll() }
                    AlertDialog.Builder(context).setTitle("Buscar canal").setView(input)
                        .setNegativeButton("Cancelar",null)
                        .setPositiveButton("Buscar"){ _,_ -> imageChannel(group,field,source,name,input.text.toString()) }.show()
                })
                add(Action("Detectar automáticamente"){save(null)})
                stations.forEach { station ->
                    add(Action((if(station.selected)"✓ " else "")+station.name,
                        imageUrl=station.preview.ifBlank { null },
                        subtitle=station.id+station.currentTitle.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
                    ){save(station.id)})
                }
                if(stations.isEmpty())add(Action("Sin coincidencias · Volver"){back()})
            }
        }
    }

    private fun searchEpg(group:ChannelGroup,query:String?=null,topLevel:Boolean=false,
                          select:(Map<String,String?>)->Unit={
                              GuideChannelSettings.apply(prefs,it)
                              finish(group.preferred)
                          }){
        if(topLevel)close()
        showQuery("Asignar EPG · "+(query ?: group.name)){
            val matches=repository.searchGuide(group,query)
            val actions=buildList {
                add(Action("⌕  Buscar por otro nombre"){
                    val input=EditText(context).apply { setSingleLine();setText(query ?: group.name);selectAll() }
                    AlertDialog.Builder(context).setTitle("Buscar en todos los EPG").setView(input)
                        .setNegativeButton("Cancelar",null)
                        .setPositiveButton("Buscar"){ _,_ ->
                            searchEpg(group,input.text.toString().trim().ifBlank { null },false,select)
                        }.show()
                })
                add(Action("Desasignar EPG"){select(group.broadcasts.associate { GuideChannelSettings.blocked(it) to "1" })})
                add(Action("Volver a automático"){select(GuideChannelSettings.automatic(prefs,group))})
                matches.forEach { hit ->
                    add(Action((if(hit.selected)"✓ " else "")+"${hit.name} · ${hit.sourceName}",
                        subtitle=hit.id+" · "+(hit.currentTitle.takeIf { it.isNotBlank() }?.let { "Ahora: $it" } ?: "Sin programación a esta hora")){
                        select(GuideChannelSettings.assignment(group,hit))
                    })
                }
                if(matches.isEmpty())add(Action("Sin coincidencias · Volver"){back()})
            }
            actions
        }
    }

    fun reviewEpg(group:ChannelGroup,selected:(Map<String,String?>)->Unit) =
        searchEpg(group,topLevel=true,select={ close();selected(it) })

    private fun showPage(title:String,options:List<Action>){
        page?.let { history.addLast(it) }
        load=null
        serial++
        page=Page(title,options,0)
    }

    private fun showQuery(title:String,request:suspend ()->List<Action>){
        showPage(title,emptyList())
        load=request
    }

    private fun finish(channel:Broadcast){
        close()
        changed(channel)
    }

    private fun close(){ history.clear();load=null;page=null }
    private fun back(){
        load=null
        page=history.removeLastOrNull()
        serial++
    }

    fun key(event:KeyEvent):Boolean{
        val current=page ?: return false
        if(event.action==KeyEvent.ACTION_DOWN)when(event.keyCode){
            KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_DPAD_LEFT -> if(event.repeatCount==0)back()
            KeyEvent.KEYCODE_DPAD_UP -> page=current.copy(index=(current.index-1).coerceAtLeast(0))
            KeyEvent.KEYCODE_DPAD_DOWN -> page=current.copy(index=(current.index+1).coerceAtMost(current.actions.lastIndex.coerceAtLeast(0)))
            KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_DPAD_CENTER ->
                if(event.repeatCount==0)current.actions.getOrNull(current.index)?.run?.invoke()
        }
        return true
    }

    @Composable fun Content(){
        val current=page ?: return
        val request=load
        LaunchedEffect(request){
            if(request!=null){
                val options=try{request()}catch(_:android.database.SQLException){emptyList()}
                page=page?.copy(actions=options,index=0)
                load=null
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.30f)),contentAlignment=Alignment.CenterEnd){
            Column(Modifier.fillMaxHeight().width(302.dp).background(Color.Black).padding(18.dp)){
                Label("Editar canal",15,Highlight.current,true)
                Spacer(Modifier.height(6.dp))
                Label(current.title,21,Paper,true,2)
                Spacer(Modifier.height(12.dp))
                if(current.actions.isEmpty())Label(if(request!=null)"Cargando…" else "No hay opciones disponibles",15,Muted)
                key(serial){
                    val state=rememberLazyListState(current.index)
                    LaunchedEffect(current.index,current.actions){
                        if(current.actions.isNotEmpty())state.scrollToItem(current.index)
                    }
                    LazyColumn(state=state,verticalArrangement=Arrangement.spacedBy(4.dp)){
                        itemsIndexed(current.actions){i,action ->
                            val selected=i==current.index
                            Row(Modifier.fillMaxWidth().height(if(action.subtitle==null)41.dp else 56.dp)
                                .background(if(selected)Highlight.current else Color(0xff141414)).padding(horizontal=10.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                action.imageUrl?.let { url ->
                                    val bitmap by produceState<android.graphics.Bitmap?>(null,url){
                                        value=ImageStore.load(context,listOf(url),true)
                                    }
                                    Box(Modifier.size(48.dp,30.dp).background(Color.Black),contentAlignment=Alignment.Center){
                                        bitmap?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize()) }
                                    }
                                }
                                if(action.subtitle==null)Label(action.title,15,if(selected)Color.Black else Paper,selected)
                                else Column(Modifier.weight(1f)){
                                    Label(action.title,15,if(selected)Color.Black else Paper,selected)
                                    Label(action.subtitle,12,if(selected)Color.Black else Paper)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
