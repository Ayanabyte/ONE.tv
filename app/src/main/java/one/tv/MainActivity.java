package one.tv;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String READ="android.permission.READ_TV_LISTINGS", TAG="OneTdt";
    private static final int CYAN=0xFF8EDAFF;
    private static final int PANEL=0xFF101418;
    private static final int PANEL_2=0xFF171D22;
    private final Navigation nav=new Navigation();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final HashSet<Integer> consumed=new HashSet<>();
    private ArrayList<Channels.Channel> channels=new ArrayList<>();
    private FrameLayout root,browserHost,overlay;
    private TvView tv;
    private NativeHbb hbb;
    private TextView hud;
    private int index=-1;
    private long generation;
    private boolean destroyed,loading,videoReady;
    private String loadError="";
    private boolean homeSettings;
    private boolean preview;
    private void demoChannels(){channels.clear();String[] names={"La 1","La 2","Antena 3","Cuatro","Telecinco","laSexta","Clan","24h","Teledeporte","TV3","SX3","Esport3","DMAX","Neox","Nova","Mega"};for(int i=0;i<names.length;i++)channels.add(new Channels.Channel(i+1,"preview",String.valueOf(i+1),names[i],0));}
    private String libraryTab="";
    private android.content.SharedPreferences hp(){return getSharedPreferences("home_ui",MODE_PRIVATE);}
    private boolean flag(String k,boolean d){return hp().getBoolean(k,d);}
    private String pref(String k,String d){return hp().getString(k,d);}
    private void save(String k,String v){hp().edit().putString(k,v).apply();}
    private int accent(){return "Blanco".equals(pref("accent","Celeste"))?Color.WHITE:CYAN;}
    private String[] tabs(){return pref("tabs","TV,Música,Películas,Series").split(",");}
    private void option(LinearLayout list,String title,String key,boolean fallback){
        list.addView(button(title+"  ·  "+(flag(key,fallback)?"Sí":"No"),()->{hp().edit().putBoolean(key,!flag(key,fallback)).apply();render();}),new LinearLayout.LayoutParams(-1,ui(48)));addGap(list,1,6);
    }
    private void choices(LinearLayout list,String title,String key,String fallback,String... values){
        list.addView(button(title+"  ·  "+pref(key,fallback),()->new android.app.AlertDialog.Builder(this).setTitle(title).setItems(values,(d,i)->{save(key,values[i]);render();}).show()),new LinearLayout.LayoutParams(-1,ui(48)));addGap(list,1,6);
    }
    private void heading(LinearLayout list,String title){TextView t=label(title,23);t.setTextColor(accent());list.addView(t);addGap(list,1,8);}
    private void homeOptions(LinearLayout page){
        page.addView(label("Pantalla de inicio",32));addGap(page,1,12);
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);
        LinearLayout list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list);
        page.addView(scroll,new LinearLayout.LayoutParams(ui(900),0,1));
        heading(list,"Menú superior");
        for(String tab:tabs())option(list,"Mostrar "+tab,"tab."+tab,true);
        list.addView(button("Reordenar apartados",()->{String[] order=tabs();new android.app.AlertDialog.Builder(this).setTitle("Mover apartado hacia la izquierda").setItems(order,(d,i)->{if(i>0){String a=order[i-1];order[i-1]=order[i];order[i]=a;save("tabs",android.text.TextUtils.join(",",order));render();}}).show();}));
        option(list,"Mostrar logo One.tv","logo",true);
        choices(list,"Alineación","alignment","Centrado","Centrado","Izquierda");
        choices(list,"Tamaño del menú","menuSize","Compacto","Compacto","Normal");
        choices(list,"Indicador","indicator","Línea","Línea","Fondo","Texto");
        heading(list,"Contenido de inicio");
        option(list,"Contenido destacado","featured",true);
        option(list,"Continuar viendo","continue",true);
        option(list,"Canales disponibles","channels",true);
        choices(list,"Orden de filas","rowOrder","Destacado primero","Destacado primero","Canales primero");
        heading(list,"Apariencia");
        choices(list,"Acento","accent","Celeste","Celeste","Blanco");
        choices(list,"Escala","scale","100 %","80 %","90 %","100 %","110 %","120 %");
        choices(list,"Tamaño de tarjetas","cards","Mediano","Pequeño","Mediano","Grande");
        choices(list,"Contenido destacado","banner","Compacto","Compacto","Grande","Sin banner");
        heading(list,"Comportamiento");
        choices(list,"Abrir aplicación en","startup","Inicio","Inicio","TV","Música","Películas","Series");
        option(list,"Mostrar reloj","clock",false);
        heading(list,"Restablecer");
        list.addView(button("Restablecer personalización del Home",()->new android.app.AlertDialog.Builder(this).setTitle("Restablecer Home").setMessage("No se borrarán canales ni datos de reproducción.").setNegativeButton("Cancelar",null).setPositiveButton("Restablecer",(d,w)->{hp().edit().clear().apply();render();}).show()));
        addGap(list,1,15);list.addView(label("Biblioteca, EPG y distintivos: disponibles cuando se integren sus fuentes de datos.",18));
    }
    private void library(String tab){libraryTab=tab;homeSettings=false;nav.show(Navigation.Screen.HOME);render();}
    private void channelRow(LinearLayout page){
        if(!flag("channels",true)||channels.isEmpty())return;
        heading(page,"Canales disponibles");
        android.widget.HorizontalScrollView scroll=new android.widget.HorizontalScrollView(this);scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);scroll.addView(row);
        int width="Pequeño".equals(pref("cards","Mediano"))?180:"Grande".equals(pref("cards","Mediano"))?330:250;
        for(int i=0;i<Math.min(channels.size(),24);i++){final int pos=i;TextView b=button(channels.get(i).label(),()->select(pos));b.setSingleLine(true);b.setEllipsize(android.text.TextUtils.TruncateAt.END);row.addView(b,new LinearLayout.LayoutParams(ui(width),ui(68)));addGap(row,10,1);}
        page.addView(scroll,new LinearLayout.LayoutParams(-1,ui(78)));addGap(page,1,20);
    }
    private final Runnable hideHud=()->{if(hud!=null)hud.setVisibility(View.GONE);};

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        Catalog.worker.execute(()->Catalog.open(this).refresh());
        preview=getPackageName().endsWith(".preview");if(preview)demoChannels();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        immersive();
        root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);root.setFocusableInTouchMode(true);
        if(!preview){tv=new TvView(this);tv.setFocusable(false);tv.setFocusableInTouchMode(false);root.addView(tv,new FrameLayout.LayoutParams(-1,-1));}
        browserHost=new FrameLayout(this);browserHost.setBackgroundColor(Color.TRANSPARENT);
        root.addView(browserHost,new FrameLayout.LayoutParams(-1,-1));
        if(!preview)hbb=new NativeHbb(this,browserHost);
        hud=new NowBar(this);
        root.addView(hud,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));hud.setVisibility(View.GONE);
        overlay=new FrameLayout(this);root.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        setContentView(root);String start=pref("startup","Inicio");if("TV".equals(start)&&flag("tab.TV",true))nav.show(Navigation.Screen.CHANNELS);else if(!"Inicio".equals(start)&&flag("tab."+start,true))libraryTab=start;render();
        if(!preview){if(checkSelfPermission(READ)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{READ},31);else load();}
        Log.i(TAG,"UI ready; one TvView for Activity lifetime; pid="+android.os.Process.myPid());
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused)immersive();}
    private void immersive(){getWindow().getDecorView().setSystemUiVisibility(5894);}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grants){super.onRequestPermissionsResult(r,p,grants);if(r==31){if(checkSelfPermission(READ)==PackageManager.PERMISSION_GRANTED)load();else{loadError="Permiso de acceso a canales no concedido.";render();}}}
    private void load(){if(preview){demoChannels();render();return;}if(loading||destroyed)return;loading=true;loadError="";render();io.execute(()->{
        ArrayList<Channels.Channel> result;String error="";
        try{result=Channels.load(this);}catch(RuntimeException e){result=new ArrayList<>();error="No se pudo leer TDT: "+e.getClass().getSimpleName();Log.e(TAG,"TDT query failed",e);}
        final ArrayList<Channels.Channel> data=result;final String message=error;
        main.post(()->{if(destroyed)return;long old=index>=0&&index<channels.size()?channels.get(index).id:-1;channels=data;index=-1;for(int i=0;i<channels.size();i++)if(channels.get(i).id==old){index=i;break;}loading=false;loadError=message;Log.i(TAG,"channels="+channels.size());if(nav.screen!=Navigation.Screen.LIVE)render();});
    });}
    private int sessionId(){try{Object v=tv.getClass().getMethod("getSessionId").invoke(tv);return v instanceof Number?((Number)v).intValue():-1;}catch(Exception e){return -1;}}
    /*
     * The TV reports density 320, while the visual design is specified in
     * physical 1920x1080 pixels.  Using dp/sp here doubled the controls on
     * the TCL.  The home UI therefore uses a small design-unit scaler.
     */
    private float uiScale(){
        float width=getResources().getDisplayMetrics().widthPixels;
        float height=getResources().getDisplayMetrics().heightPixels;
        return Math.max(preview?0.25f:0.75f,Math.min(1.25f,Math.min(width/1920f,height/1080f)))*Float.parseFloat(pref("scale","100 %").split(" ")[0])/100f;
    }
    private int ui(float n){return Math.round(n*uiScale());}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(String t,float size){
        TextView v=new TextView(this);
        v.setText(t);v.setTextColor(Color.WHITE);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX,ui(size));
        v.setIncludeFontPadding(false);
        return v;
    }
    private GradientDrawable shape(int color,float radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(ui(radius));return d;
    }
    private StateListDrawable focusBackground(){
        StateListDrawable states=new StateListDrawable();
        GradientDrawable focused=shape(0xFF20333B,10);focused.setStroke(ui(2),CYAN);
        states.addState(new int[]{android.R.attr.state_focused},focused);
        states.addState(new int[]{},shape(PANEL_2,10));
        return states;
    }
    private TextView button(String text,Runnable action){
        TextView b=label(text,20);b.setGravity(Gravity.CENTER);b.setFocusable(true);b.setClickable(true);
        b.setMinHeight(ui(54));b.setPadding(ui(22),0,ui(22),0);b.setBackground(focusBackground());
        b.setOnClickListener(v->action.run());return b;
    }
    private void addGap(LinearLayout parent,float width,float height){
        View gap=new View(this);parent.addView(gap,new LinearLayout.LayoutParams(ui(width),ui(height)));
    }
    private LinearLayout navItem(String title,boolean active,Runnable action){
        LinearLayout wrap=new LinearLayout(this);wrap.setOrientation(LinearLayout.VERTICAL);wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView item=label(title,"Compacto".equals(pref("menuSize","Compacto"))?20:24);if(active)item.setTextColor(accent());item.setGravity(Gravity.CENTER);item.setFocusable(true);item.setClickable(true);
        item.setPadding(ui(18),0,ui(18),0);item.setOnClickListener(v->action.run());
        GradientDrawable normal=shape(active&&"Fondo".equals(pref("indicator","Línea"))?0xFF20333B:Color.TRANSPARENT,8);GradientDrawable focused=shape(0xFF18252B,8);focused.setStroke(ui(1),0xFF496C78);
        StateListDrawable state=new StateListDrawable();state.addState(new int[]{android.R.attr.state_focused},focused);state.addState(new int[]{},normal);item.setBackground(state);
        wrap.addView(item,new LinearLayout.LayoutParams(-2,ui(46)));
        View line=new View(this);line.setBackgroundColor(active&&"Línea".equals(pref("indicator","Línea"))?accent():Color.TRANSPARENT);
        wrap.addView(line,new LinearLayout.LayoutParams(-1,ui(active?3:2)));
        return wrap;
    }
    private LinearLayout header(){
        LinearLayout header=new LinearLayout(this);header.setOrientation(LinearLayout.HORIZONTAL);header.setGravity(Gravity.CENTER_VERTICAL);
        boolean centered="Centrado".equals(pref("alignment","Centrado"));
        LinearLayout left=new LinearLayout(this);left.setGravity(Gravity.CENTER_VERTICAL);
        if(flag("logo",true)){TextView logo=label("One.tv",30);logo.setTextColor(accent());left.addView(logo,new LinearLayout.LayoutParams(ui(155),ui(54)));}
        header.addView(left,centered?new LinearLayout.LayoutParams(0,ui(54),1):new LinearLayout.LayoutParams(-2,ui(54)));
        LinearLayout navRow=new LinearLayout(this);navRow.setGravity(Gravity.CENTER_VERTICAL);
        navRow.addView(navItem("Inicio",nav.screen==Navigation.Screen.HOME&&libraryTab.isEmpty(),()->screen(Navigation.Screen.HOME)));
        for(String tab:tabs()){if(!flag("tab."+tab,true))continue;
            boolean tvTab="TV".equals(tab);boolean active=tvTab?(nav.screen==Navigation.Screen.CHANNELS||nav.screen==Navigation.Screen.LIVE):nav.screen==Navigation.Screen.HOME&&tab.equals(libraryTab);
            navRow.addView(navItem(tab,active,()->{if(tvTab)screen(Navigation.Screen.CHANNELS);else library(tab);}));
        }
        header.addView(navRow,new LinearLayout.LayoutParams(-2,ui(54)));
        LinearLayout right=new LinearLayout(this);right.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
        if(flag("clock",false)){TextView clock=label(new java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(new java.util.Date()),18);right.addView(clock);}
        TextView search=button("⌕",()->Toast.makeText(this,"Buscador próximamente",Toast.LENGTH_SHORT).show());search.setContentDescription("Buscar");right.addView(search,new LinearLayout.LayoutParams(ui(58),ui(48)));
        TextView gear=button("⚙",()->screen(Navigation.Screen.SETTINGS));gear.setContentDescription("Ajustes");right.addView(gear,new LinearLayout.LayoutParams(ui(58),ui(48)));
        header.addView(right,new LinearLayout.LayoutParams(0,ui(54),1));
        return header;
    }
    private void screen(Navigation.Screen s){libraryTab="";homeSettings=false;nav.show(s);render();}
    private void render(){
        overlay.removeAllViews();boolean live=nav.screen==Navigation.Screen.LIVE;
        if(hbb!=null)hbb.menu(!live);overlay.setVisibility(live?View.GONE:View.VISIBLE);
        if(live){root.requestFocus();return;}
        hud.setVisibility(View.GONE);overlay.setBackgroundColor(Color.BLACK);
        LinearLayout page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);page.setPadding(ui(56),ui(34),ui(56),ui(34));overlay.addView(page,new FrameLayout.LayoutParams(-1,-1));
        page.addView(header(),new LinearLayout.LayoutParams(-1,ui(58)));if(preview){TextView demo=label("VISTA PREVIA · Datos de ejemplo · Sin reproducción",16);demo.setTextColor(accent());page.addView(demo);}
        addGap(page,1,42);
        if(nav.screen==Navigation.Screen.HOME){
            if(!libraryTab.isEmpty()){page.addView(label(libraryTab,38));addGap(page,1,20);TextView launch=button("Música".equals(libraryTab)?"Radio IPTV":"Abrir vídeo local",()->StreamActivity.open(this,libraryTab));page.addView(launch,new LinearLayout.LayoutParams(ui(320),ui(54)));launch.requestFocus();return;}
            boolean first="Canales primero".equals(pref("rowOrder","Destacado primero"));if(first)channelRow(page);
            TextView eyebrow=label("TELEVISIÓN EN DIRECTO",16);eyebrow.setTextColor(0xFF9BAAB1);page.addView(eyebrow);
            addGap(page,1,10);
            TextView title=label("Live TV",38);title.setTextColor(Color.WHITE);page.addView(title);
            addGap(page,1,12);
            TextView description=label("TDT · IPTV · Televisión en directo",20);description.setTextColor(0xFFB8C2C7);page.addView(description);
            addGap(page,1,36);
            LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);card.setGravity(Gravity.CENTER_VERTICAL);card.setPadding(ui(30),ui(22),ui(30),ui(22));card.setBackground(shape(PANEL,14));
            TextView cardTitle=label(index>=0?"Continuar viendo":"Televisión digital terrestre",24);cardTitle.setTextColor(CYAN);card.addView(cardTitle);
            addGap(card,1,10);
            TextView cardText=label(index>=0?channels.get(index).label():"Selecciona un canal para comenzar",22);cardText.setTextColor(Color.WHITE);card.addView(cardText);
            LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(ui(690),ui(150));if(flag("featured",true)&&!"Sin banner".equals(pref("banner","Compacto"))&&(index<0||flag("continue",true))){if("Grande".equals(pref("banner","Compacto")))cardParams.height=ui(220);page.addView(card,cardParams);}
            addGap(page,1,26);
            TextView open=button(index>=0?"Volver al canal":"Abrir Live TV",()->screen(Navigation.Screen.CHANNELS));page.addView(open,new LinearLayout.LayoutParams(ui(220),ui(54)));open.requestFocus();if(!first)channelRow(page);return;
        }
        if(nav.screen==Navigation.Screen.SETTINGS){
            if(homeSettings){homeOptions(page);return;}
            TextView title=label("Ajustes",38);page.addView(title);
            addGap(page,1,12);
            TextView info=label("TDT · Android TV\nMotor HbbTV: "+(preview?"no disponible (vista previa)":hbb.running()?"iniciado":"no iniciado")+"\nProceso: "+(android.os.Process.is64Bit()?"64":"32")+" bits",20);info.setTextColor(0xFFB8C2C7);page.addView(info);
            addGap(page,1,26);
            page.addView(button("Fuentes",()->startActivity(new android.content.Intent(this,Sources.class))),new LinearLayout.LayoutParams(ui(420),ui(54)));addGap(page,1,12);
            TextView settingsHome=button("Pantalla de inicio (Home)",()->{homeSettings=true;render();});page.addView(settingsHome,new LinearLayout.LayoutParams(ui(420),ui(54)));addGap(page,1,12);
            TextView update=button("Actualizar canales",()->{screen(Navigation.Screen.CHANNELS);load();});page.addView(update,new LinearLayout.LayoutParams(ui(260),ui(54)));update.requestFocus();return;
        }
        LinearLayout liveHeader=new LinearLayout(this);
        liveHeader.setGravity(Gravity.CENTER_VERTICAL);
        liveHeader.addView(label("Live TV",34),new LinearLayout.LayoutParams(0,-2,1));
        TextView streams=button("IPTV",()->StreamActivity.open(this,"TV"));
        liveHeader.addView(streams,new LinearLayout.LayoutParams(ui(150),ui(50)));
        page.addView(liveHeader,new LinearLayout.LayoutParams(ui(820),-2));
        addGap(page,1,16);
        if(channels.isEmpty()){page.addView(label(loading?"Cargando canales…":loadError.isEmpty()?"No hay canales TDT disponibles. Sintonízalos en el televisor.":loadError,22));addGap(page,1,20);TextView reload=button("Actualizar",this::load);page.addView(reload,new LinearLayout.LayoutParams(ui(190),ui(54)));reload.requestFocus();return;}
        ListView list=new ListView(this);list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);list.setDivider(new ColorDrawable(0xFF242A2E));list.setDividerHeight(ui(1));list.setSelector(new ColorDrawable(Color.TRANSPARENT));list.setPadding(0,ui(4),0,0);list.setClipToPadding(false);
        ArrayList<String> names=new ArrayList<>();for(Channels.Channel c:channels)names.add(c.label());
        list.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,names){@Override public View getView(int pos,View view,ViewGroup parent){
            TextView row=(TextView)super.getView(pos,view,parent);row.setTextColor(Color.WHITE);row.setTextSize(TypedValue.COMPLEX_UNIT_PX,ui(22));row.setGravity(Gravity.CENTER_VERTICAL);row.setIncludeFontPadding(false);row.setPadding(ui(24),0,ui(24),0);row.setMinHeight(ui(64));row.setBackground(focusBackground());return row;}});
        page.addView(list,new LinearLayout.LayoutParams(ui(820),0,1));list.setOnItemClickListener((parent,v,pos,id)->select(pos));list.requestFocus();list.setSelection(Math.max(0,index));
    }
    private void select(int next){if(channels.isEmpty())return;if(preview){index=Math.floorMod(next,channels.size());Toast.makeText(this,channels.get(index).label()+" · Canal de ejemplo",Toast.LENGTH_SHORT).show();screen(Navigation.Screen.HOME);return;}int i=Math.floorMod(next,channels.size());boolean same=index==i&&nav.hasChannel;nav.selected();render();if(same){show(channels.get(index).label(),true);return;}index=i;Channels.Channel c=channels.get(i);long token=++generation;videoReady=false;hbb.channel(c.id,c.serviceId,c.name);show("Sintonizando "+c.label(),false);
        tv.setCallback(new TvView.TvInputCallback(){private boolean current(String input){return !destroyed&&generation==token&&c.input.equals(input);}
            @Override public void onVideoAvailable(String input){if(!current(input))return;videoReady=true;hbb.video(true,sessionId());show(c.label(),true);Log.i(TAG,"video ready channel="+c.id);}
            @Override public void onVideoUnavailable(String input,int reason){if(!current(input))return;videoReady=false;hbb.video(false,-1);Log.d(TAG,"video unavailable reason="+reason);}
            @Override public void onConnectionFailed(String input){if(current(input)){videoReady=false;hbb.video(false,-1);show("No se pudo conectar al sintonizador",false);}}
            @Override public void onDisconnected(String input){if(current(input)){videoReady=false;hbb.video(false,-1);show("Sintonizador desconectado",false);}}
        });
        try{tv.tune(c.input,TvContract.buildChannelUri(c.id));tv.setStreamVolume(1f);getPreferences(MODE_PRIVATE).edit().putLong("lastChannel",c.id).apply();Log.i(TAG,"tune channel="+c.id+" generation="+token);}catch(RuntimeException e){Log.e(TAG,"Tune failed",e);show("Error de sintonización",false);}
    }
    private void show(String t,boolean temp){if(nav.screen!=Navigation.Screen.LIVE)return;main.removeCallbacks(hideHud);hud.setText(t);hud.setVisibility(View.VISIBLE);if(temp)main.postDelayed(hideHud,3000);}
    private void back(){if(nav.screen==Navigation.Screen.SETTINGS&&homeSettings){homeSettings=false;render();return;}if(nav.screen==Navigation.Screen.HOME&&!libraryTab.isEmpty()){libraryTab="";render();return;}if(nav.screen==Navigation.Screen.LIVE&&hbb.interactive()&&!hbb.atresBroadcast()&&hbb.key(KeyEvent.KEYCODE_BACK))return;switch(nav.back(SystemClock.elapsedRealtime())){case WARN_EXIT:Toast.makeText(this,"Pulsa atrás de nuevo para salir",Toast.LENGTH_SHORT).show();break;case EXIT:finish();break;default:render();}}
    @Override public void onBackPressed(){back();}
    @Override public boolean dispatchKeyEvent(KeyEvent e){int code=e.getKeyCode();if(e.getAction()==KeyEvent.ACTION_DOWN)Log.i(TAG,"keycode="+code);if(e.getAction()==KeyEvent.ACTION_UP&&consumed.remove(code))return true;if(nav.screen==Navigation.Screen.LIVE&&code==KeyEvent.KEYCODE_PROG_BLUE){
            if(e.getAction()==KeyEvent.ACTION_DOWN){
                if(consumed.contains(code))return true;
                if(e.getRepeatCount()==0&&hbb.blue()){consumed.add(code);return true;}
            }
            return tv.dispatchKeyEvent(e);
        }
        if(e.getAction()!=KeyEvent.ACTION_DOWN)return super.dispatchKeyEvent(e);
        if(code==KeyEvent.KEYCODE_BACK){if(e.getRepeatCount()==0)back();
            else if(nav.screen==Navigation.Screen.LIVE&&e.getEventTime()-e.getDownTime()>=1000)
                screen(Navigation.Screen.CHANNELS);
            consumed.add(code);return true;}
        if(nav.screen!=Navigation.Screen.LIVE)return super.dispatchKeyEvent(e);
        if(code==KeyEvent.KEYCODE_CHANNEL_UP||code==KeyEvent.KEYCODE_CHANNEL_DOWN){select(index+(code==KeyEvent.KEYCODE_CHANNEL_UP?1:-1));consumed.add(code);return true;}
        if(hbb.key(code)){consumed.add(code);return true;}
        if(code>=183&&code<=185)return super.dispatchKeyEvent(e);
        if(code==KeyEvent.KEYCODE_DPAD_LEFT&&!hbb.interactive()){screen(Navigation.Screen.CHANNELS);consumed.add(code);return true;}
        if(code==KeyEvent.KEYCODE_DPAD_CENTER&&hbb.onHook()){hbb.blue();consumed.add(code);return true;}
        if(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER){if(index>=0)show(channels.get(index).label(),true);consumed.add(code);return true;}
        return super.dispatchKeyEvent(e);
    }
    @Override protected void onPause(){super.onPause();if(tv!=null)tv.setStreamVolume(0f);}
    @Override protected void onResume(){super.onResume();if(tv!=null)tv.setStreamVolume(1f);}
    @Override protected void onDestroy(){destroyed=true;generation++;main.removeCallbacksAndMessages(null);io.shutdownNow();if(hbb!=null)hbb.close();if(tv!=null)tv.reset();super.onDestroy();}
}
