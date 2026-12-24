package one.tv

import android.app.AlertDialog
import android.content.Context
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.runtime.*
import kotlinx.coroutines.yield
import one.tv.system.preferences.OnePreferences

internal data class CinemaManagementUi(val hint:String="",val editing:Boolean=false,val marks:Map<String,String> = emptyMap())

/** Same right-hand editor and persistent channel settings as the classic guide. */
internal class CinemaChannelManagement(
    private val context:Context,private val repository:CatalogRepository,
    private val model:CinemaGuideViewModel,private val changed:(Broadcast)->Unit,showProgramme:()->Unit
){
    private val prefs=OnePreferences.sources(context)
    private var allGroups by mutableStateOf(emptyList<ChannelGroup>())
    private var mode by mutableStateOf<GuideBatch?>(null)
    private var request by mutableStateOf<ChannelGroup?>(null)
    private var heldChannel by mutableStateOf(false)
    private var orderDraft by mutableStateOf<List<ChannelGroup>?>(null)
    private var marksDraft by mutableStateOf(emptySet<String>())
    private var hidden by mutableStateOf(GuideChannelSettings.hidden(prefs).toSet())
    private var favourites by mutableStateOf(GuideChannelSettings.favourites(prefs).toSet())
    private val epgDraft=mutableStateMapOf<String,String?>()
    private val mappedRows=mutableStateMapOf<String,Boolean>()
    private var filtered by mutableStateOf(false)
    private var missing by mutableStateOf<Set<String>?>(null)
    private var confirmHeld=false
    val batchActive get()=mode!=null
    val editor=GuideChannelEditor(context,repository,changed,::startBatch,::toggleFilter,showProgramme)

    private fun displayed():List<ChannelGroup>{
        val ordered=orderDraft ?: allGroups
        if(mode==GuideBatch.Visibility)return ordered
        val onlyMissing=missing.takeIf { filtered }
        return ordered.filter { it.key !in hidden && (onlyMissing==null || it.key in onlyMissing) }
    }
    fun setChannels(groups:List<ChannelGroup>,live:Broadcast?,edited:Broadcast?){
        allGroups=groups
        hidden=GuideChannelSettings.hidden(prefs).toSet()
        favourites=GuideChannelSettings.favourites(prefs).toSet()
        missing=null
        model.channels(displayed(),live,edited)
    }
    fun openMenu(){
        val s=model.state.value
        val group=s.group ?: allGroups.firstOrNull() ?: return
        editor.showMenu(group,s.channels,filtered,s.selected!=null)
    }
    private fun refresh(key:String?=model.state.value.group?.key){model.present(displayed(),key)}
    private fun toggleFilter(){filtered=!filtered;missing=null;refresh()}
    private fun startBatch(next:GuideBatch){
        val key=model.state.value.group?.key
        mode=next
        confirmHeld=false
        heldChannel=next==GuideBatch.Move
        orderDraft=if(next==GuideBatch.Order || next==GuideBatch.Move)allGroups else null
        marksDraft=when(next){
            GuideBatch.Visibility->hidden
            GuideBatch.Favourites->favourites
            else->emptySet()
        }
        epgDraft.clear()
        mappedRows.clear()
        refresh(key)
    }
    private fun move(step:Int){
        if(request!=null)return
        val s=model.state.value
        val group=s.group
        val target=s.channels.getOrNull(s.focus+step)
        val order=orderDraft
        if(heldChannel && group!=null && target!=null && order!=null){
            orderDraft=order.toMutableList().apply { java.util.Collections.swap(this,indexOf(group),indexOf(target)) }
            refresh(group.key)
        }else model.vertical(step)
    }
    private fun applyAction(){
        val group=model.state.value.group ?: return
        when(mode){
            GuideBatch.Visibility,GuideBatch.Favourites->marksDraft=GuideChannelSettings.toggle(marksDraft,group.key)
            GuideBatch.Order->heldChannel=!heldChannel
            GuideBatch.Move->endBatch(true)
            GuideBatch.Epg->if(request==null)request=group
            null->Unit
        }
    }
    private fun finish(){
        val dirty=when(mode){
            GuideBatch.Visibility->marksDraft!=hidden
            GuideBatch.Favourites->marksDraft!=favourites
            GuideBatch.Epg->epgDraft.isNotEmpty()
            GuideBatch.Order,GuideBatch.Move->orderDraft!=allGroups
            null->false
        }
        if(!dirty || mode==GuideBatch.Move){endBatch(false);return}
        AlertDialog.Builder(context).setTitle("¿Guardar los cambios?")
            .setPositiveButton("Guardar"){_,_->endBatch(true)}
            .setNegativeButton("Descartar"){_,_->endBatch(false)}
            .setNeutralButton("Seguir editando",null).show()
    }
    private fun endBatch(save:Boolean){
        val group=model.state.value.group
        if(save)when(mode){
            GuideBatch.Visibility->{hidden=marksDraft;prefs.edit().putStringSet("editor.hidden",hidden).apply()}
            GuideBatch.Favourites->{favourites=marksDraft;prefs.edit().putStringSet("editor.favourites",favourites).apply()}
            GuideBatch.Order,GuideBatch.Move->orderDraft?.let {
                GuideChannelSettings.order(prefs,it.map(ChannelGroup::key));allGroups=it
            }
            GuideBatch.Epg->GuideChannelSettings.apply(prefs,epgDraft)
            null->Unit
        }
        mode=null
        orderDraft=null
        heldChannel=false
        confirmHeld=false
        epgDraft.clear()
        mappedRows.clear()
        refresh(group?.key)
        if(save)group?.preferred?.let(changed)
    }
    private fun stage(group:ChannelGroup,values:Map<String,String?>){
        epgDraft.putAll(values)
        mappedRows[group.key]=values.values.any { it!=null && it!="1" }
        refresh(group.key)
        model.vertical(1)
    }
    fun batchKey(event:KeyEvent):Boolean{
        val code=event.keyCode
        val confirm=code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_ENTER || code==KeyEvent.KEYCODE_NUMPAD_ENTER
        if(event.action==KeyEvent.ACTION_UP && confirm && confirmHeld){
            confirmHeld=false
            if(!event.isCanceled && request==null)applyAction()
        }else if(event.action==KeyEvent.ACTION_DOWN){
            when(code){
                KeyEvent.KEYCODE_BACK->if(event.repeatCount==0 && request==null)finish()
                KeyEvent.KEYCODE_DPAD_UP->move(-1)
                KeyEvent.KEYCODE_DPAD_DOWN->move(1)
                else->if(confirm && event.repeatCount==0)confirmHeld=true
            }
        }
        return true
    }
    fun ui(s:CinemaState):CinemaManagementUi{
        val hint=when(mode){
            GuideBatch.Visibility->"Visibilidad · OK Mostrar u ocultar · Atrás Finalizar"
            GuideBatch.Favourites->"Favoritos · OK Añadir o quitar · Atrás Finalizar"
            GuideBatch.Epg->if(request==null)"EPG por lotes · OK Buscar · Atrás Finalizar" else "Buscando EPG…"
            GuideBatch.Order->if(heldChannel)"↑ ↓ Mover · OK Soltar · Atrás Finalizar" else "Reordenar · OK Coger canal · Atrás Finalizar"
            GuideBatch.Move->"↑ ↓ Mover canal · OK Guardar · Atrás Cancelar"
            null->if(filtered){if(missing==null)"Comprobando EPG…" else "Solo canales sin EPG · Mantén OK para opciones"}else ""
        }
        val marks=s.visible.mapNotNull { group->
            val mark=when(mode){
                GuideBatch.Visibility->if(group.key in marksDraft)"×" else "✓"
                GuideBatch.Favourites->if(group.key in marksDraft)"★" else "☆"
                GuideBatch.Epg->when(mappedRows[group.key]){true->"✓";false->"–";null->""}
                GuideBatch.Order,GuideBatch.Move->if(heldChannel && s.group?.key==group.key)"↕" else ""
                null->if(group.key in favourites)"★" else ""
            }
            mark.takeIf(String::isNotEmpty)?.let { group.key to it }
        }.toMap()
        return CinemaManagementUi(hint,mode!=null,marks)
    }
    @Composable fun Content(){
        val assignment=request
        LaunchedEffect(assignment){
            if(assignment!=null){
                try{
                    val exact=repository.searchGuide(assignment).filter { it.exact }
                    if(exact.size==1)stage(assignment,GuideChannelSettings.assignment(assignment,exact.single()))
                    else editor.reviewEpg(assignment){ values->stage(assignment,values) }
                }catch(_:android.database.SQLException){
                    Toast.makeText(context,"No se pudo consultar el EPG",Toast.LENGTH_SHORT).show()
                }finally{request=null}
            }
        }
        val revision by GuideRowsCache.revision.collectAsState()
        val groups=allGroups
        LaunchedEffect(filtered,groups,revision){
            if(filtered){
                try{
                    val without=mutableSetOf<String>()
                    for(group in groups){if(!repository.hasGuide(group))without.add(group.key);yield()}
                    missing=without
                    refresh()
                }catch(_:android.database.SQLException){ }
            }
        }
        editor.Content()
    }
}
