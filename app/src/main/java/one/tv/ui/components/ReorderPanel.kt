package one.tv.ui.components

/** A remote-control reorder transaction. Only the second OK persists the draft. */
internal class ReorderPanel<T>(
    private val title:String,
    initial:List<T>,
    private val label:(T)->String,
    private val save:(List<T>)->Unit,
    private val redraw:(Panel)->Unit
) {
    private var original=initial.toList()
    private val draft=original.toMutableList()
    private var picked:Int?=null
    private var startedAt=0

    fun panel(focus:Int=0):Panel=Panel(title,draft.mapIndexed { i,item ->
        Option("${i+1} · ${label(item)}",if(i==picked)"↑  ↓   ·   OK para fijar" else "",
            moveDelta=if(i==picked) ({ delta:Int -> move(delta) }) else null,
            cancelMove=if(i==picked) ({ cancel() }) else null
        ){ select(i) }
    },focus,message=when {
        draft.isEmpty()->"Sin elementos que ordenar"
        picked!=null->"Arriba / abajo para mover · OK para fijar · Atrás para cancelar"
        else->"Pulsa OK para seleccionar el elemento que quieras mover."
    })

    private fun select(index:Int) {
        val current=picked
        if(current==null){
            if(index !in draft.indices)return
            startedAt=index
            picked=index
            redraw(panel(index))
        }else{
            // Confirm only the currently picked item, not another row.
            if(index!=current)return
            if(draft!=original){save(draft.toList());original=draft.toList()}
            picked=null
            redraw(panel(current))
        }
    }

    private fun move(delta:Int){
        val current=picked ?: return
        val destination=current+delta
        if(destination !in draft.indices)return
        java.util.Collections.swap(draft,current,destination)
        picked=destination
        redraw(panel(destination))
    }
    private fun cancel(){
        if(picked==null)return
        draft.clear();draft.addAll(original)
        picked=null
        redraw(panel(startedAt))
    }
}
