package one.tv

/** Try the underlying storage image if Sincroguía's derived WebP cannot be decoded. */
internal object ProgrammeArtworkUrls {
    private val sincro=Regex("""https://cdn\.sincroguia\.tv/img/webp/q\d+/w\d+/(storage/\d+/[A-Za-z0-9._-]+\.(?:jpeg|jpg|png))\.webp""",RegexOption.IGNORE_CASE)
    fun variants(url:String):List<String>{
        val original=sincro.matchEntire(url)?.groupValues?.get(1)?.let { "https://cdn.sincroguia.tv/"+it }
        return listOfNotNull(url.takeIf(String::isNotBlank),original).distinct()
    }
}
