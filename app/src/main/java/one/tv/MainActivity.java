package one.tv;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.tv.TvContract;
import android.media.tv.TvView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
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
        setContentView(root);render();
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
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(String t,int size){TextView v=new TextView(this);v.setText(t);v.setTextColor(Color.WHITE);v.setTextSize(size);return v;}
    private Button button(String text,Runnable action){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextSize(18);b.setOnClickListener(v->action.run());return b;}
    private void screen(Navigation.Screen s){nav.show(s);render();}
    private void render(){
        overlay.removeAllViews();boolean live=nav.screen==Navigation.Screen.LIVE;
        hbb.menu(!live);overlay.setVisibility(live?View.GONE:View.VISIBLE);
        if(live){root.requestFocus();return;}
        hud.setVisibility(View.GONE);overlay.setBackgroundColor(nav.screen==Navigation.Screen.CHANNELS?0xEE101418:0xFF101418);
        LinearLayout page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);page.setPadding(dp(28),dp(20),dp(28),dp(20));overlay.addView(page,new FrameLayout.LayoutParams(-1,-1));
        TextView title=label("One.tv",30);title.setTextColor(0xFF8EDAFF);page.addView(title);
        LinearLayout header=new LinearLayout(this);header.setOrientation(LinearLayout.HORIZONTAL);page.addView(header,new LinearLayout.LayoutParams(-1,-2));
        Button liveButton=button("TV en directo",()->screen(Navigation.Screen.CHANNELS));header.addView(liveButton);
        Button settings=button("⚙ Configuración",()->screen(Navigation.Screen.SETTINGS));header.addView(settings);
        if(nav.screen==Navigation.Screen.HOME){page.addView(label("Televisión digital terrestre",22));if(index>=0)page.addView(button("Volver al canal: "+channels.get(index).name,()->screen(Navigation.Screen.LIVE)));liveButton.requestFocus();return;}
        if(nav.screen==Navigation.Screen.SETTINGS){page.addView(label("TDT · Android TV\nMotor HbbTV: "+(hbb.running()?"iniciado":"no iniciado")+"\nProceso: "+(android.os.Process.is64Bit()?"64":"32")+" bits",18));page.addView(button("Actualizar canales",()->{screen(Navigation.Screen.CHANNELS);load();}));settings.requestFocus();return;}
        if(channels.isEmpty()){page.addView(label(loading?"Cargando canales…":loadError.isEmpty()?"No hay canales TDT disponibles. Sintonízalos en el televisor.":loadError,20));Button reload=button("Actualizar",this::load);page.addView(reload);reload.requestFocus();return;}
        ListView list=new ListView(this);list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);list.setDividerHeight(dp(1));
        ArrayList<String> names=new ArrayList<>();for(Channels.Channel c:channels)names.add(c.label());
        list.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_list_item_activated_1,names){@Override public View getView(int pos,View view,ViewGroup parent){TextView row=(TextView)super.getView(pos,view,parent);row.setTextColor(Color.WHITE);row.setTextSize(20);row.setMinHeight(dp(48));return row;}});
        page.addView(list,new LinearLayout.LayoutParams(-1,0,1));list.setOnItemClickListener((parent,v,pos,id)->select(pos));list.requestFocus();list.setSelection(Math.max(0,index));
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
    @Override protected void onResume(){super.onResume();if(tv!=null)tv.setStreamVolume(1f);}
    @Override protected void onDestroy(){destroyed=true;generation++;main.removeCallbacksAndMessages(null);io.shutdownNow();if(hbb!=null)hbb.close();if(tv!=null)tv.reset();super.onDestroy();}
}
