package one.tv.domain.models

enum class SourceKind(val id:Int) { TV(0), RADIO(1), GUIDE(2) }
data class Source(val id:String,val name:String,val url:String,val status:String,val stamp:Long,val embedded:String) {
    override fun toString()="Source($id)"
}
data class Station(val id:String,val name:String,val alias:String="",val logo:String="") {
    fun columns()=arrayOf(id,name,alias,logo)
}
data class Entry(val source:String,val group:String,val channel:Station,val uri:String) {
    val name get()=channel.name
    override fun toString()="Entry($source)"
}
data class Programme(val title:String,val description:String,val thumbnail:String,val logo:String)
