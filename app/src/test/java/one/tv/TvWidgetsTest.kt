package one.tv

import org.junit.Assert.*
import org.junit.Test

class TvWidgetsTest {
    @Test fun dailyWidgetsIncludeAllChannelsAndOnlyCurrentAndUpcomingProgrammes(){
        fun group(id:String)=ChannelGroup(id,listOf(Broadcast.Internet(one.tv.domain.models.Entry("x","",
            one.tv.domain.models.Station(id,id),""))))
        fun row(a:Long,b:Long,title:String,genre:String="")=GridProgramme(a,b,title,"","","","","","","",genre=genre)
        val groups=(1..30).map { group(it.toString()) }
        var result=DailyDashboard()
        for((i,g) in groups.withIndex()){
            val rows=when(i){
                20->listOf(row(1,100,"Finished","Cine"),row(90,150,"Current film","Cine"))
                22->listOf(row(160,220,"Next film","Cinema"))
                25->listOf(row(110,145,"Lucifer T2 E11","Series"),row(310,400,"Too late","Cine"))
                else->listOf(row(100,200,"News","Informativos"))
            }
            result=DashboardProgrammes.mergeDay(result,g,rows,100,300,200,300,true,true,false)
        }
        assertEquals(listOf("Current film","Next film"),result.movies.map { it.show.title })
        assertEquals(listOf("21","23"),result.movies.map { it.group.key })
        assertEquals(listOf("Lucifer T2 E11"),result.series.map { it.show.title })
        assertEquals(listOf("Next film"),DashboardProgrammes.upcoming(result.movies,150,300).map { it.show.title })
    }

