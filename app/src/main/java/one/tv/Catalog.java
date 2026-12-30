package one.tv;

import android.content.*;
import android.database.*;
import android.database.sqlite.*;
import android.net.Uri;
import android.util.Xml;
import org.xmlpull.v1.XmlPullParser;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import java.util.zip.*;
import java.text.*;

final class Catalog {
 static final ExecutorService worker=Executors.newSingleThreadExecutor();
 static Catalog instance;
 static synchronized Catalog open(Context c){
  if(instance==null)instance=new Catalog(c.getApplicationContext());
  return instance;
 }
 final Context ctx;
 final SharedPreferences prefs;
 final SQLiteDatabase db;
 Catalog(Context c){
  ctx=c;
  prefs=one.tv.system.preferences.OnePreferences.sources(c);
  db=c.openOrCreateDatabase("catalog",0,null);
  db.enableWriteAheadLogging();
  db.execSQL("CREATE TABLE IF NOT EXISTS cinema_archive(s INTEGER,id TEXT,template TEXT,days INTEGER,PRIMARY KEY(s,id))");
  db.execSQL("CREATE TABLE IF NOT EXISTS prepared_epg(channel TEXT,day INTEGER,revision TEXT,payload TEXT,PRIMARY KEY(channel,day))");
  db.execSQL("CREATE TABLE IF NOT EXISTS sources(id INTEGER PRIMARY KEY AUTOINCREMENT,k INTEGER,name TEXT,url TEXT,stamp INTEGER,status TEXT,embedded TEXT)");
  db.execSQL("CREATE TABLE IF NOT EXISTS channels(s INTEGER,id TEXT,name TEXT,alias TEXT,logo TEXT,url TEXT,PRIMARY KEY(s,id))");
  db.execSQL("CREATE TABLE IF NOT EXISTS shows(s INTEGER,id TEXT,a INTEGER,b INTEGER,title TEXT,description TEXT,image TEXT,uid TEXT,PRIMARY KEY(s,id,a))");
  db.execSQL("CREATE TABLE IF NOT EXISTS show_artwork(s INTEGER,id TEXT,a INTEGER,poster TEXT,fanart TEXT,PRIMARY KEY(s,id,a))");
  db.execSQL("CREATE TABLE IF NOT EXISTS show_image_options(s INTEGER,id TEXT,a INTEGER,posters TEXT,fanarts TEXT,unknowns TEXT,PRIMARY KEY(s,id,a))");
  db.execSQL("CREATE TABLE IF NOT EXISTS generic_artwork(s INTEGER,id TEXT,title TEXT,poster TEXT,fanart TEXT,last TEXT,PRIMARY KEY(s,id,title))");
  db.execSQL("CREATE TABLE IF NOT EXISTS show_editorial(s INTEGER,id TEXT,a INTEGER,subtitle TEXT,episode TEXT,genre TEXT,year TEXT,country TEXT,credits TEXT,descriptors TEXT,PRIMARY KEY(s,id,a))");
  db.execSQL("CREATE TABLE IF NOT EXISTS show_details(s INTEGER,id TEXT,a INTEGER,age TEXT,score TEXT,quality TEXT,audio TEXT,accessibility TEXT,PRIMARY KEY(s,id,a))");
  restoreKnownEpgUrls();
 }
 // Recover only known, previously configured public feeds. Never overwrite another saved URL.
 static String knownEpgUrl(String name){
  switch(norm(name==null?"":name)){
   case "sincroguia":
   case "sincroguiafanarts":
   case "sincroguiafanart":
    return "https://raw.githubusercontent.com/Ayanabyte/OneTV-EPG/main/output/epg.xml.gz";
   case "tdtchannels":
    return "https://www.tdtchannels.com/epg/TV.xml.gz";
   default:return "";
  }
 }
 void restoreKnownEpgUrls(){
  for(String[] r:rows("SELECT id,name FROM sources WHERE k=2 AND (url IS NULL OR trim(url)='')")){
   String address=knownEpgUrl(r[1]);
   if(!address.isEmpty())db.execSQL("UPDATE sources SET url=? WHERE id=? AND k=2 AND (url IS NULL OR trim(url)='')",new Object[]{address,r[0]});
  }
 }
 static boolean webUrl(String address){return address!=null&&(address.startsWith("https://")||address.startsWith("http://"));}

