package one.tv;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.*;
import android.widget.*;
import java.util.*;

final class HomeUi {
    static final int CYAN=0xff00c8ef;
    static final String[] TABS={"Live TV","EPG","Música","Series","Películas"};
    static final String[] W={"Continuar viendo","Canales favoritos","Ahora en televisión","Próximamente","Últimos canales vistos","Mis grabaciones","Grabaciones programadas"};
    final MainActivity a;
    final SharedPreferences p;
    int tab=0, category=0;
    boolean editing=false;
    LinearLayout header, body;
    ScrollView scroll;
    HomeUi(MainActivity a){this.a=a;p=a.getSharedPreferences("appearance",0);}
    int d(int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
    TextView text(String s,int size){TextView t=new TextView(a);t.setText(s);t.setTextSize(size);t.setTextColor(Color.WHITE);return t;}
    GradientDrawable bg(int color,int stroke){GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(d(8));if(stroke!=0)g.setStroke(d(2),stroke);return g;}
    TextView action(String s,Runnable r){TextView t=text(s,17);t.setGravity(Gravity.CENTER);t.setPadding(d(12),d(9),d(12),d(9));t.setFocusable(true);t.setClickable(true);StateListDrawable b=new StateListDrawable();b.addState(new int[]{android.R.attr.state_focused},bg(0xff171717,CYAN));b.addState(new int[]{},bg(0xff111111,0));t.setBackground(b);t.setOnClickListener(v->r.run());return t;}
    LinearLayout column(){LinearLayout l=new LinearLayout(a);l.setOrientation(1);return l;}
    LinearLayout row(){LinearLayout l=new LinearLayout(a);l.setOrientation(0);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    void gap(LinearLayout l,int n){View v=new View(a);l.addView(v,new LinearLayout.LayoutParams(1,d(n)));}
    void add(LinearLayout l,View v){LinearLayout.LayoutParams q=new LinearLayout.LayoutParams(-1,-2);q.bottomMargin=d(7);l.addView(v,q);}
    ArrayList<Integer> order(){ArrayList<Integer> o=new ArrayList<>();for(String s:p.getString("order","0,1,2,3,4,5,6").split(",")){try{int n=Integer.parseInt(s);if(n>=0&&n<W.length&&!o.contains(n))o.add(n);}catch(Exception ignored){}}for(int i=0;i<W.length;i++)if(!o.contains(i))o.add(i);return o;}
    boolean enabled(int i){return p.getBoolean("widget"+i,i<4);}
    void saveOrder(ArrayList<Integer> o){StringBuilder s=new StringBuilder();for(int i:o){if(s.length()>0)s.append(',');s.append(i);}p.edit().putString("order",s.toString()).apply();}
    int size(int i){return p.getInt("size"+i,i==0?2:1);}
    void move(int i,int delta){ArrayList<Integer> o=order();int pos=o.indexOf(i),next=pos+delta;if(next>=0&&next<o.size()){Collections.swap(o,pos,next);saveOrder(o);refreshWidget(i);}}
    void refreshWidget(int i){renderBody();View v=body.findViewWithTag("edit"+i);if(v!=null)v.requestFocus();}
    void render(FrameLayout host,boolean settings){
        LinearLayout page=column();page.setBackgroundColor(Color.BLACK);page.setPadding(d(22),d(12),d(22),d(12));host.addView(page,new FrameLayout.LayoutParams(-1,-1));
        if(settings){settings(page);return;}
        header=row();page.addView(header);TextView logo=text("One.tv",25);logo.setTextColor(CYAN);header.addView(logo);for(int i=0;i<TABS.length;i++){final int n=i;LinearLayout item=column();TextView t=text(TABS[i],17);t.setGravity(Gravity.CENTER);t.setPadding(d(12),d(8),d(12),d(5));t.setFocusable(true);t.setOnFocusChangeListener((v,f)->{if(f&&tab!=n&&!editing){tab=n;markTabs();renderBody();}});t.setOnClickListener(v->{tab=n;markTabs();renderBody();});item.addView(t);View line=new View(a);line.setTag("line"+i);item.addView(line,new LinearLayout.LayoutParams(-1,d(2)));header.addView(item,new LinearLayout.LayoutParams(0,-2,1));}header.addView(action("⚙",()->a.openSettings()));markTabs();
        scroll=new ScrollView(a);scroll.setFillViewport(true);page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));body=column();scroll.addView(body);renderBody();
        scroll.setOnScrollChangeListener((v,x,y,ox,oy)->{if(editing)return;int m=p.getInt("navigation",2);header.setVisibility(m==0||y==0||(m==2&&y<oy)?View.VISIBLE:View.GONE);});
        if(editing){add(page,action("Finalizar edición",()->{editing=false;a.openHome();}));View v=body.findViewWithTag("edit0");if(v!=null)v.requestFocus();}else{LinearLayout item=(LinearLayout)header.getChildAt(tab+1);item.getChildAt(0).requestFocus();}
    }
    void markTabs(){for(int i=0;i<TABS.length;i++){View v=header.findViewWithTag("line"+i);if(v!=null)v.setBackgroundColor(i==tab?CYAN:Color.BLACK);}}
    void renderBody(){if(body==null)return;body.removeAllViews();if(tab!=0){if(tab==1){for(MainActivity.Program pr:a.programs){if(pr.end>System.currentTimeMillis())add(body,action(pr.title+" · "+pr.time(),()->a.playChannel(pr.channel)));}if(body.getChildCount()==0)add(body,text("No hay datos EPG disponibles",20));}else add(body,text("Sin contenido disponible",20));return;}
        if(editing)add(body,text("Personalizar Live TV · OK para modificar",18));
        for(int i:order()){if(!enabled(i)&&!editing)continue;if(i>=5&&!editing)continue;
            LinearLayout section=column();if(editing){TextView edit=action(W[i]+(enabled(i)?"":" · Oculto"),()->editWidget(i));edit.setTag("edit"+i);add(section,edit);}else add(section,text(W[i],19));
            if(enabled(i)){if(i==0){Channels.Channel c=a.lastChannel();if(c!=null){MainActivity.Program pr=a.current(c.id);LinearLayout r=row();TextView art=action(c.name,()->a.playChannel(c.id));r.addView(art,new LinearLayout.LayoutParams(0,d(80+size(i)*30),1));LinearLayout info=column();add(info,text(pr==null?c.name:pr.title,22));if(pr!=null)add(info,text(pr.time(),15));add(info,action("Ver en directo",()->a.playChannel(c.id)));r.addView(info,new LinearLayout.LayoutParams(0,-2,2));add(section,r);}else add(section,action("Ver canales",()->a.openChannels()));}
            else if(i==1||i==4){ArrayList<Channels.Channel> cs=a.widgetChannels(i==1);if(cs.isEmpty()&&!editing)continue;HorizontalScrollView hs=new HorizontalScrollView(a);LinearLayout r=row();hs.addView(r);for(Channels.Channel c:cs){LinearLayout tile=column();TextView t=action(c.name,()->a.playChannel(c.id));ImageView image=new ImageView(a);image.setScaleType(ImageView.ScaleType.FIT_CENTER);a.loadImage(image,android.media.tv.TvContract.buildChannelLogoUri(c.id).toString());tile.addView(image,new LinearLayout.LayoutParams(-1,d(30+size(i)*12)));tile.addView(t);t.setOnLongClickListener(v->{a.toggleFavorite(c.id);return true;});LinearLayout.LayoutParams q=new LinearLayout.LayoutParams(d(100+size(i)*24),-2);q.rightMargin=d(8);r.addView(tile,q);}add(section,hs);}
            else if(i==2||i==3){HorizontalScrollView hs=new HorizontalScrollView(a);LinearLayout r=row();hs.addView(r);long now=System.currentTimeMillis();int max=p.getInt("upcoming",2);for(MainActivity.Program pr:a.programs){if(i==2?!(pr.start<=now&&pr.end>now):!(pr.start>now&&pr.start<=now+max*3600000L))continue;if(p.getBoolean("favoritesOnly"+i,false)&&!a.isFavorite(pr.channel))continue;LinearLayout tile=column();ImageView image=new ImageView(a);image.setScaleType(ImageView.ScaleType.CENTER_CROP);a.loadImage(image,pr.image==null?android.media.tv.TvContract.buildChannelLogoUri(pr.channel).toString():pr.image);tile.addView(image,new LinearLayout.LayoutParams(-1,d(55+size(i)*22)));TextView t=action(pr.title,()->{if(i==2)a.playChannel(pr.channel);else new AlertDialog.Builder(a).setTitle(pr.title).setMessage(pr.time()+"\n"+pr.description).setPositiveButton("Cerrar",null).show();});t.setMaxLines(2);tile.addView(t);if(p.getBoolean("hours"+i,true))tile.addView(text(pr.time(),13));if(i==2&&p.getBoolean("progress",true)){ProgressBar b=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);b.setMax(100);b.setProgress((int)(100*(now-pr.start)/Math.max(1,pr.end-pr.start)));tile.addView(b);}LinearLayout.LayoutParams q=new LinearLayout.LayoutParams(d(145+size(i)*35),-2);q.rightMargin=d(10);r.addView(tile,q);}if(r.getChildCount()==0&&!editing)continue;add(section,hs);}
            else add(section,text("Disponible cuando se implemente la función",15));}
            add(body,section);gap(body,8);
        }
        if(!editing)add(body,action("Todos los canales",()->a.openChannels()));
    }
    void editWidget(int i){String[] choices={"Mover arriba","Mover abajo","Tamaño","Configurar",""+(enabled(i)?"Ocultar":"Mostrar")};new AlertDialog.Builder(a).setTitle(W[i]).setItems(choices,(x,n)->{if(n==0||n==1)move(i,n==0?-1:1);else if(n==2)new AlertDialog.Builder(a).setTitle("Tamaño").setSingleChoiceItems(new String[]{"Pequeño","Mediano","Grande"},size(i),(z,k)->{p.edit().putInt("size"+i,k).apply();z.dismiss();refreshWidget(i);}).show();else if(n==3)widgetOptions(i);else{p.edit().putBoolean("widget"+i,!enabled(i)).apply();refreshWidget(i);}}).show();}
    void choose(String title,String key,String[] options,int def){new AlertDialog.Builder(a).setTitle(title).setSingleChoiceItems(options,p.getInt(key,def),(x,n)->{p.edit().putInt(key,n).apply();x.dismiss();a.refreshUi();}).show();}
    void widgetOptions(int i){if(i==0){choose("Previsualización","preview",new String[]{"Canal en directo sin sonido","Imagen EPG"},0);}else if(i==2||i==3){String[] labels=i==2?new String[]{"Solo favoritos","Mostrar horario","Mostrar progreso"}:new String[]{"Solo favoritos","Mostrar horario"};String[] keys=i==2?new String[]{"favoritesOnly2","hours2","progress"}:new String[]{"favoritesOnly3","hours3"};boolean[] checked=new boolean[keys.length];for(int j=0;j<keys.length;j++)checked[j]=p.getBoolean(keys[j],j!=0);new AlertDialog.Builder(a).setTitle(W[i]).setMultiChoiceItems(labels,checked,(x,n,b)->p.edit().putBoolean(keys[n],b).apply()).setPositiveButton("Aceptar",(x,n)->refreshWidget(i)).show();}else if(i==4)choose("Historial","historyLimit",new String[]{"5","10","15","20"},1);else new AlertDialog.Builder(a).setMessage(i>=5?"Función pendiente":"Mantén OK en un canal para cambiar favoritos").setPositiveButton("OK",null).show();}
    void settings(LinearLayout page){add(page,text("One.tv   |   Configuración",26));LinearLayout r=row();page.addView(r,new LinearLayout.LayoutParams(-1,0,1));LinearLayout left=column(),right=column();r.addView(left,new LinearLayout.LayoutParams(0,-1,1));r.addView(right,new LinearLayout.LayoutParams(0,-1,3));String[] names={"General","Apariencia","Fuentes","TV y reproducción","Grabaciones","EPG","Audio y subtítulos","Control parental","Accesibilidad","Avanzado","Información"};for(int i=0;i<names.length;i++){final int n=i;TextView v=action(names[i],()->{category=n;settingsPanel(right);});v.setOnFocusChangeListener((w,f)->{if(f){category=n;settingsPanel(right);}});add(left,v);}settingsPanel(right);left.getChildAt(category).requestFocus();}
    void settingsPanel(LinearLayout right){right.removeAllViews();right.setPadding(d(18),0,0,0);if(category==0){add(right,text("General",25));add(right,action("Pantalla de inicio",()->choose("Pantalla de inicio","startup",new String[]{"Live TV","EPG","Música","Series","Películas","Último canal","Última sesión"},0)));add(right,action("Comportamiento de Atrás",()->choose("Atrás","back",new String[]{"Doble Atrás","Confirmar salida","Salir directamente","Último canal"},0)));}else if(category==1){add(right,text("Apariencia",25));add(right,action("Live TV · Personalizar widgets",()->{editing=true;tab=0;a.openHome();}));add(right,action("Navegación superior",()->choose("Navegación superior","navigation",new String[]{"Fija","Oculta","Inteligente"},2)));add(right,action("Restaurar widgets",()->{for(int i=0;i<W.length;i++)p.edit().remove("widget"+i).remove("size"+i).apply();p.edit().remove("order").apply();}));}else if(category==2){add(right,text("Fuentes",25));add(right,action("TDT · Ver canales",()->a.openChannels()));}else if(category==10){add(right,text("One.tv",25));add(right,text("Android TV · TDT · HbbTV",18));}else add(right,text("Configuración pendiente de esta fase",20));}
}
