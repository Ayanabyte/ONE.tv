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
  db.execSQL("CREATE TABLE IF NOT EXISTS sources(id INTEGER PRIMARY KEY AUTOINCREMENT,k INTEGER,name TEXT,url TEXT,stamp INTEGER,status TEXT,embedded TEXT)");
  db.execSQL("CREATE TABLE IF NOT EXISTS channels(s INTEGER,id TEXT,name TEXT,alias TEXT,logo TEXT,url TEXT,PRIMARY KEY(s,id))");
  db.execSQL("CREATE TABLE IF NOT EXISTS shows(s INTEGER,id TEXT,a INTEGER,b INTEGER,title TEXT,description TEXT,image TEXT,uid TEXT,PRIMARY KEY(s,id,a))");
 }
 static final String[] fields={"Programación","Descripciones","Miniaturas","Logotipos"};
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
 List<String> order(int k,int f){
  List<String> ids=new ArrayList<>();
  for(String[] r:rows("SELECT id FROM sources WHERE k=? ORDER BY id",""+k))
   if(flag("on"+r[0])&&(f<0||flag(f+"/"+r[0])))ids.add(r[0]);
  List<String> saved=Arrays.asList(prefs.getString(k+"rank"+f,"").split(","));
  ids.sort(Comparator.comparingInt(i->saved.contains(i)?saved.indexOf(i):Integer.MAX_VALUE));
  return ids;
 }
 void remove(String id){
  for(String table:new String[]{"channels","shows"})db.delete(table,"s=?",new String[]{id});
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
     if(id.isEmpty()){
      ContentValues values=new ContentValues();values.put("k",k);
      id=""+db.insertOrThrow("sources",null,values);
     }
     remove(id);
     String embedded="";
     if(k==2)xml(id,data);else embedded=playlist(k,id,data);
     db.execSQL("UPDATE sources SET name=?,url=?,stamp=?,status='Correcta',embedded=? WHERE id=?",new Object[]{name,url,System.currentTimeMillis(),embedded,id});
     db.setTransactionSuccessful();
    }finally{db.endTransaction();}
   }
   return id;
  }catch(Exception e){
   db.execSQL("UPDATE sources SET status='Error de lectura o formato' WHERE id=?",new Object[]{id});
   throw e;
  }finally{tmp.delete();}
 }
 void refresh(){
  for(String[] r:rows("SELECT id,k,name,url,stamp FROM sources WHERE url!=''")){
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
   boolean show="programme".equals(p.getName());
   if(!show&&!"channel".equals(p.getName()))continue;
   String id=p.getAttributeValue(null,show?"channel":"id"),name="",desc="",icon="",uid="";
   String a=p.getAttributeValue(null,"start"),b=p.getAttributeValue(null,"stop");
   while(p.next()!=1&&!(p.getEventType()==3&&p.getDepth()==2)){
    if(p.getEventType()!=2||p.getDepth()!=3)continue;
    String tag=p.getName();
    if(tag.equals(show?"title":"display-name")&&name.isEmpty())name=p.nextText();
    else if(tag.equals("desc"))desc=p.nextText();
    else if(tag.equals("icon"))icon=p.getAttributeValue(null,"src");
    else if(tag.equals("image")&&(icon==null||icon.isEmpty()))icon=p.nextText();
    else if(tag.equals("episode-num")&&"dd_progid".equals(p.getAttributeValue(null,"system")))uid=p.nextText();
   }
   if(id==null||name.isEmpty())continue;
   if(show){
    if(a==null||b==null)continue;
    long start=time(a),end=time(b);if(end<=start)continue;
    db.execSQL("INSERT OR IGNORE INTO shows VALUES(?,?,?,?,?,?,?,?)",new Object[]{s,id,start,end,name,desc,icon,uid});
    db.execSQL("INSERT OR IGNORE INTO channels VALUES(?,?,?,'','','')",new Object[]{s,id,id});
   }else db.execSQL("INSERT OR REPLACE INTO channels VALUES(?,?,?,'',?,'')",new Object[]{s,id,name,icon});
   count++;
  }
  if(count==0)throw new IOException();
 }
 static String norm(String x){return Normalizer.normalize(x,Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");}
 String match(String list,String[] ch,String source){
  String manual=prefs.getString("map/"+list+"/"+source+"/"+ch[0],"");
  if(manual.equals("-"))return "";
  if(!manual.isEmpty()||!flag("auto"+list))return manual;
  String result="";
  try(Cursor c=db.rawQuery("SELECT id,name FROM channels WHERE s=?",new String[]{source})){
   while(c.moveToNext()){
    String id=c.getString(0),n=norm(c.getString(1));
    if(id.equals(ch[0]))return id;
    if(!n.isEmpty()&&(n.equals(norm(ch[1]))||n.equals(norm(ch[2]))))result=result.isEmpty()?id:"?";
   }
  }
  return result.equals("?")?"":result;
 }
 List<String> ranked(String list,int f){
  List<String> ids=order(2,f);
  String preferred=prefs.getString((f==2?"thumb":"guide")+list,"");
  if(preferred.equals("-"))ids.clear();
  else if(!preferred.isEmpty()){
   boolean found=ids.remove(preferred);
   if(!flag("fill"+list))ids.clear();
   if(found)ids.add(0,preferred);
  }
  if(!flag("fill"+list)&&ids.size()>1)return ids.subList(0,1);
  return ids;
 }
 // Resolve a single time slot on the worker, preserving the winning title and bounds.
 String[] current(String list,String[] ch,long now){
  String[] result={"","","","","","",ch[3]};
  for(int f=0;f<4;f++){
   if(f==2&&!flag("images"))continue;
   for(String source:ranked(list,f)){
    String id=match(list,ch,source);if(id.isEmpty())continue;
    if(f==3){
     List<String[]> logos=rows("SELECT logo FROM channels WHERE s=? AND id=? AND logo!=''",source,id);
     if(!logos.isEmpty()){result[6]=logos.get(0)[0];break;}
    }else{
     long lo=f==0?now:Long.parseLong(result[0]),hi=f==0?now+1:Long.parseLong(result[1]);
     List<String[]> hits=rows("SELECT a,b,title,description,image,uid FROM shows WHERE s=? AND id=? AND a<? AND b>? ORDER BY a DESC",source,id,""+hi,""+lo);
     if(f==0&&!hits.isEmpty()){System.arraycopy(hits.get(0),0,result,0,3);result[5]=hits.get(0)[5];break;}
     if(f>0){
      String value="";
      for(String[] r:hits){
       long a=Long.parseLong(r[0]),b=Long.parseLong(r[1]);
       if(!norm(r[2]).equals(norm(result[2]))||norm(r[2]).isEmpty()||(!r[5].isEmpty()&&!result[5].isEmpty()&&!r[5].equals(result[5])))continue;
       if((Math.min(b,hi)-Math.max(a,lo))*2<Math.max(b-a,hi-lo))continue;
       if(!value.isEmpty()){value="";break;}value=r[f+2];
      }
      if(!value.isEmpty()){result[f+2]=value;break;}
     }
    }
   }
   if(f==0&&result[0].isEmpty())f=2;
  }
  return result;
 }
}