 static final String[] fields={"Programación","Descripciones","Póster","Logotipos","Fanart"};
 boolean flag(String key){return prefs.getBoolean(key,true);}
 List<String[]> rows(String sql,String...args){
  List<String[]> out=new ArrayList<>();
  try(Cursor c=db.rawQuery(sql,args)){
   while(c.moveToNext()){
    String[] r=new String[c.getColumnCount()];
    for(int i=0;i<r.length;i++)r[i]=c.isNull(i)?"":c.getString(i);
    out.add(r);
   }
  }
  return out;
 }
 private final GuideResolver guides=new GuideResolver(this);
 GuideResolver guideResolver(){return guides;}
 List<String> order(int k,int f){return guides.order(k,f);}
 void remove(String id){
  for(String table:new String[]{"cinema_archive","channels","shows","show_details","show_editorial","show_artwork","show_image_options","generic_artwork"})db.delete(table,"s=?",new String[]{id});
 }
 static String attr(String line,String key){
  Matcher m=Pattern.compile("(?i)(?:^|\\s)"+key+"=\"([^\"]+)\"").matcher(line);
  return m.find()?m.group(1):"";
 }
 static void copy(InputStream in,OutputStream out)throws IOException{
  byte[] buf=new byte[32768];int n;
  while((n=in.read(buf))!=-1)out.write(buf,0,n);
 }
 static InputStream limited(InputStream in,long max){
  return new FilterInputStream(in){
   long left=max;
   public int read(byte[] b,int off,int n)throws IOException{
    int got=super.read(b,off,n);
    if(got>0&&(left-=got)<0)throw new IOException();
    return got;
   }
   public int read()throws IOException{
    int x=super.read();
    if(x>=0&&--left<0)throw new IOException();
    return x;
   }
  };
 }
 static InputStream remote(String url)throws Exception{
  HttpURLConnection h=(HttpURLConnection)new URL(url).openConnection();
  h.setConnectTimeout(8000);h.setReadTimeout(15000);
  return h.getInputStream();
 }
 String update(int k,String id,String name,String url,InputStream upload)throws Exception{
  return update(k,id,name,url,upload,false);
 }
 String update(int k,String id,String name,String url,InputStream upload,boolean existingOnly)throws Exception{
  File tmp=File.createTempFile("src","tmp",ctx.getCacheDir());
  try{
   try(InputStream in=upload!=null?upload:url.startsWith("content:")?ctx.getContentResolver().openInputStream(Uri.parse(url)):remote(url);
       OutputStream out=new FileOutputStream(tmp)){
    copy(limited(in,64L<<20),out);
   }
   try(BufferedInputStream raw=new BufferedInputStream(new FileInputStream(tmp))){
    raw.mark(2);boolean gz=raw.read()==31&&raw.read()==139;raw.reset();
    InputStream data=limited(gz?new GZIPInputStream(raw):raw,256L<<20);
    db.beginTransaction();
    try{
     if(existingOnly&&rows("SELECT id FROM sources WHERE id=? AND url=?",id,url).isEmpty())return "";
     String savedUrl=url;
     if(k==2&&!existingOnly){
      // A file can replace the cached XML without changing its configured download origin.
      List<String[]> previous=rows("SELECT url FROM sources WHERE id=? AND k=2",id);
      String old=previous.isEmpty()?"":previous.get(0)[0];
      if(!webUrl(url)&&webUrl(old))savedUrl=old;
      else if(url.isEmpty()&&!old.isEmpty())savedUrl=old;
      if(savedUrl.isEmpty())savedUrl=knownEpgUrl(name);
     }
     if(id.isEmpty()){
      ContentValues values=new ContentValues();values.put("k",k);
      id=""+db.insertOrThrow("sources",null,values);
     }
     remove(id);
     String embedded="";
     if(k==2)xml(id,data);else embedded=playlist(k,id,data);
     if(existingOnly)db.execSQL("UPDATE sources SET stamp=?,status='Correcta',embedded=? WHERE id=?",new Object[]{System.currentTimeMillis(),embedded,id});
     else db.execSQL("UPDATE sources SET name=?,url=?,stamp=?,status='Correcta',embedded=? WHERE id=?",new Object[]{name,savedUrl,System.currentTimeMillis(),embedded,id});
     db.setTransactionSuccessful();
    }finally{db.endTransaction();}
   }
   GuideRowsCache.invalidate();
   return id;
  }catch(Exception e){
   if(existingOnly)db.execSQL("UPDATE sources SET status='Error de lectura o formato' WHERE id=? AND url=?",new Object[]{id,url});
   else db.execSQL("UPDATE sources SET status='Error de lectura o formato' WHERE id=?",new Object[]{id});
   throw e;
  }finally{tmp.delete();}
 }
 void refresh(){
  // EPG imports share the manual/automatic background queue in ManualGuideRefresh.
  for(String[] r:rows("SELECT id,k,name,url,stamp FROM sources WHERE k<>2 AND url!='' AND url!='native://tdt'")){
   int hours=prefs.getInt("hours"+r[0],24);
   if(hours>0&&flag("on"+r[0])&&System.currentTimeMillis()-Long.parseLong(r[4])>=hours*3600000L)
    try{update(Integer.parseInt(r[1]),r[0],r[2],r[3],null);}catch(Exception ignored){}
  }
 }
 String playlist(int k,String s,InputStream in)throws Exception{
  BufferedReader reader=new BufferedReader(new InputStreamReader(in,"UTF-8"));
  String meta="",epg="",line;
  Map<String,String> pls=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
  int count=0;
  while((line=reader.readLine())!=null){
   line=line.replace("\ufeff","").trim();
   if(line.length()>65536)throw new IOException();
   if(line.startsWith("#EXTM3U")){
    epg=attr(line,"url-tvg");if(epg.isEmpty())epg=attr(line,"x-tvg-url");
   }else if(line.startsWith("#EXTINF"))meta=line;
   else if(line.startsWith("#EXT-X-TARGETDURATION"))throw new IOException();
   else if(k==1&&line.matches("(?i)(File|Title)\\d+=.*")){
    int eq=line.indexOf('=');pls.put(line.substring(0,eq),line.substring(eq+1));
   }else if(line.matches("(?i)https?://\\S+")){
    String radio=attr(meta,"radio");
    if(radio.isEmpty()||((radio.equalsIgnoreCase("true")||radio.equals("1"))==(k==1))){
     channel(s,meta,meta.substring(meta.lastIndexOf(',')+1),line,++count);
    }
    meta="";
   }
  }
  for(String key:pls.keySet())if(key.toLowerCase(Locale.ROOT).startsWith("file")&&pls.get(key).matches("(?i)https?://\\S+"))
   channel(s,"",pls.getOrDefault("Title"+key.substring(4),""),pls.get(key),++count);
  if(count==0)throw new IOException();
  return epg;
 }
 void channel(String s,String meta,String name,String url,int n){
  String id=attr(meta,"tvg-id"),alias=attr(meta,"tvg-name");
  if(name.isEmpty()||name.contains("://"))name="Canal "+n;
  if(id.isEmpty())id=alias.isEmpty()?name:alias;
  db.execSQL("INSERT OR IGNORE INTO channels VALUES(?,?,?,?,?,?)",new Object[]{s,id,name,alias,attr(meta,"tvg-logo"),url});
  String template=attr(meta,"catchup-source");
  if(!template.isEmpty()){
   if("append".equalsIgnoreCase(attr(meta,"catchup")))template=url+template;
   db.execSQL("INSERT OR REPLACE INTO cinema_archive VALUES(?,?,?,?)",new Object[]{s,id,template,attr(meta,"catchup-days")});
  }
 }
 static long time(String v)throws Exception{
  String x=v.trim().replace(" ","");
  if(x.length()==14)x+="+0000";
  SimpleDateFormat fmt=new SimpleDateFormat("yyyyMMddHHmmssZ",Locale.US);
  fmt.setLenient(false);return fmt.parse(x).getTime();
 }
 void xml(String s,InputStream in)throws Exception{
  XmlPullParser p=Xml.newPullParser();p.setInput(in,null);
  if(p.nextTag()!=2||!"tv".equals(p.getName()))throw new IOException();
  int count=0;
  while(p.next()!=1){
   if(p.getEventType()!=2||p.getDepth()!=2)continue;
   if("programme-artwork".equals(p.getName())){genericArtwork(s,p);continue;}
   boolean show="programme".equals(p.getName());
   if(!show&&!"channel".equals(p.getName()))continue;
   String id=p.getAttributeValue(null,show?"channel":"id"),name="",desc="",icon="",uid="",poster="",fanart="";
   Set<String> posters=new LinkedHashSet<>(),fanarts=new LinkedHashSet<>(),unknowns=new LinkedHashSet<>();
   String age="",score="",quality="",audio="";
   Set<String> accessibility=new LinkedHashSet<>();
   Set<String> descriptors=new LinkedHashSet<>();
   String subtitle="",episode="",genre="",year="",country="",credits="";
   String a=p.getAttributeValue(null,"start"),b=p.getAttributeValue(null,"stop");
   while(p.next()!=1&&!(p.getEventType()==3&&p.getDepth()==2)){
    if(p.getEventType()!=2||p.getDepth()!=3)continue;
    String tag=p.getName();
    if(tag.equals(show?"title":"display-name")&&name.isEmpty())name=p.nextText();
    else if(tag.equals("desc"))desc=p.nextText();
    else if(tag.equals("icon")||tag.equals("image")||(show&&Arrays.asList("poster","fanart","backdrop").contains(tag))){
     String type=artworkType(p);
     String src=p.getAttributeValue(null,"src");
     if(src==null||src.isEmpty())src=p.getAttributeValue(null,"href");
     if(src==null||src.isEmpty())src=p.getAttributeValue(null,"url");
     if((src==null||src.isEmpty())&&!tag.equals("icon"))src=p.nextText();
     if(src!=null&&!src.trim().isEmpty()){
      src=src.trim();
      if(show&&type.isEmpty()){
       if(tag.equals("poster"))type="poster";
       else if(tag.equals("fanart")||tag.equals("backdrop"))type="fanart";
       else type=artworkUrlType(src);
      }
      if(show&&src.length()<=4096){
       Set<String> options=type.equals("poster")?posters:type.equals("fanart")?fanarts:unknowns;
       if(options.size()<8)options.add(src);
      }
      if(show&&type.equals("poster")){if(poster.isEmpty())poster=src;}
      else if(show&&type.equals("fanart")){if(fanart.isEmpty())fanart=src;}
      else if(icon.isEmpty())icon=src;
     }
    }
    else if(show&&tag.equals("sub-title")&&subtitle.isEmpty())subtitle=p.nextText().trim();
    else if(show&&tag.equals("category")&&genre.isEmpty())genre=p.nextText().trim();
    else if(show&&tag.equals("country")&&country.isEmpty())country=p.nextText().trim();
    else if(show&&tag.equals("date")&&year.isEmpty()){
     String date=p.nextText().trim();
     if(date.matches("[0-9]{4}([0-9]{4})?"))year=date.substring(0,4);
    }
    else if(show&&tag.equals("credits"))credits=credits(p);
    else if(show&&tag.equals("content-descriptor")){
     String level=p.getAttributeValue(null,"severity");
     if(level==null)level=p.getAttributeValue(null,"level");
     String descriptor=p.nextText().trim();
     if(!descriptor.isEmpty()&&level!=null&&level.matches("[a-zA-Z0-3]{1,10}"))descriptor+=":"+level;
     if(!descriptor.isEmpty()&&descriptor.length()<=80&&descriptors.size()<16)descriptors.add(descriptor);
    }
    else if(show&&tag.equals("episode-num")&&"xmltv_ns".equals(p.getAttributeValue(null,"system")))
     episode=episode(p.nextText());
    else if(show&&tag.equals("rating")&&age.isEmpty())age=detail(p,"value");
    else if(show&&tag.equals("star-rating")&&score.isEmpty())score=detail(p,"value");
    else if(show&&tag.equals("video"))quality=detail(p,"quality");
    else if(show&&tag.equals("audio"))audio=detail(p,"stereo");
    else if(show&&tag.equals("subtitles")){
     String type=p.getAttributeValue(null,"type");
     accessibility.add("deaf-signed".equalsIgnoreCase(type)?"SIGN":"SUB");
    }
    else if(show&&(tag.equals("audio-described")||tag.equals("audio-description")))accessibility.add("AD");
    else if(tag.equals("episode-num")&&"dd_progid".equals(p.getAttributeValue(null,"system")))uid=p.nextText();
   }
   if(id==null||name.isEmpty())continue;
   if(show){
    if(a==null||b==null)continue;
    long start=time(a),end=time(b);if(end<=start)continue;
    db.execSQL("INSERT OR IGNORE INTO shows VALUES(?,?,?,?,?,?,?,?)",new Object[]{s,id,start,end,name,desc,icon,uid});
    if(!poster.isEmpty()||!fanart.isEmpty())db.execSQL("INSERT OR IGNORE INTO show_artwork VALUES(?,?,?,?,?)",new Object[]{s,id,start,poster,fanart});
    if(!posters.isEmpty()||!fanarts.isEmpty()||!unknowns.isEmpty())
     db.execSQL("INSERT OR IGNORE INTO show_image_options VALUES(?,?,?,?,?,?)",new Object[]{s,id,start,
      new org.json.JSONArray(posters).toString(),new org.json.JSONArray(fanarts).toString(),new org.json.JSONArray(unknowns).toString()});
    if(!age.isEmpty()||!score.isEmpty()||!quality.isEmpty()||!audio.isEmpty()||!accessibility.isEmpty())
     db.execSQL("INSERT OR IGNORE INTO show_details VALUES(?,?,?,?,?,?,?,?)",new Object[]{s,id,start,age,score,quality,audio,String.join(",",accessibility)});
    if(!subtitle.isEmpty()||!episode.isEmpty()||!genre.isEmpty()||!year.isEmpty()||!country.isEmpty()||!credits.isEmpty()||!descriptors.isEmpty())
     db.execSQL("INSERT OR IGNORE INTO show_editorial VALUES(?,?,?,?,?,?,?,?,?,?)",
        new Object[]{s,id,start,subtitle,episode,genre,year,country,credits,String.join("|",descriptors)});
    db.execSQL("INSERT OR IGNORE INTO channels VALUES(?,?,?,'','','')",new Object[]{s,id,id});
   }else db.execSQL("INSERT OR REPLACE INTO channels VALUES(?,?,?,'',?,'')",new Object[]{s,id,name,icon});
   count++;
  }
  if(count==0)throw new IOException();
 }
 private void genericArtwork(String s,XmlPullParser p){
  String channel=Objects.toString(p.getAttributeValue(null,"channel"),"");
  String title=norm(Objects.toString(p.getAttributeValue(null,"title"),""));
  String poster=Objects.toString(p.getAttributeValue(null,"poster"),"");
  String fanart=Objects.toString(p.getAttributeValue(null,"fanart"),"");
  String first=Objects.toString(p.getAttributeValue(null,"first"),"");
  String last=Objects.toString(p.getAttributeValue(null,"last"),"");
  if(channel.isEmpty()||channel.length()>256||title.isEmpty()||title.length()>256)return;
  try{
   java.time.LocalDate start=java.time.LocalDate.parse(first),end=java.time.LocalDate.parse(last),now=java.time.LocalDate.now();
   if(!start.isBefore(end)||end.isBefore(now.minusDays(14))||end.isAfter(now.plusDays(3)))return;
  }catch(java.time.DateTimeException ignored){return;}
  if(!webUrl(poster)||poster.length()>4096)poster="";
  if(!webUrl(fanart)||fanart.length()>4096)fanart="";
  if(poster.isEmpty()&&fanart.isEmpty())return;
  db.execSQL("INSERT OR REPLACE INTO generic_artwork VALUES(?,?,?,?,?,?)",new Object[]{s,channel,title,poster,fanart,last});
 }
 private static String artworkUrlType(String url){
  String path=url.toLowerCase(Locale.ROOT).split("[?#]",2)[0];
  if(path.matches(".*(?:^|[/_.-])(?:poster|posters|portrait)(?:[/_.-]|$).*"))return "poster";
  if(path.matches(".*(?:^|[/_.-])(?:fanart|backdrop|backdrops|landscape)(?:[/_.-]|$).*"))return "fanart";
  return "";
 }
 private static String artworkType(XmlPullParser p){
  String type=Objects.toString(p.getAttributeValue(null,"type"),"").toLowerCase(Locale.ROOT);
  String orient=Objects.toString(p.getAttributeValue(null,"orient"),Objects.toString(p.getAttributeValue(null,"orientation"),"")).toLowerCase(Locale.ROOT);
  try{
   int w=Integer.parseInt(p.getAttributeValue(null,"width")),h=Integer.parseInt(p.getAttributeValue(null,"height"));
   if(w>0&&h>0){if(w<h)return "poster";if(w>h)return "fanart";}
  }catch(NumberFormatException ignored){}
  if(Arrays.asList("p","portrait","vertical").contains(orient))return "poster";
  if(Arrays.asList("l","landscape","horizontal").contains(orient))return "fanart";
  if(Arrays.asList("poster","portrait","cover","vertical").contains(type))return "poster";
  if(Arrays.asList("fanart","backdrop","background","landscape","horizontal","banner").contains(type))return "fanart";
  return "";
 }
 private static String episode(String value){
  Matcher match=Pattern.compile("^(\\d{0,6})(?:/\\d+)?\\s*\\.\\s*(\\d{0,6})(?:/\\d+)?").matcher(value.trim());
  if(!match.find())return "";
  List<String> bits=new ArrayList<>(2);
  if(!match.group(1).isEmpty())bits.add("T"+(Integer.parseInt(match.group(1))+1));
  if(!match.group(2).isEmpty())bits.add("E"+(Integer.parseInt(match.group(2))+1));
  return String.join(" ",bits);
 }
 private static String credits(XmlPullParser p)throws Exception{
  int depth=p.getDepth();
  List<String> directors=new ArrayList<>(),actors=new ArrayList<>();
  while(p.next()!=XmlPullParser.END_DOCUMENT){
   if(p.getEventType()==XmlPullParser.END_TAG&&p.getDepth()==depth)break;
   if(p.getEventType()!=XmlPullParser.START_TAG||p.getDepth()!=depth+1)continue;
   List<String> target="director".equals(p.getName())?directors:"actor".equals(p.getName())?actors:null;
   if(target==null)continue;
   String name=p.nextText().trim();
   if(!name.isEmpty()&&name.length()<=100&&target.size()<6)target.add(name);
  }
  List<String> result=new ArrayList<>(2);
  if(!directors.isEmpty())result.add("Dirección · "+String.join(", ",directors));
  if(!actors.isEmpty())result.add("Reparto · "+String.join(", ",actors));
  return String.join("\n",result);
 }
 private static String detail(XmlPullParser p,String tag)throws Exception{
  int depth=p.getDepth();
  String result="";
  while(p.next()!=XmlPullParser.END_DOCUMENT){
   if(p.getEventType()==XmlPullParser.END_TAG&&p.getDepth()==depth)break;
   if(p.getEventType()==XmlPullParser.START_TAG&&p.getDepth()==depth+1&&tag.equals(p.getName())){
    String value=p.nextText().trim();
    if(result.isEmpty()&&value.length()<=80)result=value;
   }
  }
  return result;
 }
 static String norm(String x){return Normalizer.normalize(x,Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");}
 String match(String list,String[] ch,String source){return guides.match(list,ch,source);}
 List<GridProgramme> grid(String list,String[] ch,long start,long end){return guides.grid(list,ch,start,end);}
 String[] current(String list,String[] ch,long now){return guides.current(list,ch,now);}
}
