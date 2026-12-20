package one.tv
import one.tv.data.logos.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class LogoTest {
    @Test fun orderAndIsolation(){
        val repo=LogoRepository(RuntimeEnvironment.getApplication())
        val key=LogoKey(Medium.TDT,"","c")
        val sources=LogoSources("https://p","https://g","canales/es/general/10-cbm.svg")
        repo.assign(key,"content://local/1")
        Assert.assertEquals("content://local/1",repo.candidates(key,sources).first())
        Assert.assertEquals("https://g",repo.candidates(key.copy(medium=Medium.RADIO_TDT),sources).first())
        repo.priority(Origin.entries.reversed())
        Assert.assertTrue(repo.candidates(key,sources).first().endsWith("/10-cbm.svg"))
        Assert.assertEquals("https://p",repo.candidates(key,sources.copy(assetPath="../file.png")).first())
    }

    @Test fun deletedAssetIsExcludedFromAutomaticAndManualLogos(){
        val app=RuntimeEnvironment.getApplication()
        val assets=AssetCatalog(app)
        val repo=LogoRepository(app)
        val path="canales/es/general/telecinco-uhd-azul.svg"
        val entry=assets.entries().single { it.path==path }
        val url=AssetCatalog.url(path)!!
        val key=LogoKey(Medium.TDT,"test","telecinco-uhd")
        val sources=LogoSources(guide="https://guide/logo.png",assetPath=path)
        repo.assign(key,url)
        val revision=AssetCatalog.revision(app)
        try {
            Assert.assertTrue(repo.candidates(key,sources).contains(url))
            assets.setDeleted(path,true)
            Assert.assertTrue(AssetCatalog(app).deletedPaths().contains(path))
            Assert.assertTrue(AssetCatalog.isDeletedUrl(app,entry.previewUrl))
            Assert.assertEquals(revision+1,AssetCatalog.revision(app))
            Assert.assertEquals(listOf("https://guide/logo.png"),repo.candidates(key,sources))
            Assert.assertFalse(AssetCatalog.isDeletedUrl(app,
                AssetCatalog.url("canales/es/general/telecinco-azul.svg")!!))
            assets.setDeleted(path,false)
            Assert.assertTrue(repo.candidates(key,sources).contains(url))
            Assert.assertFalse(AssetCatalog.isDeletedUrl(app,entry.previewUrl))
        }finally{
            assets.setDeleted(path,false)
            repo.assign(key,null)
        }
    }

    @Test fun xmltvIdGroupsNumberedAndLegacyVariants(){
        val assets=AssetCatalog(RuntimeEnvironment.getApplication())
        val matches=assets.channelEntries(listOf("Atreseries.es"),"Atreseries.es")
        Assert.assertEquals(listOf(1,2,3),matches.map { it.variant })
        Assert.assertTrue(matches.all { it.channelId=="Atreseries.es" })
        Assert.assertTrue(matches[1].path.endsWith("/Atreseries.es-2.svg"))
        Assert.assertEquals(matches.map { it.path },assets.channelEntries(listOf("A3Series"),"A3Series").map { it.path })
        val squirrel=assets.channelEntries(listOf("Squirrel2.es"),"Squirrel2.es")
        Assert.assertTrue(squirrel.isNotEmpty())
        Assert.assertTrue(squirrel.all { it.channelId=="Squirrel2.es" })
    }

    @Test fun bundledAssetCatalogIncludesAllNewLogoVariants(){
        val entries=AssetCatalog(RuntimeEnvironment.getApplication()).entries()
        Assert.assertEquals(entries.size,entries.map { it.path }.distinct().size)
        val names=entries.map { it.path.substringAfterLast('/') }.toSet()
        Assert.assertTrue(names.containsAll(listOf(
            "lh-tv-blanco.svg","lh-tv-margen-blanco.svg","telecinco-azul.svg",
            "telecinco-uhd-azul.svg","lasexta-uhd-blanco.svg","lasexta-solo.svg",
            "a3s-fondo-negro.svg","trece-margen-blanco.svg","logo-z-margen-blanco.svg",
            "tv3-uhd-hd-hdr.svg"
        )))
        Assert.assertTrue(entries.any { it.path.startsWith("tecnicos/") })
        Assert.assertTrue(entries.any { it.path.startsWith("radio/") })
    }
}
