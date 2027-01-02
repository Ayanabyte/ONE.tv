package one.tv

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import one.tv.CinemaDesign as D

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class CinemaGuideTest {
    @Test fun compositeEpgSubtitleIsNotAnEpisodeTitle(){
        val p=cinemaSample().selected!!.copy(title="Saber y Ganar",genre="Entretenimiento, Concurso",
            year="1997",age="TP",subtitle="Entretenimiento,Concurso | 2025 | TP | ★5.8/10",episode="")
        assertEquals(CinemaHeading("Saber y Ganar",""),cinemaHeading(p,"tv"))
        assertEquals(CinemaHeading("Saber y Ganar","Temporada 3 · Episodio 7"),cinemaHeading(p.copy(episode="T3 E7"),"tv"))
        assertEquals(CinemaHeading("Saber y Ganar","Temporada 3 · Episodio 7 · El reto final"),
            cinemaHeading(p.copy(episode="T3 E7",subtitle="El reto final | 2025 | TP | ★5.8/10"),"tv"))
    }

    @Test fun ageGlyphIsNotAnEpisodeTitle(){
        val p=cinemaSample().selected!!.copy(title="9-1-1",genre="Series, Acción",age="16",subtitle="⑯",episode="")
        assertEquals(CinemaHeading("9-1-1",""),cinemaHeading(p,"tv"))
        assertEquals(CinemaHeading("9-1-1","Temporada 2 · Episodio 4 · La llamada"),
            cinemaHeading(p.copy(episode="T2 E4",subtitle="⑯ La llamada"),"tv"))
    }

    @Test fun headingDoesNotRepeatGenreOrSeriesTitle(){
        val p=cinemaSample().selected!!.copy(title="Los misterios de Murdoch T1",genre="Series, Policíaca",subtitle="Serie, Policíaca",episode="")
        assertEquals(CinemaHeading("Los misterios de Murdoch","Temporada 1"),cinemaHeading(p,"tv"))
        assertEquals(CinemaHeading("Los misterios de Murdoch",""),cinemaHeading(p.copy(title="Los misterios de Murdoch",subtitle="Los misterios de Murdoch"),"tv"))
        assertEquals("Los misterios de Murdoch",cinemaHeading(p.copy(title="Los misterios de Murdoch · Series, Policíaca",subtitle=""),"tv").title)
    }
    @Test fun headingSeparatesEpisodeTitleAndNumberWithoutDuplicatingThem(){
        val p=cinemaSample().selected!!.copy(title="The Closer T4 E7 Muerte en el trabajo",genre="Series, Policíaca",subtitle="Muerte en el trabajo",episode="T4 E7")
        assertEquals(CinemaHeading("The Closer","Temporada 4 · Episodio 7 · Muerte en el trabajo"),cinemaHeading(p,"tv"))
        assertEquals(CinemaHeading("The Closer","Temporada 4 · Episodio 7"),cinemaHeading(p.copy(title="The Closer",subtitle="Episodio 7"),"tv"))
        assertEquals(CinemaHeading("The Closer","Temporada 4 · Episodio 7 · Muerte en el trabajo"),cinemaHeading(p.copy(subtitle="Series, Policíaca"),"tv"))
        assertEquals(CinemaHeading("Origen",""),cinemaHeading(p.copy(title="Origen",genre="Cine",subtitle="Ciencia ficción",episode=""),"movie"))
    }

    @Test fun gridFormatMatchesConfiguredPosterOrFanart(){
        assertFalse(cinemaGridLandscape("poster"))
        assertTrue(cinemaGridLandscape("fanart"))
        assertFalse(cinemaGridLandscape(null))
        assertEquals(D.rowH*2f/3f,cinemaThumbnailWidth(500f,200,300,false),.001f)
        assertEquals(0f,cinemaThumbnailWidth(500f,640,360,false),0f)
        assertEquals(0f,cinemaThumbnailWidth(500f,300,300,false),0f)
        assertEquals(0f,cinemaThumbnailWidth(399f,200,300,false),0f)
    }

    @Test fun visitedRowsAndEmptyRowsSurviveMovingBackAndBetweenWindows(){
        val memory=CinemaRowMemory()
        val p=cinemaSample().selected!!
        val start=p.start
        repeat(30){i->memory.put(start,"channel$i",1L,if(i==5)emptyList() else listOf(p))}
        assertEquals(30,memory.window(start).size)
        assertTrue(memory.fresh(start,"channel0",1L))
        assertTrue(memory.fresh(start,"channel5",1L))
        assertFalse(memory.fresh(start,"channel0",2L))
        assertEquals(listOf(p),memory.window(start)["channel0"])
        memory.put(start+D.interval,"channel0",1L,listOf(p))
        assertEquals(30,memory.window(start).size)
        assertEquals(1,memory.window(start+D.interval).size)
    }
    @Test fun rowMemoryIsBoundedAndProtectsRecentlyUsedRows(){
        val memory=CinemaRowMemory(maxRows=3)
        val p=cinemaSample().selected!!
        for(i in 0..2)memory.put(0L,"$i",1L,listOf(p))
        assertTrue(memory.fresh(0L,"0",1L))
        memory.put(0L,"3",1L,listOf(p))
        assertEquals(setOf("0","2","3"),memory.window(0L).keys)
    }
    @Test fun gridArtworkUsesSmallerIndependentDimensions(){
        assertEquals(192 to 108,DashboardArtwork.thumbnailSize(1920,1080,true,grid=true))
        assertEquals(120 to 180,DashboardArtwork.thumbnailSize(600,900,false,grid=true))
        assertEquals(240 to 360,DashboardArtwork.thumbnailSize(600,900,false))
    }

    @Test fun alignAcrossMidnight(){
        val s=cinemaSample()
        assertEquals(6,s.visible.size)
        assertEquals("Origen",s.selected?.title)
        assertEquals("00:28",D.time(s.selected!!.end))
        assertEquals(501.6f,D.x(s.now,s.start),.001f)
        val a=D.span(s.rows.getValue("2")[1],s.start)!!
        assertEquals(a,D.span(s.rows.getValue("6")[1],s.start))
        assertEquals(334.4f,a.first,.001f)
        val full=D.span(s.selected!!.copy(start=s.start-1000,end=s.start+D.window+1000),s.start)!!
        assertEquals(0f,full.first,0f)
        assertEquals(D.width-D.margin,(D.axis+full.second+D.gap).toInt())
        assertEquals(D.height-D.margin,D.grid+D.gridStart+D.rows*D.rowH+(D.rows-1)*D.spacing)
    }
    @Test fun textNeverStraddlesLiveLine(){
        for(x in 0..500){
            val (a,b)=safeTextArea(12f,490f,x.toFloat(),160f)
            assertTrue(b<x || a>x)
        }
    }
    @Test fun levelsFollowData(){
        val p=cinemaSample().selected!!
        fun levels(raw:String)=CinemaRatings.group(Ratings.combine(raw,emptyList(),true)).map { it.second.count }
        assertEquals(listOf(2,2,1,1),levels(p.descriptors))
        assertEquals(listOf(3,0),levels("violencia:3|lenguaje"))
        assertEquals("sd",CinemaRatings.level(null).key)
        assertEquals("0",CinemaRatings.level(0).key)
        assertEquals(listOf(2,1,1),levels("violencia:2|sexo:0|miedo:1|lenguaje:1|drogas:0"))
        assertTrue(levels("sexo:0|drogas:0").isEmpty())
        assertEquals(listOf(0),levels("sexo:0|desnudez"))
        assertEquals(3,D.segments)
        assertEquals(20,CinemaRatings.files.distinct().size)
    }
    @Test fun movingBetweenChannelsPreservesTime(){
        val s=cinemaSample()
        assertEquals("Documentos TV",s.copy(focus=1).selected?.title)
        assertEquals("Lo de Évole",s.copy(focus=5).selected?.title)
        assertEquals("La noche temática",s.copy(focus=1,cursor=s.start+3*D.interval).selected?.title)
        assertNull(D.span(s.selected!!.copy(end=s.start),s.start))
        assertNull(D.span(s.selected!!.copy(start=s.start+D.window,end=s.start+D.window+60000),s.start))
    }
    @Test fun guideReadsWhileImportWorkerIsBusy()=kotlinx.coroutines.runBlocking {
        val repo=CatalogRepository(org.robolectric.RuntimeEnvironment.getApplication())
        val release=java.util.concurrent.CountDownLatch(1)
        val ready=java.util.concurrent.CountDownLatch(1)
        val work=Catalog.worker.submit(Runnable { ready.countDown(); release.await(20,java.util.concurrent.TimeUnit.SECONDS) })
        try {
            assertTrue(ready.await(5,java.util.concurrent.TimeUnit.SECONDS))
            val title=kotlinx.coroutines.withTimeout(10000L){
                repo.readGuide { rows("SELECT 'Origen'").first()[0] }
            }
            assertEquals("Origen",title)
            assertFalse(work.isDone)
        }finally{ release.countDown() }
    }
    @Test fun thumbnailWidthRequiresDecodedArtwork(){
        assertEquals(0f,cinemaThumbnailWidth(800f,0,0),0f)
        assertEquals(0f,cinemaThumbnailWidth(399f,640,360),0f)
        assertEquals(D.rowH*16f/9f,cinemaThumbnailWidth(500f,640,360),.001f)
        assertEquals(0f,cinemaThumbnailWidth(500f,200,300),0f)
        assertEquals(0f,cinemaThumbnailWidth(500f,300,300),0f)
    }
    @Test fun allAgeMarksAreComplete(){
        val marks=mapOf("tp" to "TP","0" to "0+","infantil" to "INF","7" to "+7",
            "12" to "+12","16" to "+16","18" to "+18","x" to "X")
        assertEquals(CinemaRatings.ages.keys,marks.keys)
        marks.forEach { (key,mark)->assertEquals(mark,ageMark(key)) }
    }
    @Test fun onlyFocusedOverflowingTitlesScroll(){
        assertEquals(0f,cinemaMarqueeDistance(false,300f,100f,30f),0f)
        assertEquals(0f,cinemaMarqueeDistance(true,100f,100f,30f),0f)
        assertEquals(0f,cinemaMarqueeDistance(true,300f,0f,30f),0f)
        assertEquals(330f,cinemaMarqueeDistance(true,300f,100f,30f),0f)
    }
    @Test fun shortDescriptorNamesPreserveTheirCategoryIds(){
        assertEquals("ANGUSTIA",CinemaRatings.tags.getValue("miedo").name)
        assertEquals("SUSTANCIAS TÓXICAS",CinemaRatings.tags.getValue("drogas").name)
        assertEquals(2,CinemaRatings.group(listOf(Advisory("miedo","Miedo",2))).single().second.count)
    }
    @Test fun replayIsBounded(){
        val p=cinemaSample().selected!!
        val url="https://example.org/{utc}/{duration}"
        assertEquals("https://example.org/"+p.start/1000+"/8880",archiveUrl(url,1,p,p.end))
        assertNull(archiveUrl(url,1,p,p.end+86400000L))
        assertNull(archiveUrl(url+"{unsupported}",1,p,p.end))
    }
}
