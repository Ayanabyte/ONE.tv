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
    private int homeTab=0;
    private final String[] homeTabs={"Live TV","EPG","Música","Series","Películas"};
    private NativeHbb hbb;
    private TextView hud;
    private int index=-1;
    private long generation;
    private boolean destroyed,loading,videoReady;
    private String loadError="";
    private final Runnable hideHud=()->{if(hud!=null)hud.setVisibility(View.GONE);};

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        immersive();
        root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);root.setFocusableInTouchMode(true);
        tv=new TvView(this);tv.setFocusable(false);tv.setFocusableInTouchMode(false);
        root.addView(tv,new FrameLayout.LayoutParams(-1,-1));
        browserHost=new FrameLayout(this);browserHost.setBackgroundColor(Color.TRANSPARENT);
        root.addView(browserHost,new FrameLayout.LayoutParams(-1,-1));
        hbb=new NativeHbb(this,browserHost);
        hud=label("",20);hud.setPadding(dp(24),dp(12),dp(24),dp(12));hud.setBackgroundColor(0xDD141A20);
        root.addView(hud,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));hud.setVisibility(View.GONE);
        overlay=new FrameLayout(this);root.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        setContentView(root);root.post(()->{if(!destroyed)render();});
        if(checkSelfPermission(READ)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{READ},31);else load();
        Log.i(TAG,"UI ready; one TvView for Activity lifetime; pid="+android.os.Process.myPid());
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused)immersive();}
    private void immersive(){getWindow().getDecorView().setSystemUiVisibility(5894);}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grants){super.onRequestPermissionsResult(r,p,grants);if(r==31){if(checkSelfPermission(READ)==PackageManager.PERMISSION_GRANTED)load();else{loadError="Permiso de acceso a canales no concedido.";render();}}}
    private void load(){if(loading||destroyed)return;loading=true;loadError="";render();io.execute(()->{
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
        return Math.max(0.75f,Math.min(1.25f,Math.min(width/1920f,height/1080f)));
    }
    private int ui(float n){int w=root==null?0:root.getWidth();int h=root==null?0:root.getHeight();if(w<=0||h<=0){w=getResources().getDisplayMetrics().widthPixels;h=getResources().getDisplayMetrics().heightPixels;}return Math.max(1,Math.round(n*Math.min(w/1920f,h/1080f)));}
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
        TextView item=label(title,20);item.setGravity(Gravity.CENTER);item.setFocusable(true);item.setClickable(true);
        item.setPadding(ui(18),0,ui(18),0);item.setOnClickListener(v->action.run());
        GradientDrawable normal=shape(Color.TRANSPARENT,8);GradientDrawable focused=shape(0xFF18252B,8);focused.setStroke(ui(1),0xFF496C78);
        StateListDrawable state=new StateListDrawable();state.addState(new int[]{android.R.attr.state_focused},focused);state.addState(new int[]{},normal);item.setBackground(state);
        wrap.addView(item,new LinearLayout.LayoutParams(-2,ui(46)));
        View line=new View(this);line.setBackgroundColor(active?CYAN:Color.TRANSPARENT);
        wrap.addView(line,new LinearLayout.LayoutParams(-1,ui(active?3:2)));
        return wrap;
    }
    private LinearLayout header(){
        LinearLayout header=new LinearLayout(this);header.setOrientation(LinearLayout.HORIZONTAL);header.setGravity(Gravity.CENTER_VERTICAL);
        TextView logo=label("One.tv",34);logo.setTextColor(CYAN);header.addView(logo,new LinearLayout.LayoutParams(ui(170),ui(54)));
        LinearLayout navRow=new LinearLayout(this);navRow.setOrientation(LinearLayout.HORIZONTAL);navRow.setGravity(Gravity.CENTER_VERTICAL);
        navRow.addView(navItem("Live TV",nav.screen==Navigation.Screen.CHANNELS||nav.screen==Navigation.Screen.LIVE,()->screen(Navigation.Screen.CHANNELS)));
        addGap(navRow,10,1);
        navRow.addView(navItem("Ajustes",nav.screen==Navigation.Screen.SETTINGS,()->screen(Navigation.Screen.SETTINGS)));
        LinearLayout.LayoutParams navParams=new LinearLayout.LayoutParams(-2,ui(54));navParams.gravity=Gravity.CENTER_VERTICAL;
        header.addView(navRow,navParams);
        return header;
    }
    private void screen(Navigation.Screen s){nav.show(s);render();}
    private void render(){
        overlay.removeAllViews();boolean live=nav.screen==Navigation.Screen.LIVE;
        hbb.menu(!live);overlay.setVisibility(live?View.GONE:View.VISIBLE);
        if(live){tv.setVisibility(View.VISIBLE);tv.setStreamVolume(1f);root.requestFocus();return;}
        tv.setVisibility(View.INVISIBLE);tv.setStreamVolume(0f);
        hud.setVisibility(View.GONE);overlay.setBackgroundColor(Color.BLACK);
        if(nav.screen==Navigation.Screen.HOME){renderNewHome();return;}
        LinearLayout page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);page.setPadding(ui(56),ui(34),ui(56),ui(34));overlay.addView(page,new FrameLayout.LayoutParams(-1,-1));
        page.addView(header(),new LinearLayout.LayoutParams(-1,ui(58)));
        addGap(page,1,42);
        if(nav.screen==Navigation.Screen.SETTINGS){
            TextView title=label("Ajustes",38);page.addView(title);
            addGap(page,1,12);
            TextView info=label("TDT · Android TV\nMotor HbbTV: "+(hbb.running()?"iniciado":"no iniciado")+"\nProceso: "+(android.os.Process.is64Bit()?"64":"32")+" bits",20);info.setTextColor(0xFFB8C2C7);page.addView(info);
            addGap(page,1,26);
            TextView update=button("Actualizar canales",()->{screen(Navigation.Screen.CHANNELS);load();});page.addView(update,new LinearLayout.LayoutParams(ui(260),ui(54)));update.requestFocus();return;
        }
        TextView title=label("Live TV",34);page.addView(title);
        addGap(page,1,16);
        if(channels.isEmpty()){page.addView(label(loading?"Cargando canales…":loadError.isEmpty()?"No hay canales TDT disponibles. Sintonízalos en el televisor.":loadError,22));addGap(page,1,20);TextView reload=button("Actualizar",this::load);page.addView(reload,new LinearLayout.LayoutParams(ui(190),ui(54)));reload.requestFocus();return;}
        ListView list=new ListView(this);list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);list.setDivider(new ColorDrawable(0xFF242A2E));list.setDividerHeight(ui(1));list.setSelector(new ColorDrawable(Color.TRANSPARENT));list.setPadding(0,ui(4),0,0);list.setClipToPadding(false);
        ArrayList<String> names=new ArrayList<>();for(Channels.Channel c:channels)names.add(c.label());
        list.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,names){@Override public View getView(int pos,View view,ViewGroup parent){
            TextView row=(TextView)super.getView(pos,view,parent);row.setTextColor(Color.WHITE);row.setTextSize(TypedValue.COMPLEX_UNIT_PX,ui(22));row.setGravity(Gravity.CENTER_VERTICAL);row.setIncludeFontPadding(false);row.setPadding(ui(24),0,ui(24),0);row.setMinHeight(ui(64));row.setBackground(focusBackground());return row;}});
        page.addView(list,new LinearLayout.LayoutParams(ui(820),0,1));list.setOnItemClickListener((parent,v,pos,id)->select(pos));list.requestFocus();list.setSelection(Math.max(0,index));
    }
    private void renderNewHome(){
        // A new, deliberately small Home: explicit measured widths, no vendor widgets,
        // no image requests and no preview surface until the navigation is verified.
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);page.setBackgroundColor(Color.BLACK);
        page.setPadding(ui(56),ui(36),ui(56),ui(36));
        overlay.addView(page,new FrameLayout.LayoutParams(-1,-1));
        FrameLayout top=new FrameLayout(this);
        page.addView(top,new LinearLayout.LayoutParams(-1,ui(76)));
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(bar,new FrameLayout.LayoutParams(-2,-1,Gravity.CENTER));
        final TextView[] tabs=new TextView[homeTabs.length];
        final View[] lines=new View[homeTabs.length];
        FrameLayout content=new FrameLayout(this);content.setBackgroundColor(Color.BLACK);
        Runnable update=()->{
            for(int j=0;j<tabs.length;j++){tabs[j].setTextColor(j==homeTab?Color.WHITE:0xffbdbdbd);lines[j].setBackgroundColor(j==homeTab?0xff00c8ef:Color.TRANSPARENT);}
            content.removeAllViews();
            if(homeTab==0){
                LinearLayout group=new LinearLayout(this);group.setOrientation(LinearLayout.VERTICAL);
                content.addView(group,new FrameLayout.LayoutParams(-1,-2));
                TextView heading=label("Televisión en directo",36);heading.setTypeface(null,android.graphics.Typeface.BOLD);group.addView(heading);
                addGap(group,1,24);
                TextView open=button("Ver canales",()->screen(Navigation.Screen.CHANNELS));
                group.addView(open,new LinearLayout.LayoutParams(ui(260),ui(64)));
            }else{
                TextView title=label(homeTabs[homeTab],36);content.addView(title);
            }
        };
        int[] widths={180,125,155,145,185};
        for(int i=0;i<homeTabs.length;i++){
            final int n=i;LinearLayout item=new LinearLayout(this);item.setOrientation(LinearLayout.VERTICAL);item.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView t=label(homeTabs[i],32);t.setGravity(Gravity.CENTER);t.setSingleLine(true);t.setFocusable(true);t.setClickable(true);t.setId(View.generateViewId());
            t.setBackgroundColor(Color.BLACK);tabs[i]=t;
            item.addView(t,new LinearLayout.LayoutParams(-1,ui(60)));
            View line=new View(this);lines[i]=line;item.addView(line,new LinearLayout.LayoutParams(ui(i==0?76:56),ui(3)));
            bar.addView(item,new LinearLayout.LayoutParams(ui(widths[i]),-1));
            t.setOnFocusChangeListener((v,focused)->{if(focused&&homeTab!=n){homeTab=n;update.run();}});
            t.setOnClickListener(v->{homeTab=n;update.run();});
        }
        LinearLayout actions=new LinearLayout(this);actions.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(actions,new FrameLayout.LayoutParams(-2,-1,Gravity.RIGHT|Gravity.CENTER_VERTICAL));
        View search=homeIcon(true);search.setContentDescription("Buscar");search.setOnClickListener(v->{});actions.addView(search,new LinearLayout.LayoutParams(ui(64),ui(60)));
        View gear=homeIcon(false);gear.setContentDescription("Ajustes");gear.setOnClickListener(v->screen(Navigation.Screen.SETTINGS));actions.addView(gear,new LinearLayout.LayoutParams(ui(64),ui(60)));
        for(int i=0;i<tabs.length;i++){if(i>0)tabs[i].setNextFocusLeftId(tabs[i-1].getId());if(i+1<tabs.length)tabs[i].setNextFocusRightId(tabs[i+1].getId());}
        search.setId(View.generateViewId());gear.setId(View.generateViewId());
        tabs[tabs.length-1].setNextFocusRightId(search.getId());search.setNextFocusLeftId(tabs[tabs.length-1].getId());search.setNextFocusRightId(gear.getId());gear.setNextFocusLeftId(search.getId());
        addGap(page,1,64);page.addView(content,new LinearLayout.LayoutParams(-1,0,1));update.run();tabs[homeTab].requestFocus();
    }
    private View homeIcon(boolean search){
        View icon=new View(this){
            final android.graphics.Paint p=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas c){
                super.onDraw(c);c.save();c.translate(getWidth()/2f,getHeight()/2f);float u=ui(32)/24f;c.scale(u,u);
                p.setColor(isFocused()?0xff00c8ef:Color.WHITE);p.setStrokeWidth(1.7f);p.setStyle(android.graphics.Paint.Style.STROKE);p.setStrokeCap(android.graphics.Paint.Cap.ROUND);p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                if(search){c.drawCircle(-2,-2,7,p);c.drawLine(3,3,10,10,p);}else{
                    android.graphics.Path path=new android.graphics.Path();
                    for(int i=0;i<48;i++){double angle=i*Math.PI/24;float r=(i%6==0||i%6==5)?8.4f:10.7f;float x=(float)Math.cos(angle)*r,y=(float)Math.sin(angle)*r;if(i==0)path.moveTo(x,y);else path.lineTo(x,y);}
                    path.close();c.drawPath(path,p);c.drawCircle(0,0,3.8f,p);
                }c.restore();
            }
        };
        icon.setFocusable(true);icon.setClickable(true);icon.setOnFocusChangeListener((v,f)->v.invalidate());return icon;
    }
    private void select(int next){if(channels.isEmpty())return;int i=Math.floorMod(next,channels.size());boolean same=index==i&&nav.hasChannel;nav.selected();render();if(same){show(channels.get(index).label(),true);return;}index=i;Channels.Channel c=channels.get(i);long token=++generation;videoReady=false;hbb.channel(c.id,c.serviceId,c.name);show("Sintonizando "+c.label(),false);
        tv.setCallback(new TvView.TvInputCallback(){private boolean current(String input){return !destroyed&&generation==token&&c.input.equals(input);}
            @Override public void onVideoAvailable(String input){if(!current(input))return;videoReady=true;hbb.video(true,sessionId());show(c.label(),true);Log.i(TAG,"video ready channel="+c.id);}
            @Override public void onVideoUnavailable(String input,int reason){if(!current(input))return;videoReady=false;hbb.video(false,-1);Log.d(TAG,"video unavailable reason="+reason);}
            @Override public void onConnectionFailed(String input){if(current(input)){videoReady=false;hbb.video(false,-1);show("No se pudo conectar al sintonizador",false);}}
            @Override public void onDisconnected(String input){if(current(input)){videoReady=false;hbb.video(false,-1);show("Sintonizador desconectado",false);}}
        });
        try{tv.tune(c.input,TvContract.buildChannelUri(c.id));tv.setStreamVolume(1f);getPreferences(MODE_PRIVATE).edit().putLong("lastChannel",c.id).apply();Log.i(TAG,"tune channel="+c.id+" generation="+token);}catch(RuntimeException e){Log.e(TAG,"Tune failed",e);show("Error de sintonización",false);}
    }
    private void show(String t,boolean temp){if(nav.screen!=Navigation.Screen.LIVE)return;main.removeCallbacks(hideHud);hud.setText(t);hud.setVisibility(View.VISIBLE);if(temp)main.postDelayed(hideHud,3000);}
    private void back(){if(nav.screen==Navigation.Screen.LIVE&&hbb.interactive()&&!hbb.atresBroadcast()&&hbb.key(KeyEvent.KEYCODE_BACK))return;switch(nav.back(SystemClock.elapsedRealtime())){case WARN_EXIT:Toast.makeText(this,"Pulsa atrás de nuevo para salir",Toast.LENGTH_SHORT).show();break;case EXIT:finish();break;default:render();}}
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
    @Override protected void onResume(){super.onResume();if(tv!=null)tv.setStreamVolume(nav.screen==Navigation.Screen.LIVE?1f:0f);}
    @Override protected void onDestroy(){destroyed=true;generation++;main.removeCallbacksAndMessages(null);io.shutdownNow();if(hbb!=null)hbb.close();if(tv!=null)tv.reset();super.onDestroy();}
}
