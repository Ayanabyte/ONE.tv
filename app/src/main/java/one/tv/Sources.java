package one.tv;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import android.widget.*;
import android.view.*;
import java.util.*;
import java.io.*;

public class Sources extends Activity {
 static final String[] titles={"Televisión IPTV","Radio IPTV","EPG"};
 Catalog db;
 int kind;
 String editing="",pending="";
 volatile Transfer transfer;
 AlertDialog qr;
 LinearLayout page;
 Runnable back;
 interface Work{void run()throws Exception;}
 void work(Work action){
  Catalog.worker.execute(()->{
   try{action.run();}catch(Exception e){ui(()->toast("Comprueba la conexión, los permisos o el formato del archivo"));}
  });
 }
 void ui(Runnable r){runOnUiThread(()->{if(!isFinishing()&&!isDestroyed())r.run();});}
 void toast(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
 public void onCreate(Bundle b){
  super.onCreate(b);
  if(b!=null){kind=b.getInt("k");editing=b.getString("id","");pending=b.getString("n","");}
  work(()->{db=Catalog.open(this);ui(this::home);});
 }
 protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("k",kind);b.putString("id",editing);b.putString("n",pending);}
 void start(String title,Runnable parent){
  back=parent;
  ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(0xff000000);
  page=new LinearLayout(this);page.setOrientation(1);page.setPadding(48,24,48,48);
  scroll.addView(page);setContentView(scroll);
  TextView h=new TextView(this);h.setText(title);h.setTextSize(24);h.setTextColor(-1);page.addView(h);
 }
 void add(String label,Runnable action){
  Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setGravity(Gravity.CENTER_VERTICAL);b.setPadding(24,12,24,12);
  b.setBackgroundColor(0xff171d22);b.setTextColor(-1);
  b.setOnFocusChangeListener((v,on)->{b.setBackgroundColor(on?-1:0xff171d22);b.setTextColor(on?0xff000000:-1);});
  b.setOnClickListener(v->action.run());page.addView(b);
  if(page.getChildCount()==2)b.requestFocus();
 }
 public void onBackPressed(){if(back==null)finish();else back.run();}
 void home(){
  start("Fuentes",null);
  for(int i=0;i<3;i++){
   int k=i;
   if(i<2)add(i==0?"Televisión TDT":"Radio TDT",()->tdt(k==1));
   add(titles[i],()->{kind=k;list();});
  }
 }
 void tdt(boolean radio){
  start(radio?"Radio TDT":"Televisión TDT",this::home);
  LinearLayout target=page;
  work(()->{
   ArrayList<Channels.Channel> found=Channels.load(this,radio);
   ui(()->{if(page==target){
    add("Volver a leer · "+found.size(),()->tdt(radio));
    for(Channels.Channel c:found)add(c.label(),()->toast(c.label()));
   }});
  });
 }
 String name(String id){
  List<String[]> names=db.rows("SELECT name FROM sources WHERE id=?",id);
  return names.isEmpty()?"":names.get(0)[0];
 }
 void list(){
  start(titles[kind],this::home);
  add("Añadir mediante QR",this::qr);
  add("Añadir URL",()->input("Nombre","",false,n->url("",n)));
  add("Añadir archivo",()->input("Nombre","",false,n->file("",n)));
  if(kind==2){
   add("Miniaturas de programas",this::images);
   for(int i=0;i<4;i++){int f=i;add("Prioridad · "+Catalog.fields[i],()->rank(f));}
  }else add("Prioridad de listas",()->rank(-1));
  for(String[] r:db.rows("SELECT id,name,status,stamp FROM sources WHERE k=?",""+kind))
   add(r[1]+" · "+(db.flag("on"+r[0])?r[2]:"Desactivada")+" · "+new Date(Long.parseLong(r[3])),()->detail(r[0]));
 }
 void input(String title,String old,boolean secret,java.util.function.Consumer<String> action){
  EditText e=new EditText(this);e.setSingleLine();if(secret)e.setInputType(129);e.setText(old);
  new AlertDialog.Builder(this).setTitle(title).setView(e).setPositiveButton("Aceptar",(d,w)->{
   String v=e.getText().toString().trim();
   if(!v.isEmpty()&&(secret?v.matches("https?://\\S+"):!v.contains("://")))action.accept(v);else toast("Valor incorrecto");
  }).setNegativeButton("Cancelar",null).show();
 }
 void url(String id,String n){input("URL HTTP o HTTPS","",true,v->save(id,n,v));}
 void file(String id,String n){
  editing=id;pending=n;
  try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),7);}
  catch(Exception e){toast("No hay selector de archivos. Usa QR o URL");}
 }
 protected void onActivityResult(int request,int result,Intent data){
  super.onActivityResult(request,result,data);
  if(result==RESULT_OK&&data!=null&&data.getData()!=null){
   try{getContentResolver().takePersistableUriPermission(data.getData(),1);}catch(Exception ignored){}
   save(editing,pending,data.getData().toString());
  }
 }
 void save(String id,String n,String url){
  int k=kind;LinearLayout target=page;toast("Procesando…");
  work(()->{db.update(k,id,n,url,null);ui(()->{toast("Fuente actualizada");if(page==target)list();});});
 }
 void toggle(String title,String key){
  CheckBox box=new CheckBox(this);box.setText(title);box.setChecked(db.flag(key));box.setTextSize(17);
  box.setOnCheckedChangeListener((v,b)->db.prefs.edit().putBoolean(key,b).apply());page.addView(box);
 }
 void detail(String id){
  String n=name(id);
  start(n,this::list);
  toggle("Activada","on"+id);
  String[] row=db.rows("SELECT url,embedded FROM sources WHERE id=?",id).get(0);
  if(!row[0].isEmpty()){
   add("Actualizar ahora",()->save(id,n,row[0]));
   add("Actualización automática · "+db.prefs.getInt("hours"+id,24)+" h",()->choose("Intervalo",Arrays.asList("Manual","1 h","6 h","12 h","24 h","48 h"),i->{
    db.prefs.edit().putInt("hours"+id,new int[]{0,1,6,12,24,48}[i]).apply();detail(id);
   }));
  }
  add("Cambiar nombre",()->input("Nombre",n,false,v->{db.db.execSQL("UPDATE sources SET name=? WHERE id=?",new Object[]{v,id});detail(id);}));
  add("Sustituir por URL",()->url(id,n));add("Sustituir por archivo",()->file(id,n));
  if(kind==2)for(int i=0;i<4;i++)toggle(Catalog.fields[i],i+"/"+id);
  if(kind==0){
   select(id,0,"guide","EPG principal");select(id,2,"thumb","Miniaturas");
   toggle("Completar con otras fuentes","fill"+id);toggle("Asignar automáticamente","auto"+id);
   if(row[1].matches("https?://\\S+"))add("Usar EPG incluido",()->work(()->{
    List<String[]> existing=db.rows("SELECT id FROM sources WHERE k=2 AND url=?",row[1]);
    String source=existing.isEmpty()?db.update(2,"",n+" · EPG",row[1],null):existing.get(0)[0];
    db.prefs.edit().putString("guide"+id,source).apply();ui(()->detail(id));
   }));
   add("Canales y asignación EPG",()->mapping(id));
  }
  if(kind==1)add("Emisoras",()->channels(id,c->toast(c[1])));
  add("Eliminar",()->new AlertDialog.Builder(this).setMessage("¿Eliminar "+n+"?").setPositiveButton("Eliminar",(d,w)->work(()->{
   db.remove(id);db.db.delete("sources","id=?",new String[]{id});ui(this::list);
  })).setNegativeButton("Cancelar",null).show());
 }
 void choose(String title,List<String> items,java.util.function.IntConsumer click){
  new AlertDialog.Builder(this).setTitle(title).setItems(items.toArray(new String[0]),(d,i)->click.accept(i)).show();
 }
 void channels(String id,java.util.function.Consumer<String[]> click){
  work(()->{
   List<String[]> data=db.rows("SELECT id,name,alias,logo FROM channels WHERE s=? ORDER BY name",id);
   List<String> names=new ArrayList<>();for(String[] c:data)names.add(c[1]);
   ui(()->choose("Seleccionar canal",names,i->click.accept(data.get(i))));
  });
 }
 void mapping(String id){
  channels(id,ch->work(()->{
   String[] info=db.current(id,ch,System.currentTimeMillis());
   List<String> ids=db.order(2,-1),names=new ArrayList<>();
   for(String s:ids)names.add(name(s)+" · "+db.match(id,ch,s));
   ui(()->choose(ch[1]+" · "+info[2],names,i->{
    String s=ids.get(i),key="map/"+id+"/"+s+"/"+ch[0];
    choose("Asignación",Arrays.asList("Automática","Manual","Sin asociación"),j->{
     if(j==1)channels(s,c->db.prefs.edit().putString(key,c[0]).apply());
     else db.prefs.edit().putString(key,j==0?"":"-").apply();
    });
   }));
  }));
 }
 void select(String id,int f,String prefix,String title){
  String key=prefix+id,v=db.prefs.getString(key,"");
  List<String> ids=db.order(2,f);ids.add(0,"-");ids.add(0,"");
  List<String> names=new ArrayList<>();for(String i:ids)names.add(i.isEmpty()?"Automático":i.equals("-")?"Sin "+title:name(i));
  add(title+" · "+(ids.contains(v)?names.get(ids.indexOf(v)):"No disponible"),()->choose(title,names,i->{db.prefs.edit().putString(key,ids.get(i)).apply();detail(id);}));
 }
 void rank(int f){
  start("Prioridad · Selecciona para mover",this::list);
  List<String> ids=db.order(kind,f);
  for(String id:ids)add((ids.indexOf(id)+1)+" · "+name(id),()->choose(name(id),Arrays.asList("Subir","Bajar"),i->{
   int a=ids.indexOf(id),b=a+(i==0?-1:1);
   if(b>=0&&b<ids.size()){Collections.swap(ids,a,b);db.prefs.edit().putString(kind+"rank"+f,String.join(",",ids)).apply();rank(f);page.getChildAt(b+1).requestFocus();}
  }));
 }
 void images(){
  start("Miniaturas",this::list);
  toggle("Activadas","images");toggle("LiveTv","live");toggle("Guía EPG","epg");toggle("Información del reproductor","player");
  toggle("Usar logotipo si falta la miniatura","fallback");toggle("Guardar en caché","cache");
  add("Limpiar caché",()->work(()->{Artwork.clean(this,0);ui(()->toast("Caché vaciada"));}));
 }
 void qr(){
  int k=kind;
  ImageView image=new ImageView(this);image.setAdjustViewBounds(true);
  qr=new AlertDialog.Builder(this).setTitle(titles[k]+" · Red privada · 5 min").setView(image).setNegativeButton("Cancelar",null).show();
  AlertDialog dialog=qr;
  dialog.setOnDismissListener(d->{if(dialog==qr&&transfer!=null)transfer.close();});
  image.postDelayed(dialog::dismiss,300000);
  new Thread(()->{
   try{
    Transfer server=new Transfer();android.graphics.Bitmap code=server.code();
    runOnUiThread(()->{if(!isDestroyed()&&dialog.isShowing()){transfer=server;image.setImageBitmap(code);}else server.close();});
    server.serve(db,k,()->ui(()->{dialog.dismiss();toast("Importación correcta");list();}));
   }catch(Exception e){ui(()->{dialog.dismiss();toast("Comprueba la red local");});}
  }).start();
 }
 protected void onStop(){if(qr!=null)qr.dismiss();super.onStop();}
}
