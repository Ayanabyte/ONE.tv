package one.tv;

import static org.junit.Assert.*;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=30,application=android.app.Application.class)
public class CatalogTest {
 Catalog db;
 @Before public void init(){db=new Catalog(RuntimeEnvironment.getApplication());}
 String add(int k,String body)throws Exception{
  return db.update(k,"","Test","",new ByteArrayInputStream(body.getBytes("UTF-8")));
 }
 String guide(String title,String image){
  return "<tv><channel id='c'><display-name>Tele</display-name></channel><programme channel='c' start='20261215120000 +0000' stop='20261215130000 +0000'><title>"+title+"</title><icon src='"+image+"'/></programme></tv>";
 }
 @Test public void recurringArtworkDoesNotReplaceScheduleOrEpisode()throws Exception{
  String first=java.time.LocalDate.now().minusDays(2).toString(),last=java.time.LocalDate.now().minusDays(1).toString();
  String guide=guide("Otro programa","https://example.org/thumb.png").replace("</tv>",
   "<programme-artwork channel='c' title='betapodcast' first='"+first+"' last='"+last+"' poster='https://example.org/p.jpg' fanart='https://example.org/land.jpg'/>"+
   "<programme-artwork channel='c' title='sukha' first='"+last+"' last='"+last+"' fanart='https://example.org/unconfirmed.jpg'/></tv>");
  String source=add(2,guide);
  long start=Catalog.time("20261215120000 +0000"),end=Catalog.time("20261215130000 +0000");
  String[] channel={"c","Tele","",""};
  GridProgramme base=db.grid("tdt",channel,start,end).get(0);
  assertEquals("Otro programa",base.getTitle());
  assertEquals(1,db.rows("SELECT title FROM generic_artwork WHERE s=?",source).size());
  assertEquals("betapodcast",db.rows("SELECT title FROM generic_artwork WHERE s=?",source).get(0)[0]);
  assertEquals(1,db.rows("SELECT title FROM shows WHERE s=?",source).size());
 }
 @Test public void fullGuideReadsWindowAndProgrammeMetadata()throws Exception{
  String tv=add(0,"#EXTM3U\n#EXTINF:-1 tvg-id=\"c\",Tele\nhttps://example.org/tv");
  add(2,guide("Programa","https://example.org/thumb.png").replace("</programme>",
    "<rating system='ES'><value>12</value></rating><star-rating><value>7/10</value></star-rating>"
    + "<video><quality>UHD</quality></video><audio><stereo>Dolby Audio</stereo></audio>"
    + "<subtitles type='teletext'/><desc>Sinopsis</desc><sub-title>Marbella</sub-title>"
    + "<episode-num system='xmltv_ns'>1.3.0</episode-num><category>Serie</category>"
    + "<date>20211215</date><country>España</country><credits><director>Ana</director><actor>Luis</actor></credits>"
    + "<content-descriptor>Violencia</content-descriptor></programme>"));
  long start=Catalog.time("20261215113000 +0000"),end=Catalog.time("20261215133000 +0000");
  List<GridProgramme> results=db.grid(tv,new String[]{"c","Tele","",""},start,end);
  assertEquals(1,results.size());
  GridProgramme programme=results.get(0);
  assertEquals("12",programme.getAge());
  assertEquals("7/10",programme.getScore());
  assertEquals("UHD",programme.getQuality());
  assertEquals("SUB",programme.getAccessibility());
  assertEquals("Sinopsis",programme.getDescription());
  assertEquals("Marbella",programme.getSubtitle());
  assertEquals("T2 E4",programme.getEpisode());
  assertEquals("Serie",programme.getGenre());
  assertEquals("2021",programme.getYear());
  assertEquals("España",programme.getCountry());
  assertEquals("Dirección · Ana\nReparto · Luis",programme.getCredits());
  assertEquals("Violencia",programme.getDescriptors());
  assertEquals("https://example.org/thumb.png",programme.getImage());
 }

 @Test public void fullGuideMatchesTerrestrialAliasAndHonoursArtworkSetting()throws Exception{
  add(2,guide("Programa [COLOR tomato]T3[/COLOR]","https://example.org/thumb.png").replace(">Tele<",">Antena 3<"));
  long start=Catalog.time("20261215113000 +0000"),end=Catalog.time("20261215133000 +0000");
  String[] channel={"","A3 UHD","",""};
  assertEquals("https://example.org/thumb.png",db.grid("tdt",channel,start,end).get(0).getImage());
  assertEquals("Programa T3",db.grid("tdt",channel,start,end).get(0).getTitle());
  db.prefs.edit().putBoolean("epg",false).commit();
  assertEquals("",db.grid("tdt",channel,start,end).get(0).getImage());
 }

