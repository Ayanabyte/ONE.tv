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
    val accessibility: String,
    val subtitle: String = "",
    val episode: String = "",
    val genre: String = "",
    val year: String = "",
    val country: String = "",
    val credits: String = "",
    val descriptors: String = "",
    val imageAlternatives: List<String> = emptyList(),
    val providerScores: String = "",
    val metadataTvdb: Boolean = false
)

internal fun Broadcast.guideStation(): Pair<String,Array<String>> = when(this){
    is Broadcast.Internet -> entry.source to entry.channel.columns()
    is Broadcast.Terrestrial -> "tdt" to arrayOf(editorId(),name,"","")
}

