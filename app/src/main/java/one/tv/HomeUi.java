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
    final android.os.Handler ui=new android.os.Handler(android.os.Looper.getMainLooper());
    Runnable pendingTab; int renderedTab=-1; boolean building;
    LinearLayout header, body;
    ScrollView scroll;
    HomeUi(MainActivity a){this.a=a;p=a.getSharedPreferences("appearance",0);}
    int d(int n){int w=a.getWindow().getDecorView().getWidth();if(w<=0)w=a.getResources().getDisplayMetrics().widthPixels;return Math.max(1,Math.round(n*w/960f));}
    TextView text(String s,int size){TextView t=new TextView(a);t.setText(s);t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,d(size));t.setTextColor(Color.WHITE);t.setIncludeFontPadding(false);t.setBackgroundColor(Color.TRANSPARENT);return t;}
    GradientDrawable bg(int color,int stroke){GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(d(8));if(stroke!=0)g.setStroke(d(2),stroke);return g;}
    TextView action(String s,Runnable r){TextView t=text(s,17);t.setGravity(Gravity.CENTER);t.setPadding(d(10),d(6),d(10),d(6));t.setFocusable(true);t.setClickable(true);StateListDrawable b=new StateListDrawable();b.addState(new int[]{android.R.attr.state_focused},bg(0xff171717,CYAN));b.addState(new int[]{},bg(0xff111111,0));t.setBackground(b);t.setOnClickListener(v->r.run());return t;}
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
        if(pendingTab!=null)ui.removeCallbacks(pendingTab);renderedTab=-1;
        LinearLayout page=column();page.setBackgroundColor(Color.BLACK);page.setPadding(d(22),d(12),d(22),d(12));host.addView(page,new FrameLayout.LayoutParams(-1,-1));
        if(settings){page.setBackgroundColor(Color.BLACK);settings(page);return;}
        header=row();header.setBackgroundColor(Color.BLACK);page.addView(header);TextView logo=text("One.tv",26);android.text.SpannableString brand=new android.text.SpannableString("One.tv");brand.setSpan(new android.text.style.ForegroundColorSpan(CYAN),3,6,0);logo.setText(brand);logo.setTypeface(null,1);header.addView(logo);View space=new View(a);header.addView(space,new LinearLayout.LayoutParams(d(28),1));for(int i=0;i<TABS.length;i++){final int n=i;LinearLayout item=column();TextView t=text(TABS[i],17);t.setGravity(Gravity.CENTER);t.setPadding(d(12),d(8),d(12),d(5));t.setFocusable(true);t.setOnFocusChangeListener((v,f)->{if(f&&!editing)switchTab(n,false);});t.setOnClickListener(v->{if(!editing)switchTab(n,true);});item.addView(t);View line=new View(a);line.setTag("line"+i);LinearLayout.LayoutParams underline=new LinearLayout.LayoutParams(d(i==0?38:27),Math.max(1,d(1)));underline.gravity=Gravity.CENTER_HORIZONTAL;item.addView(line,underline);header.addView(item,new LinearLayout.LayoutParams(-2,-2));}View stretch=new View(a);header.addView(stretch,new LinearLayout.LayoutParams(0,1,1));header.addView(action("⚙",()->a.openSettings()));markTabs();
        scroll=new ScrollView(a);scroll.setFillViewport(true);scroll.setBackgroundColor(Color.BLACK);scroll.setVerticalScrollBarEnabled(false);page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));body=column();body.setPadding(0,d(12),0,d(10));scroll.addView(body);renderBody();
        scroll.setOnScrollChangeListener((v,x,y,ox,oy)->{if(building)return;a.positionPreview();if(editing||header.hasFocus())return;int m=p.getInt("navigation",2);int wanted=m==0||y==0||(m==2&&y<oy)?View.VISIBLE:View.INVISIBLE;if(header.getVisibility()!=wanted)header.setVisibility(wanted);});
        if(editing){add(page,action("Finalizar edición",()->{editing=false;a.openHome();}));View v=body.findViewWithTag("edit0");if(v!=null)v.requestFocus();}else{LinearLayout item=(LinearLayout)header.getChildAt(tab+2);item.getChildAt(0).requestFocus();}
    }
    void switchTab(int n,boolean immediate){if(pendingTab!=null)ui.removeCallbacks(pendingTab);tab=n;markTabs();if(renderedTab==n)return;pendingTab=()->{if(tab!=n||body==null||!body.isAttachedToWindow())return;p.edit().putInt("lastTab",n).apply();renderBody();scroll.scrollTo(0,0);};if(immediate)pendingTab.run();else ui.postDelayed(pendingTab,140);}
    void markTabs(){for(int i=0;i<TABS.length;i++){View v=header.findViewWithTag("line"+i);if(v!=null)v.setBackgroundColor(i==tab?CYAN:Color.BLACK);}}
    void renderBody(){if(body==null)return;building=true;renderedTab=tab;try{a.clearPreview();body.removeAllViews();if(tab!=0){if(tab==1){int count=0;for(MainActivity.Program pr:a.programs){if(pr.end>System.currentTimeMillis()){add(body,action(pr.title+" · "+pr.time(),()->a.playChannel(pr.channel)));if(++count>=80)break;}}if(body.getChildCount()==0)add(body,text("No hay datos EPG disponibles",20));}else add(body,text("Sin contenido disponible",20));return;}
        if(editing)add(body,text("Personalizar Live TV · OK para modificar",18));
        for(int i:order()){if(!enabled(i)&&!editing)continue;if(i>=5&&!editing)continue;
            LinearLayout section=column();if(editing){TextView edit=action(W[i]+(enabled(i)?"":" · Oculto"),()->editWidget(i));edit.setTag("edit"+i);add(section,edit);}else add(section,text(W[i],19));
            if(enabled(i)){if(i==0){Channels.Channel c=a.lastChannel();if(c!=null){MainActivity.Program pr=a.current(c.id);LinearLayout r=row();FrameLayout art=new FrameLayout(a);art.setFocusable(true);art.setOnClickListener(v->a.playChannel(c.id));r.addView(art,new LinearLayout.LayoutParams(d(240+size(i)*30),d(135+size(i)*17),0));if(!editing&&p.getInt("preview",0)==0){a.showPreview(art,c.id);}else{ImageView poster=new ImageView(a);poster.setScaleType(ImageView.ScaleType.FIT_CENTER);art.addView(poster,new FrameLayout.LayoutParams(-1,-1));a.loadImage(poster,pr==null||pr.image==null||pr.image.isEmpty()?android.media.tv.TvContract.buildChannelLogoUri(c.id).toString():pr.image);}LinearLayout info=column();info.setPadding(d(14),0,0,0);info.setBackgroundColor(Color.BLACK);add(info,text(pr==null?c.name:pr.title,22));if(pr!=null){add(info,text(c.name+" · "+pr.time(),15));ProgressBar b=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);b.setMax(100);b.setProgress((int)(100*(System.currentTimeMillis()-pr.start)/Math.max(1,pr.end-pr.start)));add(info,b);}LinearLayout controls=row();controls.addView(action("▶  Ver en directo",()->a.playChannel(c.id)),new LinearLayout.LayoutParams(d(150),d(30)));info.addView(controls);r.addView(info,new LinearLayout.LayoutParams(0,-2,2));add(section,r);}else add(section,action("Ver canales",()->a.openChannels()));}
            else if(i==1||i==4){ArrayList<Channels.Channel> cs=a.widgetChannels(i==1);if(cs.isEmpty()&&!editing){if(i==1){add(section,action("Añadir favoritos desde la lista de canales",()->a.openChannels()));add(body,section);gap(body,8);}continue;}HorizontalScrollView hs=new HorizontalScrollView(a);LinearLayout r=row();hs.addView(r);for(Channels.Channel c:cs){LinearLayout tile=column();TextView t=action(c.name,()->a.playChannel(c.id));ImageView image=new ImageView(a);image.setScaleType(ImageView.ScaleType.FIT_CENTER);a.loadImage(image,android.media.tv.TvContract.buildChannelLogoUri(c.id).toString());tile.addView(image,new LinearLayout.LayoutParams(-1,d(30+size(i)*12)));tile.addView(t);t.setOnLongClickListener(v->{a.toggleFavorite(c.id);return true;});LinearLayout.LayoutParams q=new LinearLayout.LayoutParams(d(100+size(i)*24),-2);q.rightMargin=d(8);r.addView(tile,q);}add(section,hs);}
            else if(i==2||i==3){HorizontalScrollView hs=new HorizontalScrollView(a);LinearLayout r=row();hs.addView(r);long now=System.currentTimeMillis();long max=new long[]{30,60,120,240,1440}[p.getInt("upcomingIndex",2)];int count=0;for(MainActivity.Program pr:a.programs){if(i==2?!(pr.start<=now&&pr.end>now):!(pr.start>now&&pr.start<=now+max*60000L))continue;if(p.getBoolean("favoritesOnly"+i,false)&&!a.isFavorite(pr.channel))continue;if(count++>=35)break;LinearLayout tile=column();ImageView image=new ImageView(a);image.setScaleType(ImageView.ScaleType.CENTER_CROP);a.loadImage(image,pr.image==null?android.media.tv.TvContract.buildChannelLogoUri(pr.channel).toString():pr.image);tile.addView(image,new LinearLayout.LayoutParams(-1,d(55+size(i)*22)));TextView t=action(pr.title,()->{if(i==2)a.playChannel(pr.channel);else new AlertDialog.Builder(a).setTitle(pr.title).setMessage(pr.time()+"\n"+pr.description).setPositiveButton("Cerrar",null).show();});t.setMaxLines(2);tile.addView(t);if(p.getBoolean("hours"+i,true))tile.addView(text(pr.time(),13));if(i==2&&p.getBoolean("progress",true)){ProgressBar b=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);b.setMax(100);b.setProgress((int)(100*(now-pr.start)/Math.max(1,pr.end-pr.start)));tile.addView(b);}LinearLayout.LayoutParams q=new LinearLayout.LayoutParams(d(145+size(i)*35),-2);q.rightMargin=d(10);r.addView(tile,q);}if(r.getChildCount()==0&&!editing)continue;add(section,hs);}
            else add(section,text("Disponible cuando se implemente la función",15));}
            add(body,section);gap(body,8);
        }
        if(!editing)add(body,action("Todos los canales",()->a.openChannels()));
        }finally{building=false;}
    }
    void editWidget(int i){String[] choices={"Mover arriba","Mover abajo","Tamaño","Configurar",""+(enabled(i)?"Ocultar":"Mostrar")};new AlertDialog.Builder(a).setTitle(W[i]).setItems(choices,(x,n)->{if(n==0||n==1)move(i,n==0?-1:1);else if(n==2)new AlertDialog.Builder(a).setTitle("Tamaño").setSingleChoiceItems(new String[]{"Pequeño","Mediano","Grande"},size(i),(z,k)->{p.edit().putInt("size"+i,k).apply();z.dismiss();refreshWidget(i);}).show();else if(n==3)widgetOptions(i);else{p.edit().putBoolean("widget"+i,!enabled(i)).apply();refreshWidget(i);}}).show();}
    void choose(String title,String key,String[] options,int def){new AlertDialog.Builder(a).setTitle(title).setSingleChoiceItems(options,p.getInt(key,def),(x,n)->{p.edit().putInt(key,n).apply();x.dismiss();a.refreshUi();}).show();}
    void widgetOptions(int i){if(i==0){choose("Previsualización","preview",new String[]{"Canal en directo sin sonido","Imagen EPG"},0);}else if(i==3){new AlertDialog.Builder(a).setTitle(W[i]).setItems(new String[]{"Intervalo de programación","Canales y horario"},(x,n)->{if(n==0)choose("Intervalo","upcomingIndex",new String[]{"30 minutos","1 hora","2 horas","4 horas","Resto del día"},2);else programOptions(i);}).show();}else if(i==2){programOptions(i);}else if(i==4)choose("Historial","historyLimit",new String[]{"5","10","15","20"},1);else new AlertDialog.Builder(a).setMessage(i>=5?"Función pendiente":"Mantén OK en un canal para cambiar favoritos").setPositiveButton("OK",null).show();}
    void programOptions(int i){String[] labels=i==2?new String[]{"Solo favoritos","Mostrar horario","Mostrar progreso"}:new String[]{"Solo favoritos","Mostrar horario"};String[] keys=i==2?new String[]{"favoritesOnly2","hours2","progress"}:new String[]{"favoritesOnly3","hours3"};boolean[] checked=new boolean[keys.length];for(int j=0;j<keys.length;j++)checked[j]=p.getBoolean(keys[j],j!=0);new AlertDialog.Builder(a).setTitle(W[i]).setMultiChoiceItems(labels,checked,(x,n,b)->p.edit().putBoolean(keys[n],b).apply()).setPositiveButton("Aceptar",(x,n)->refreshWidget(i)).show();}
    TextView menuItem(String name,Runnable run){TextView t=action(name,run);t.setGravity(Gravity.CENTER_VERTICAL|Gravity.LEFT);t.setPadding(d(12),d(7),d(8),d(7));StateListDrawable b=new StateListDrawable();b.addState(new int[]{android.R.attr.state_focused},bg(0xff171717,CYAN));b.addState(new int[]{android.R.attr.state_selected},bg(0xff161616,0));b.addState(new int[]{},bg(Color.BLACK,0));t.setBackground(b);return t;}
    void settings(LinearLayout page){
        add(page,text("One.tv   |   Configuración",25));gap(page,8);
        LinearLayout r=row();page.addView(r,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout left=column(),right=column();ScrollView menuScroll=new ScrollView(a);menuScroll.setVerticalScrollBarEnabled(false);menuScroll.addView(left);r.addView(menuScroll,new LinearLayout.LayoutParams(d(184),-1));
        r.addView(right,new LinearLayout.LayoutParams(0,-1,1));
        String[] names={"General","Apariencia","Fuentes","TV y reproducción","Grabaciones","EPG","Audio y subtítulos","Control parental","Accesibilidad","Avanzado","Información"};
        for(int i=0;i<names.length;i++){final int n=i;TextView v=menuItem(names[i],()->{category=n;settingsPanel(right);});v.setOnFocusChangeListener((w,f)->{if(f&&category!=n){category=n;for(int j=0;j<left.getChildCount();j++)left.getChildAt(j).setSelected(j==n);settingsPanel(right);}});v.setSelected(i==category);LinearLayout.LayoutParams q=new LinearLayout.LayoutParams(-1,d(31));q.bottomMargin=d(3);left.addView(v,q);}
        settingsPanel(right);left.getChildAt(category).requestFocus();
        add(page,text("OK  Seleccionar       Atrás  Volver",14));
    }
    void tile(LinearLayout row,String title,String desc,Runnable run){
        LinearLayout t=column();t.setPadding(d(15),d(12),d(15),d(12));StateListDrawable b=new StateListDrawable();b.addState(new int[]{android.R.attr.state_focused},bg(0xff151515,CYAN));b.addState(new int[]{},bg(0xff101010,0xff333333));t.setBackground(b);t.setFocusable(true);t.setClickable(true);t.setOnClickListener(v->run.run());TextView h=text(title,19);h.setTypeface(null,1);add(t,h);TextView subtitle=text(desc,14);subtitle.setTextColor(0xffcccccc);add(t,subtitle);LinearLayout.LayoutParams q=new LinearLayout.LayoutParams(0,d(92),1);q.rightMargin=d(10);row.addView(t,q);
    }
    void settingsPanel(LinearLayout right){right.removeAllViews();right.setPadding(d(24),d(10),d(8),0);
        if(category==0){add(right,text("General",25));gap(right,12);LinearLayout r=row();tile(r,"Pantalla de inicio","Elige el apartado al abrir One.tv.",()->choose("Pantalla de inicio","startup",new String[]{"Live TV","EPG","Música","Series","Películas","Último canal","Última sesión"},0));tile(r,"Comportamiento de Atrás","Configura la salida de la aplicación.",()->choose("Atrás","back",new String[]{"Doble Atrás","Confirmar salida","Salir directamente","Último canal"},0));add(right,r);}
        else if(category==1){add(right,text("Apariencia",25));add(right,text("Personaliza la interfaz de One.tv.",15));gap(right,12);LinearLayout r=row();tile(r,"Live TV","Personalizar widgets directamente en inicio.",()->{editing=true;tab=0;a.openHome();});tile(r,"Navegación superior","Fija, oculta o inteligente.",()->choose("Navegación superior","navigation",new String[]{"Fija","Oculta","Inteligente"},2));add(right,r);LinearLayout r2=row();tile(r2,"Restaurar widgets","Recuperar tamaño, orden y visibilidad originales.",()->{for(int i=0;i<W.length;i++)p.edit().remove("widget"+i).remove("size"+i).apply();p.edit().remove("order").apply();Toast.makeText(a,"Diseño restaurado",Toast.LENGTH_SHORT).show();});add(right,r2);}
        else if(category==2){add(right,text("Fuentes",25));LinearLayout r=row();tile(r,"TDT","Consultar los canales disponibles.",()->a.openChannels());add(right,r);}
        else if(category==10){add(right,text("One.tv",25));add(right,text("Android TV · TDT · HbbTV",18));}
        else {add(right,text("Próximamente",25));add(right,text("Este apartado aún no está disponible.",16));}
    }
}