 @Test public void preparesGuideOnDiskAndHonoursManualTdtMapping()throws Exception{
  String source=add(2,guide("Programa",""));
  long time=Catalog.time("20261215123000 +0000");
  String id="tdt/input/7";
  db.prefs.edit().putString("map/tdt/"+source+"/"+id,"c").commit();
  Channels.Channel channel=new Channels.Channel(7L,"input","7","A3 UHD",7,Channels.Service.TV);
  ChannelGroup group=new ChannelGroup("antena3",Collections.singletonList(new Broadcast.Terrestrial(0,channel)),"");
  PreparedGuide prepared=new PreparedGuide(db);
  long day=PreparedGuideKt.guideDay(time,0);
  assertEquals("Programa",prepared.day(group,day,prepared.revision()).get(0).getTitle());
  assertEquals(1,db.rows("SELECT payload FROM prepared_epg").size());
  db.prefs.edit().putString("map/tdt/"+source+"/"+id,"-").commit();
  assertTrue(prepared.day(group,day,prepared.revision()).isEmpty());
 }

 @Test public void explicitEpgAssignmentAndUnassignmentControlGuide()throws Exception{
  String tv=add(0,"#EXTM3U\n#EXTINF:-1 tvg-id=\"c\",Tele\nhttps://example.org/tv");
  String first=add(2,guide("Primero","")),second=add(2,guide("Segundo",""));
  long now=Catalog.time("20261215123000 +0000");
  String[] channel={"c","Tele","",""};
  db.prefs.edit().putString("map/"+tv+"/"+first+"/c","c")
    .putString("map/"+tv+"/"+second+"/c","c").putString("map/primary/"+tv+"/c",second).commit();
  assertEquals("Segundo",db.current(tv,channel,now)[2]);
  db.prefs.edit().putString("map/block/"+tv+"/c","1").commit();
  assertTrue(db.grid(tv,channel,now-60000,now+60000).isEmpty());
  assertEquals("",db.current(tv,channel,now)[2]);
 }

 @Test public void explicitGuideSelectionOverridesScheduleDisabledOnlyForSelectedChannel()throws Exception{
  String generic=add(2,guide("Cine",""));
  String detailed=add(2,guide("Pelicula de prueba",""));
  long now=Catalog.time("20261215123000 +0000");
  String[] selected={"tdt/input/7","Tele","",""},other={"tdt/input/8","Tele","",""};
  db.prefs.edit().putBoolean("0/"+detailed,false).putBoolean("fillprogramtdt",true).commit();
  assertEquals("Cine",db.grid("tdt",selected,now-60000,now+60000).get(0).getTitle());
  db.prefs.edit().putString("map/tdt/"+detailed+"/"+selected[0],"c")
    .putString("map/primary/tdt/"+selected[0],detailed).commit();
  assertEquals("Pelicula de prueba",db.grid("tdt",selected,now-60000,now+60000).get(0).getTitle());
  assertEquals("Pelicula de prueba",db.current("tdt",selected,now)[2]);
  assertEquals("Cine",db.grid("tdt",other,now-60000,now+60000).get(0).getTitle());
  assertFalse(db.prefs.getBoolean("0/"+detailed,true));
  db.prefs.edit().putBoolean("on"+detailed,false).commit();
  assertEquals("Cine",db.grid("tdt",selected,now-60000,now+60000).get(0).getTitle());
 }

