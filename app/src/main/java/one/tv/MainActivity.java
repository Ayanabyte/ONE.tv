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
    private final ExecutorService images=Executors.newFixedThreadPool(2);
    private final android.util.LruCache<String,android.graphics.Bitmap> imageCache=new android.util.LruCache<String,android.graphics.Bitmap>(8*1024*1024){@Override protected int sizeOf(String k,android.graphics.Bitmap b){return b.getByteCount();}};
    private HomeUi home;
    private View preview;
    private boolean previewTuning;
    final ArrayList<Program> programs=new ArrayList<>();
    private boolean initial=true;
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
        home=new HomeUi(this); int start=home.p.getInt("startup",0);home.tab=start<5?start:start==6?home.p.getInt("lastTab",0):0;setContentView(root);root.post(()->{if(!destroyed)render();});
        if(checkSelfPermission(READ)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{READ},31);else load();
        Log.i(TAG,"UI ready; one TvView for Activity lifetime; pid="+android.os.Process.myPid());
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused)immersive();}
    private void immersive(){getWindow().getDecorView().setSystemUiVisibility(5894);}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grants){super.onRequestPermissionsResult(r,p,grants);if(r==31){if(checkSelfPermission(READ)==PackageManager.PERMISSION_GRANTED)load();else{loadError="Permiso de acceso a canales no concedido.";render();}}}
    private void load(){if(loading||destroyed)return;loading=true;loadError="";render();io.execute(()->{
        ArrayList<Channels.Channel> result;String error="";
        try{result=Channels.load(this);}catch(RuntimeException e){result=new ArrayList<>();error="No se pudo leer TDT: "+e.getClass().getSimpleName();Log.e(TAG,"TDT query failed",e);}
        final ArrayList<Channels.Channel> data=result;final String message=error;final ArrayList<Program> epg=readPrograms(data);
        main.post(()->{if(destroyed)return;long old=index>=0&&index<channels.size()?channels.get(index).id:-1;channels=data;programs.clear();programs.addAll(epg);index=-1;for(int i=0;i<channels.size();i++)if(channels.get(i).id==old){index=i;break;}loading=false;loadError=message;Log.i(TAG,"channels="+channels.size());if(initial){initial=false;if(home.p.getInt("startup",0)==5&&lastChannel()!=null){playChannel(lastChannel().id);return;}}if(nav.screen!=Navigation.Screen.LIVE)render();});
    });}
    private int sessionId(){try{Object v=tv.getClass().getMethod("getSessionId").invoke(tv);return v instanceof Number?((Number)v).intValue():-1;}catch(Exception e){return -1;}}
    private int dp(int n){int w=getWindow().getDecorView().getWidth();if(w<=0)w=getResources().getDisplayMetrics().widthPixels;return Math.max(1,Math.round(n*w/960f));}
    private TextView label(String t,int size){TextView v=new TextView(this);v.setText(t);v.setTextColor(Color.WHITE);v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,dp(size));return v;}
    private Button button(String text,Runnable action){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,dp(18));b.setTextColor(Color.WHITE);android.graphics.drawable.StateListDrawable bg=new android.graphics.drawable.StateListDrawable();android.graphics.drawable.GradientDrawable focus=new android.graphics.drawable.GradientDrawable();focus.setColor(0xff171717);focus.setStroke(dp(1),HomeUi.CYAN);focus.setCornerRadius(dp(6));android.graphics.drawable.GradientDrawable normal=new android.graphics.drawable.GradientDrawable();normal.setColor(0xff111111);normal.setCornerRadius(dp(6));bg.addState(new int[]{android.R.attr.state_focused},focus);bg.addState(new int[]{},normal);b.setBackground(bg);b.setBackgroundTintList(null);b.setOnClickListener(v->action.run());return b;}
    private void screen(Navigation.Screen s){nav.show(s);render();}
    private void render(){
        preview=null;boolean live=nav.screen==Navigation.Screen.LIVE;tv.setVisibility(View.INVISIBLE);if(live)tv.setLayoutParams(new FrameLayout.LayoutParams(-1,-1));overlay.removeAllViews();
        hbb.menu(!live);overlay.setVisibility(live?View.GONE:View.VISIBLE);
        if(live){tv.setVisibility(View.VISIBLE);tv.setStreamVolume(1f);root.requestFocus();return;}
        tv.setStreamVolume(0f);tv.setVisibility(View.INVISIBLE);
        hud.setVisibility(View.GONE);if(nav.screen==Navigation.Screen.HOME||nav.screen==Navigation.Screen.SETTINGS){overlay.setBackgroundColor(Color.BLACK);home.render(overlay,nav.screen==Navigation.Screen.SETTINGS);return;}overlay.setBackgroundColor(nav.screen==Navigation.Screen.CHANNELS?0xEE000000:0xFF000000);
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
        list.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_list_item_activated_1,names){@Override public View getView(int pos,View view,ViewGroup parent){TextView row=(TextView)super.getView(pos,view,parent);row.setTextColor(Color.WHITE);row.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,dp(17));row.setMinHeight(dp(48));return row;}});
        page.addView(list,new LinearLayout.LayoutParams(-1,0,1));list.setOnItemClickListener((parent,v,pos,id)->select(pos));list.setOnItemLongClickListener((parent,v,pos,id)->{toggleFavorite(channels.get(pos).id);Toast.makeText(this,isFavorite(channels.get(pos).id)?"Añadido a favoritos":"Eliminado de favoritos",Toast.LENGTH_SHORT).show();return true;});list.requestFocus();list.setSelection(Math.max(0,index));
    }
    private void select(int next){if(channels.isEmpty())return;int i=Math.floorMod(next,channels.size());boolean same=index==i&&nav.hasChannel;if(!previewTuning){nav.selected();render();}else nav.hasChannel=true;if(same){if(!previewTuning)remember(channels.get(index).id);tv.setStreamVolume(previewTuning?0f:1f);show(channels.get(index).label(),true);return;}index=i;Channels.Channel c=channels.get(i);if(!previewTuning)remember(c.id);long token=++generation;videoReady=false;hbb.channel(c.id,c.serviceId,c.name);show("Sintonizando "+c.label(),false);
        tv.setCallback(new TvView.TvInputCallback(){private boolean current(String input){return !destroyed&&generation==token&&c.input.equals(input);}
            @Override public void onVideoAvailable(String input){if(!current(input))return;videoReady=true;hbb.video(true,sessionId());show(c.label(),true);Log.i(TAG,"video ready channel="+c.id);}
            @Override public void onVideoUnavailable(String input,int reason){if(!current(input))return;videoReady=false;hbb.video(false,-1);Log.d(TAG,"video unavailable reason="+reason);}
            @Override public void onConnectionFailed(String input){if(current(input)){videoReady=false;hbb.video(false,-1);show("No se pudo conectar al sintonizador",false);}}
            @Override public void onDisconnected(String input){if(current(input)){videoReady=false;hbb.video(false,-1);show("Sintonizador desconectado",false);}}
        });
        try{tv.tune(c.input,TvContract.buildChannelUri(c.id));tv.setStreamVolume(previewTuning?0f:1f);getPreferences(MODE_PRIVATE).edit().putLong("lastChannel",c.id).apply();Log.i(TAG,"tune channel="+c.id+" generation="+token);}catch(RuntimeException e){Log.e(TAG,"Tune failed",e);show("Error de sintonización",false);}
    }
    private void show(String t,boolean temp){if(nav.screen!=Navigation.Screen.LIVE)return;main.removeCallbacks(hideHud);hud.setText(t);hud.setVisibility(View.VISIBLE);if(temp)main.postDelayed(hideHud,3000);}
    private void back(){if(nav.screen==Navigation.Screen.HOME){if(home.editing){home.editing=false;openHome();return;}int mode=home.p.getInt("back",0);if(mode==1){new android.app.AlertDialog.Builder(this).setMessage("¿Cerrar One.tv?").setPositiveButton("Salir",(d,w)->finish()).setNegativeButton("Cancelar",null).show();return;}if(mode==2){finish();return;}if(mode==3&&lastChannel()!=null){playChannel(lastChannel().id);return;}}if(nav.screen==Navigation.Screen.LIVE&&hbb.interactive()&&!hbb.atresBroadcast()&&hbb.key(KeyEvent.KEYCODE_BACK))return;switch(nav.back(SystemClock.elapsedRealtime())){case WARN_EXIT:Toast.makeText(this,"Pulsa Atrás de nuevo para cerrar One.tv",Toast.LENGTH_SHORT).show();break;case EXIT:finish();break;default:render();}}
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
        if(nav.screen!=Navigation.Screen.LIVE){if(nav.screen==Navigation.Screen.HOME&&code==KeyEvent.KEYCODE_DPAD_UP&&home.header!=null&&home.header.getVisibility()!=View.VISIBLE&&home.p.getInt("navigation",2)==2)home.header.setVisibility(View.VISIBLE);return super.dispatchKeyEvent(e);}
        if(code==KeyEvent.KEYCODE_CHANNEL_UP||code==KeyEvent.KEYCODE_CHANNEL_DOWN){select(index+(code==KeyEvent.KEYCODE_CHANNEL_UP?1:-1));consumed.add(code);return true;}
        if(hbb.key(code)){consumed.add(code);return true;}
        if(code>=183&&code<=185)return super.dispatchKeyEvent(e);
        if(code==KeyEvent.KEYCODE_DPAD_LEFT&&!hbb.interactive()){screen(Navigation.Screen.CHANNELS);consumed.add(code);return true;}
        if(code==KeyEvent.KEYCODE_DPAD_CENTER&&hbb.onHook()){hbb.blue();consumed.add(code);return true;}
        if(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER){if(index>=0)show(channels.get(index).label(),true);consumed.add(code);return true;}
        return super.dispatchKeyEvent(e);
    }
    void clearPreview(){preview=null;if(nav.screen!=Navigation.Screen.LIVE){tv.setVisibility(View.INVISIBLE);tv.setStreamVolume(0f);overlay.setBackgroundColor(Color.BLACK);}}
    void showPreview(View target,long id){preview=target;target.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->positionPreview());target.post(()->{if(preview!=target||nav.screen!=Navigation.Screen.HOME)return;positionPreview();for(int i=0;i<channels.size();i++)if(channels.get(i).id==id){previewTuning=true;try{select(i);}finally{previewTuning=false;}break;}});}
    void positionPreview(){if(preview==null||nav.screen!=Navigation.Screen.HOME)return;android.graphics.Rect visible=new android.graphics.Rect();if(!preview.getGlobalVisibleRect(visible)||visible.height()<preview.getHeight()||preview.getWidth()==0){tv.setVisibility(View.INVISIBLE);return;}int[] a=new int[2],b=new int[2];preview.getLocationOnScreen(a);root.getLocationOnScreen(b);FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(preview.getWidth(),preview.getHeight(),Gravity.TOP|Gravity.LEFT);lp.leftMargin=a[0]-b[0];lp.topMargin=a[1]-b[1];FrameLayout.LayoutParams old=(FrameLayout.LayoutParams)tv.getLayoutParams();if(old.width!=lp.width||old.height!=lp.height||old.leftMargin!=lp.leftMargin||old.topMargin!=lp.topMargin)tv.setLayoutParams(lp);if(tv.getVisibility()!=View.VISIBLE){tv.setVisibility(View.VISIBLE);tv.setStreamVolume(0f);}}
    void openHome(){screen(Navigation.Screen.HOME);}
    void openSettings(){screen(Navigation.Screen.SETTINGS);}
    void openChannels(){screen(Navigation.Screen.CHANNELS);}
    void refreshUi(){render();}
    void playChannel(long id){for(int i=0;i<channels.size();i++)if(channels.get(i).id==id){select(i);return;}}
    Channels.Channel lastChannel(){long id=getPreferences(MODE_PRIVATE).getLong("lastChannel",-1);for(Channels.Channel c:channels)if(c.id==id)return c;return channels.isEmpty()?null:channels.get(0);}
    boolean isFavorite(long id){return home.p.getStringSet("favorites",java.util.Collections.emptySet()).contains(""+id);}
    void toggleFavorite(long id){java.util.Set<String> set=new HashSet<>(home.p.getStringSet("favorites",java.util.Collections.emptySet()));if(!set.add(""+id))set.remove(""+id);home.p.edit().putStringSet("favorites",set).apply();render();}
    void remember(long id){ArrayList<String> ids=new ArrayList<>(java.util.Arrays.asList(home.p.getString("history","").split(",")));ids.remove(""+id);ids.remove("");ids.add(0,""+id);while(ids.size()>20)ids.remove(ids.size()-1);home.p.edit().putString("history",String.join(",",ids)).apply();}
    ArrayList<Channels.Channel> widgetChannels(boolean favorites){ArrayList<Channels.Channel> out=new ArrayList<>();if(favorites){for(Channels.Channel c:channels)if(isFavorite(c.id))out.add(c);}else{int limit=new int[]{5,10,15,20}[home.p.getInt("historyLimit",1)];for(String id:home.p.getString("history","").split(","))for(Channels.Channel c:channels)if(id.equals(""+c.id)&&out.size()<limit)out.add(c);}return out;}
    static final class Program {long channel,start,end;String title,image,description;String time(){java.text.SimpleDateFormat f=new java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault());return f.format(new java.util.Date(start))+" – "+f.format(new java.util.Date(end));}}
    Program current(long channel){long now=System.currentTimeMillis();for(Program p:programs)if(p.channel==channel&&p.start<=now&&p.end>now)return p;return null;}
    ArrayList<Program> readPrograms(ArrayList<Channels.Channel> cs){ArrayList<Program> out=new ArrayList<>();long now=System.currentTimeMillis();for(Channels.Channel c:cs){try(android.database.Cursor cur=getContentResolver().query(TvContract.buildProgramsUriForChannel(c.id,now,now+86400000L),new String[]{"title","start_time_utc_millis","end_time_utc_millis","poster_art_uri","short_description"},null,null,null)){if(cur==null)continue;while(cur.moveToNext()){Program p=new Program();p.channel=c.id;p.title=cur.getString(0);if(p.title==null)continue;p.start=cur.getLong(1);p.end=cur.getLong(2);p.image=cur.getString(3);p.description=cur.getString(4);out.add(p);}}catch(Exception e){Log.d(TAG,"EPG unavailable for "+c.id);}}out.sort(java.util.Comparator.comparingLong(p->p.start));return out;}
    void loadImage(android.widget.ImageView image,String uri){if(uri==null||uri.isEmpty()||destroyed)return;android.graphics.Bitmap cached=imageCache.get(uri);if(cached!=null){image.setImageBitmap(cached);return;}images.execute(()->{if(destroyed)return;try{android.net.Uri u=android.net.Uri.parse(uri);java.io.InputStream in;if("https".equals(u.getScheme())||"http".equals(u.getScheme())){java.net.URLConnection conn=new java.net.URL(uri).openConnection();conn.setConnectTimeout(2500);conn.setReadTimeout(2500);in=conn.getInputStream();}else in=getContentResolver().openInputStream(u);try(java.io.InputStream stream=in){android.graphics.BitmapFactory.Options opts=new android.graphics.BitmapFactory.Options();opts.inSampleSize=2;android.graphics.Bitmap b=android.graphics.BitmapFactory.decodeStream(stream,null,opts);if(b!=null){imageCache.put(uri,b);main.post(()->{if(!destroyed&&image.isAttachedToWindow())image.setImageBitmap(b);});}}}catch(Exception ignored){}});}
    @Override protected void onPause(){super.onPause();if(tv!=null)tv.setStreamVolume(0f);}
    @Override protected void onResume(){super.onResume();if(tv!=null)tv.setStreamVolume(nav.screen==Navigation.Screen.LIVE?1f:0f);}
    @Override protected void onDestroy(){destroyed=true;generation++;main.removeCallbacksAndMessages(null);io.shutdownNow();images.shutdownNow();imageCache.evictAll();if(hbb!=null)hbb.close();if(tv!=null)tv.reset();super.onDestroy();}
}
