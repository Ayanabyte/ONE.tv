package one.tv

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment
import java.io.File
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class RatingsTest {
    @Test fun artworkIdentityDoesNotConfuseDifferentHosts(){
        assertEquals(Ratings.artworkIdentity("https://image.tmdb.org/t/p/w500/abc.jpg"),
            Ratings.artworkIdentity("https://image.tmdb.org/t/p/original/abc.jpg"))
        assertNotEquals(Ratings.artworkIdentity("https://example.org/abc.jpg"),
            Ratings.artworkIdentity("https://image.tmdb.org/t/p/original/abc.jpg"))
        assertNull(Ratings.artworkIdentity("not-an-image"))
    }
    @Test fun resolvesMovieWithMissingYearUsingProgrammeArtwork()=runBlocking {
        val c=RuntimeEnvironment.getApplication()
        val path=File(c.noBackupFilesDir,"ratings-v1.sqlite")
        path.parentFile?.mkdirs()
        try {
            SQLiteDatabase.openOrCreateDatabase(path,null).use { db ->
                db.version=2
                db.execSQL("CREATE TABLE titles(imdb_id TEXT,title TEXT,original_title TEXT,release_year INT,kind TEXT,normalized_title TEXT,normalized_original TEXT)")
                db.execSQL("CREATE TABLE aliases(imdb_id TEXT,alias TEXT,normalized_alias TEXT,region TEXT)")
                db.execSQL("CREATE TABLE artwork(imdb_id TEXT,poster TEXT,fanart TEXT)")
                db.execSQL("CREATE TABLE ratings(imdb_id TEXT,category TEXT,severity INT,conflict INT)")
                db.execSQL("CREATE TABLE certificates(imdb_id TEXT,rating TEXT,note TEXT)")
                db.execSQL("CREATE TABLE external_ids(imdb_id TEXT,provider TEXT,media_type TEXT,external_id TEXT)")
                for((id,year) in listOf("tt0025504" to 1934,"tt0033910" to 1941,"tt0405159" to 2004)){
                    db.execSQL("INSERT INTO titles VALUES(?,?,?,?,?,?,?)",arrayOf(id,"Million Dollar Baby","Million Dollar Baby",year,"movie","million dollar baby","million dollar baby"))
                }
                db.execSQL("INSERT INTO titles VALUES('tt1386697','Suicide Squad','Suicide Squad',2016,'movie','suicide squad','suicide squad')")
                db.execSQL("INSERT INTO ratings VALUES('tt1386697','profanity',2,0)")
                db.execSQL("INSERT INTO artwork VALUES('tt0405159','https://image.tmdb.org/t/p/original/film.jpg','')")
                db.execSQL("INSERT INTO ratings VALUES('tt0405159','violence_gore',2,0)")
                db.execSQL("INSERT INTO ratings VALUES('tt0405159','sex_nudity',0,0)")
            }
            val p=GridProgramme(0,127*60000L,"Million Dollar Baby","","https://image.tmdb.org/t/p/w500/film.jpg","","","","","",genre="Cine")
            val spanish=p.copy(title="Escuadrón Suicida",image="")
            assertEquals("tt1386697",Ratings.resolve(c,spanish,null,null).id)
            assertTrue(Ratings.resolve(c,spanish.copy(year="2021"),null,null).id.isBlank())
            val translated=TmdbInfo(year="2016",movieTitles=listOf("Suicide Squad"))
            assertEquals("tt1386697",Ratings.resolve(c,spanish.copy(title="Otro título"),translated,null).id)
            val matched=Ratings.resolve(c,p,null,null)
            assertEquals("tt0405159",matched.id)
            assertEquals(2,matched.levels.single { it.icon=="violencia" }.severity)
            assertTrue(Ratings.resolve(c,p.copy(image=""),null,null).levels.isEmpty())
            assertEquals("tt0405159",Ratings.resolve(c,p.copy(image="",year="2004"),null,null).id)
            assertTrue(Ratings.resolve(c,p.copy(image="",year="1941"),null,null).levels.isEmpty())
        } finally { path.delete() }
    }
    @Test fun missingIsNotNone(){
        val xml="Violencia:3|Sexo:Moderado|Lenguaje:mild|Miedo:0|Alcohol"
        val all=Ratings.combine(xml,emptyList(),true)
        assertEquals(5,all.size)
        assertNull(all.single { it.icon=="alcohol" }.severity)
        assertEquals(listOf(3,2,1,0),all.mapNotNull { it.severity })
        assertFalse(Ratings.combine(xml,emptyList(),false).any { it.icon=="miedo" })
        assertEquals("Sin datos",Ratings.level(null))
        assertEquals("Ninguno",Ratings.level(0))
    }
    @Test fun explicitXmlWinsAndGroupsStayGrouped(){
        val data=listOf(Advisory("violencia","Violencia",3), Advisory("drogas","Sustancias",2))
        val r=Ratings.combine("violencia:1|tabaco",data,true)
        assertEquals(1,r.single { it.icon=="violencia" }.severity)
        assertNull(r.single { it.icon=="tabaco" }.severity)
        assertEquals(2,r.single { it.label=="Sustancias" }.severity)
    }
}