 @Test public void mixAndRecover()throws Exception{
  String tv=add(0,"#EXTM3U\n#EXTINF:-1 tvg-id=\"c\",Tele\nhttps://example.org/tv");
  String first=add(2,guide("Día","")),second=add(2,guide("Dia","photo"));
  String other=add(2,guide("Otro","wrong"));
  String[] ch={"c","Tele","",""};
  long now=Catalog.time("20261215123000 +0000");
  db.prefs.edit().putBoolean("0/"+second,false).putBoolean("2/"+first,false)
    .putString("2rank2",other+","+second).putString("guide"+tv,first).commit();
  assertEquals(Arrays.asList(other,second),db.order(2,2));
  assertEquals("photo",db.current(tv,ch,now)[4]);
  assertEquals("Otro",db.current("other",ch,nowWithPriority(other,now))[2]);
  db.prefs.edit().putString("map/"+tv+"/"+first+"/x","c").commit();
  try{db.update(2,first,"Test","",new ByteArrayInputStream("<tv/>".getBytes()));fail();}catch(IOException expected){}
  db.db.close();init();
  assertEquals("Día",db.current(tv,new String[]{"x","X","",""},now)[2]);
 }
 long nowWithPriority(String source,long now){
  db.prefs.edit().putString("guideother",source).commit();return now;
 }
 @Test public void independentPosterAndFanartFeeds()throws Exception{
  String tv=add(0,"#EXTM3U\n#EXTINF:-1 tvg-id=\"c\",Tele\nhttps://example.org/tv");
  String first=add(2,guide("Programa","").replace("</programme>",
    "<icon src='poster-a' width='300' height='450'/><image type='fanart'>wide-a</image></programme>"));
  String second=add(2,guide("Programa","").replace("</programme>",
    "<image type='poster' src='poster-b'/><icon src='wide-b' width='1280' height='720'/></programme>"));
  long now=Catalog.time("20261215123000 +0000");
  String[] channel={"c","Tele","",""};
  db.prefs.edit().putString("guide"+tv,first).putString("thumb"+tv,first)
    .putString("fanart"+tv,second).putBoolean("fill"+tv,false)
    .putBoolean("0/"+second,false).putString("map/"+tv+"/"+first+"/c","c").commit();
  assertEquals("poster-a",db.grid(tv,channel,now-60000,now+60000).get(0).getImage());
  assertEquals("poster-a",db.current(tv,channel,now)[4]);
  db.prefs.edit().putString("epg_artwork","fanart").commit();
  assertEquals("wide-b",db.grid(tv,channel,now-60000,now+60000).get(0).getImage());
  db.prefs.edit().putString("fanart"+tv,first).commit();
  assertEquals("wide-a",db.grid(tv,channel,now-60000,now+60000).get(0).getImage());
  db.prefs.edit().putString("fanart"+tv,"-").commit();
  assertEquals("",db.grid(tv,channel,now-60000,now+60000).get(0).getImage());
  db.prefs.edit().putString("fanarttdt",second).putBoolean("filltdt",false).commit();
  assertEquals("wide-b",db.grid("tdt",channel,now-60000,now+60000).get(0).getImage());
 }

 @Test public void retainsUntypedImagesAndHonoursLandscapeOrientation()throws Exception{
  String tv=add(0,"#EXTM3U\n#EXTINF:-1 tvg-id=\"c\",Tele\nhttps://example.org/tv");
  add(2,guide("Programa","https://example.org/a.jpg").replace("</programme>",
    "<icon src='https://example.org/b.jpg'/><image type='poster' orient='L'>https://example.org/c.jpg</image>"
    +"<image type='poster' orient='P'>https://example.org/d.jpg</image></programme>"));
  long now=Catalog.time("20261215123000 +0000");
  String[] channel={"c","Tele","",""};
  db.prefs.edit().putString("epg_artwork","fanart").commit();
  GridProgramme wide=db.grid(tv,channel,now-60000,now+60000).get(0);
  assertEquals("https://example.org/c.jpg",wide.getImage());
  assertEquals(Arrays.asList("https://example.org/a.jpg","https://example.org/b.jpg"),wide.getImageAlternatives());
  db.prefs.edit().putString("epg_artwork","poster").commit();
  GridProgramme portrait=db.grid(tv,channel,now-60000,now+60000).get(0);
  assertEquals("https://example.org/d.jpg",portrait.getImage());
  assertEquals(wide.getImageAlternatives(),portrait.getImageAlternatives());
 }

