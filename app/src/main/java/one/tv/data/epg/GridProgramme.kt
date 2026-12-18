package one.tv

internal data class GridProgramme(
    val start: Long,
    val end: Long,
    val title: String,
    val description: String,
    val image: String,
    val age: String,
    val score: String,
    val quality: String,
    val audio: String,
    val accessibility: String
)

internal fun Broadcast.guideStation(): Pair<String,Array<String>> = when(this){
    is Broadcast.Internet -> entry.source to entry.channel.columns()
    is Broadcast.Terrestrial -> "tdt" to arrayOf("",name,"","")
}