    @Test fun widgetDefaultsAndSavedOrder(){
        val defaults=TvWidgetSettings.order("")
        assertEquals(listOf(TvWidget.LIVE,TvWidget.RECENT,TvWidget.OTHER_CHANNELS,TvWidget.CONTINUE,TvWidget.HIGHLIGHTS),defaults.filter { it.defaultEnabled })
        val restored=TvWidgetSettings.order("FAVOURITES|LIVE|FAVOURITES|UNKNOWN")
        assertEquals(TvWidget.FAVOURITES,restored.first())
        assertEquals(TvWidget.values().size,restored.size)
        val migrated=TvWidgetSettings.order("LIVE|RECENT|CONTINUE|HIGHLIGHTS")
        assertEquals(TvWidget.OTHER_CHANNELS,migrated[migrated.indexOf(TvWidget.RECENT)+1])
        assertEquals(1,migrated.count { it==TvWidget.OTHER_CHANNELS })
    }
    @Test fun currentNextAndProgressUseActualProgrammeTimes(){
        fun programme(a:Long,b:Long,title:String)=GridProgramme(a,b,title,"","","","","","","")
        val p=programme(100,200,"Current")
        val next=programme(200,300,"Next")
        assertEquals(p,DashboardProgrammes.current(listOf(p,next),150))
        assertEquals(next,DashboardProgrammes.next(listOf(p,next),150))
        assertEquals(.5f,DashboardProgrammes.progress(p,150),.001f)
        assertEquals(1f,DashboardProgrammes.progress(p,250),.001f)
        assertNull(DashboardProgrammes.current(listOf(p,next),300))
    }
    @Test fun onlyMoviesAndSeriesUsePortraitArtwork(){
        assertTrue(DashboardProgrammes.usesPoster(TvWidget.MOVIES))
        assertTrue(DashboardProgrammes.usesPoster(TvWidget.SERIES))
        assertFalse(DashboardProgrammes.usesPoster(TvWidget.HIGHLIGHTS))
        assertFalse(DashboardProgrammes.usesPoster(TvWidget.LIVE))
        assertFalse(DashboardProgrammes.usesPoster(TvWidget.OTHER_CHANNELS))
    }
    @Test fun otherChannelsFollowGuideOrderAndHaveProgrammeTitles(){
        fun group(id:String)=ChannelGroup(id,listOf(Broadcast.Internet(one.tv.domain.models.Entry("x","",
            one.tv.domain.models.Station(id,id),""))))
        fun show(g:ChannelGroup,title:String)=DashboardShow(g,GridProgramme(100,200,title,"","","","","","",""))
        val groups=listOf("1","2","3","4","5","6").map(::group)
        val data=listOf(show(groups[4],"Five"),show(groups[2],"Three"),show(groups[0],"Main"),
            show(groups[3],""),show(groups[1],"Two"),show(groups[5],"Six")).associateBy { it.group.key }
        assertEquals(listOf("2","3","5","6"),DashboardProgrammes.otherChannels(groups,data,"1").map { it.group.key })
    }
    @Test fun otherChannelsIsAScrollableBoundedRow(){
        fun group(id:String)=ChannelGroup(id,listOf(Broadcast.Internet(one.tv.domain.models.Entry("x","",
            one.tv.domain.models.Station(id,id),""))))
        val groups=(1..30).map { group(it.toString()) }
        val entries=groups.associate { it.key to DashboardShow(it,GridProgramme(100,200,"Programa "+it.name,"","","","","","","")) }
        val other=DashboardProgrammes.otherChannels(groups,entries,groups.first().key)
        assertEquals(15,other.size)
        assertEquals(groups.drop(1).take(15),other.map { it.group })
    }
    @Test fun dashboardScanIsBoundedAndKeepsMainAndGuideOrder(){
        fun group(id:String)=ChannelGroup(id,listOf(Broadcast.Internet(one.tv.domain.models.Entry("x","",
            one.tv.domain.models.Station(id,id),""))))
        val groups=(1..200).map { group(it.toString()) }
        val priority=listOf(groups.last())+groups.reversed()
        val broad=DashboardProgrammes.scanGroups(priority,groups,true)
        assertEquals(16,broad.size)
        assertEquals(groups.last(),broad.first())
        assertEquals(groups.take(8),broad.drop(1).take(8))
        assertEquals(broad.size,broad.distinctBy { it.key }.size)
        assertEquals(8,DashboardProgrammes.scanGroups(priority,groups,false).size)
    }
    @Test fun independentArtworkMatchesTheSameProgrammeWithSmallScheduleDifferences(){
        val minute=60000L
        val live=GridProgramme(10*minute,125*minute,"Directo al grano","","","","","","","")
        val entries=listOf(ArtworkEvent(0,10*minute,"El tiempo"),
            ArtworkEvent(8*minute,123*minute,"DIRECTO AL GRANO"),
            ArtworkEvent(130*minute,245*minute,"Directo al grano"))
        assertEquals(1,ProgrammeArtworkMatch.select(live,entries))
        assertNull(ProgrammeArtworkMatch.select(live,listOf(ArtworkEvent(8*minute,123*minute,"Otro programa"))))
        assertNull(ProgrammeArtworkMatch.select(live.copy(episode="T1 E3"),listOf(ArtworkEvent(10*minute,125*minute,"Directo al grano","T1 E4"))))
        assertNull(ProgrammeArtworkMatch.select(live,listOf(ArtworkEvent(8*minute,123*minute,"Directo al grano"),
            ArtworkEvent(11*minute,126*minute,"Directo al grano"))))
        assertEquals(1,ProgrammeArtworkMatch.select(live,listOf(ArtworkEvent(8*minute,123*minute,"Directo al grano"),
            ArtworkEvent(10*minute,125*minute,"Directo al grano"))))
    }
    @Test fun seasonOnlyTitlesResolveWithoutGuessingAnEpisode(){
        val big=GridProgramme(0,60000,"Big Bang T1","","","","","","","")
        val parsed=ProgrammeIdentity.of(big)
        assertEquals("Big Bang",parsed.title)
        assertEquals(1,parsed.season)
        assertNull(parsed.episode)
        assertEquals("The Big Bang Theory",parsed.searchTitle)
        val promesa=big.copy(title="La Promesa T1")
        assertEquals("La Promesa",ProgrammeIdentity.of(promesa).title)
        assertEquals(0,ProgrammeArtworkMatch.select(promesa,listOf(ArtworkEvent(0,60000,"La promesa"))))
        assertEquals(0,ProgrammeArtworkMatch.select(big,listOf(ArtworkEvent(0,60000,"The Big Bang Theory","T1 E3"))))
        assertNull(ProgrammeArtworkMatch.select(big.copy(episode="T2 E3"),listOf(ArtworkEvent(0,60000,"Big Bang","T1 E4"))))
        val exact=ProgrammeIdentity.parse("Big Bang T1 E3 El episodio")
        assertEquals(3,exact.episode)
        assertEquals("El episodio",exact.subtitle)
        assertEquals(3,ProgrammeIdentity.parse("Lucifer S01E03").episode)
        assertNull(ProgrammeIdentity.parse("La Promesa E132").season)
        assertEquals(132,ProgrammeIdentity.parse("La Promesa T1",subtitle="Capítulo 132").episode)
    }
    @Test fun sourceArtMatchesRealScheduleTitlesWithEpisodeSuffixes(){
        val minute=60000L
        fun p(start:Long,end:Long,title:String)=GridProgramme(start*minute,end*minute,title,"","","","","","","")
        val lucifer=p(18*60+45,19*60+30,"Lucifer T2 E11 Azafata Interruptus")
        assertEquals(1,ProgrammeArtworkMatch.select(lucifer,listOf(ArtworkEvent(18*60*minute,(18*60+45)*minute,"Lucifer"),
            ArtworkEvent((18*60+45)*minute,(19*60+30)*minute,"Lucifer"))))
        val sonsoles=p(17*60,20*60,"Y ahora, Sonsoles T5 E1062")
        assertEquals(0,ProgrammeArtworkMatch.select(sonsoles,listOf(ArtworkEvent(17*60*minute,20*60*minute,"Y ahora, Sonsoles"))))
        assertEquals(0,ProgrammeArtworkMatch.select(lucifer.copy(episode="T2 E24"),
            listOf(ArtworkEvent(lucifer.start,lucifer.end,"Lucifer"))))
        assertNull(ProgrammeArtworkMatch.select(lucifer,listOf(ArtworkEvent(lucifer.start,lucifer.end,"Lucifer","T2 E10"))))
        assertEquals("Surf's Up",ProgrammeIdentity.parse("Bojos pel surf").searchTitle)
        assertTrue(ProgrammeIdentity.matchingTitle(ProgrammeIdentity.parse("Bojos pel surf"),ProgrammeIdentity.parse("Locos por el surf")))
        assertFalse(ProgrammeIdentity.matchingTitle(ProgrammeIdentity.parse("Bojos pel surf"),ProgrammeIdentity.parse("Locos por el surf 2")))
    }
    @Test fun concatenatedEpisodeAndCatalanProgrammeNames(){
        val live=GridProgramme(0,59*60000L,"Los gemelos reforman dos veces: edición celebrity Un cable para Gwyneth Paltrow","","","","","","","")
        val identity=ProgrammeIdentity.of(live)
        assertEquals("Celebrity IOU",identity.searchTitle)
        assertEquals("Un cable para Gwyneth Paltrow",identity.subtitle)
        assertEquals(0,ProgrammeArtworkMatch.select(live,listOf(ArtworkEvent(0,59*60000L,"Los gemelos reforman dos veces: Edición Celebrity"))))
        val beta=live.copy(title="Beta Podcast T7")
        assertEquals(0,ProgrammeArtworkMatch.select(beta,listOf(ArtworkEvent(0,59*60000L,"Betapodcast"))))
        assertEquals(Catalog.norm("Betapodcast"),Catalog.norm(ProgrammeIdentity.of(beta).title))
        assertNull(ProgrammeArtworkMatch.select(live,listOf(ArtworkEvent(0,59*60000L,"Los gemelos en la granja"))))
        assertTrue(Transfer.validCredential("0123456789abcdef",false,false,false,true,false))
        assertFalse(Transfer.validCredential("bad",false,false,false,true,false))
        assertTrue(Transfer.validCredential("1234",false,false,false,false,true))
        assertFalse(Transfer.validCredential("1234",false,false,false,false,false))
    }
    @Test fun sincroGuideOriginalVariantPreservesTheExactAsset(){
        val url="https://cdn.sincroguia.tv/img/webp/q75/w1000/storage/60634/5f09c66f251249b5823be78e4f736ea5.jpeg.webp"
        assertEquals(listOf(url,"https://cdn.sincroguia.tv/storage/60634/5f09c66f251249b5823be78e4f736ea5.jpeg"),ProgrammeArtworkUrls.variants(url))
        val other="https://example.org/img/webp/q75/w1000/storage/60634/example.jpeg.webp"
        assertEquals(listOf(other),ProgrammeArtworkUrls.variants(other))
    }
    @Test fun portraitLookupMatchesOnlyTheSameBroadcast(){
        val p=GridProgramme(100,200,"Programa","desc","","","","","","")
        assertTrue(DashboardProgrammes.sameProgramme(p,p.copy(image="poster")))
        assertFalse(DashboardProgrammes.sameProgramme(p,p.copy(start=200,end=300)))
        assertFalse(DashboardProgrammes.sameProgramme(p,p.copy(title="Otro programa")))
    }
}