 @Test public void mobileUploads()throws Exception{
  String[] bodies={"#EXTM3U\n#EXTINF:-1,Tele\nhttps://example.org/tv","[playlist]\nFile1=https://example.org/radio",guide("News","")};
  for(int k=0;k<3;k++){
   int kind=k;
   try(Transfer t=new Transfer(java.net.InetAddress.getByName("127.0.0.1"))){
    Thread thread=new Thread(()->t.serve(db,kind,()->{}));thread.start();
    try(java.net.Socket client=new java.net.Socket("127.0.0.1",t.server.getLocalPort())){
     client.setSoTimeout(15000);
     String data="Test\ndata\n"+bodies[k];
     client.getOutputStream().write(("POST "+t.path+" HTTP/1.1\r\nX-One: upload\r\nContent-Length: "+data.length()+"\r\n\r\n"+data).getBytes());
     ByteArrayOutputStream response=new ByteArrayOutputStream();Catalog.copy(client.getInputStream(),response);
     assertTrue(response.toString().contains("Importada"));
    }
    thread.join(2000);assertTrue(t.server.isClosed());
   }
  }
  assertEquals(3,db.rows("SELECT id FROM sources").size());
 }
 @Test public void formats()throws Exception{
  String radio=add(1,"[playlist]\nFile1=https://example.org/a\nTitle1=Radio");
  assertEquals("Radio",db.rows("SELECT name FROM channels WHERE s=?",radio).get(0)[0]);
  ByteArrayOutputStream buf=new ByteArrayOutputStream();
  try(GZIPOutputStream gzip=new GZIPOutputStream(buf)){gzip.write(guide("Test","").getBytes());}
  db.update(2,"","Test","",new ByteArrayInputStream(buf.toByteArray()));
  assertEquals(1,db.rows("SELECT * FROM shows").size());
  try{add(0,"invalid");fail();}catch(IOException expected){}
 }

 @Test public void sharedAssetIdsResolveAllKnownChannelAliasesWithoutGuessing()throws Exception{
  String source=add(2,guide("Programa","").replace("id='c'","id='BeMad.es'")
    .replace("channel='c'","channel='BeMad.es'").replace(">Tele<",">Nombre distinto<"));
  assertEquals("BeMad.es",db.match("tdt",new String[]{"tdt/input/7","BeMad tv","",""},source));
  String neox=add(2,guide("Programa","").replace("id='c'","id='Neox.es'")
    .replace("channel='c'","channel='Neox.es'").replace(">Tele<",">Nombre distinto<"));
  assertEquals("Neox.es",db.match("tdt",new String[]{"tdt/input/8","Neox HD","",""},neox));
  String duplicate=add(2,"<tv><channel id='BeMad.es'><display-name>Be Mad</display-name></channel>"
      +"<channel id='other'><display-name>Be Mad</display-name></channel>"
      +"<programme channel='BeMad.es' start='20261215120000 +0000' stop='20261215130000 +0000'><title>Programa</title></programme></tv>");
  assertEquals("",db.match("tdt",new String[]{"tdt/input/9","Be Mad","",""},duplicate));
 }

 @Test public void explicitFieldChannelMappingsDoNotChangeSchedule()throws Exception{
  String tv=add(0,"#EXTM3U\n#EXTINF:-1 tvg-id=\"c\",Tele\nhttps://example.org/tv");
  String schedule=add(2,guide("Programa",""));
  String other=add(2,guide("Programa","").replace("id='c'","id='art'").replace("channel='c'","channel='art'")
    .replace(">Tele<",">Otro nombre<").replace("</channel>","<icon src='logo-b'/></channel>")
    .replace("</programme>","<desc>Descripción B</desc><image type='poster' src='poster-b'/><image type='fanart' src='wide-b'/></programme>"));
  long now=Catalog.time("20261215123000 +0000");
  String[] ch={"c","Tele","",""};
  db.prefs.edit().putString("guide"+tv,schedule).putBoolean("fill"+tv,false)
    .putString("map/field/1/"+tv+"/c",other).putString("map/image/1/"+tv+"/"+other+"/c","art")
    .putString("map/field/2/"+tv+"/c",other).putString("map/image/2/"+tv+"/"+other+"/c","art")
    .putString("map/field/3/"+tv+"/c",other).putString("map/image/3/"+tv+"/"+other+"/c","art")
    .putString("map/field/4/"+tv+"/c",other).putString("map/image/4/"+tv+"/"+other+"/c","art").commit();
  assertEquals("Programa",db.grid(tv,ch,now-60000,now+60000).get(0).getTitle());
  assertEquals("Descripción B",db.grid(tv,ch,now-60000,now+60000).get(0).getDescription());
  assertEquals("poster-b",db.grid(tv,ch,now-60000,now+60000).get(0).getImage());
  assertEquals("logo-b",db.current(tv,ch,now)[6]);
  db.prefs.edit().putString("epg_artwork","fanart").commit();
  assertEquals("wide-b",db.grid(tv,ch,now-60000,now+60000).get(0).getImage());
  db.prefs.edit().putBoolean("on"+other,false).commit();
  assertEquals("",db.grid(tv,ch,now-60000,now+60000).get(0).getImage());
 }
}
