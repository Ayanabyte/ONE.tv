package one.tv;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;

import android.media.AudioManager;
import android.media.tv.TvContract;
import android.media.tv.TvView;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;

import android.view.WindowManager;
import android.widget.FrameLayout;

import android.widget.TextView;

import android.widget.Toast;
import android.widget.VideoView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends androidx.activity.ComponentActivity {
    private static final String READ="android.permission.READ_TV_LISTINGS", TAG="OneTdt";
    private final Navigation nav=new Navigation();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ExecutorService epgIo = Executors.newSingleThreadExecutor();
    private final TclNativeEpgProbe nativeEpgProbe = new TclNativeEpgProbe();
    // The idle collector owns the same TvView only on the foreground home screen.
    private final java.util.HashMap<Long,Long> idleGuideAttempts=new java.util.HashMap<>();
    private boolean idleGuideRunning;
    private long idleGuideGeneration;
    private final Runnable idleGuideCheck=this::checkIdleGuide;
    private final Runnable idleGuideFinish=this::finishIdleGuide;
    private final HashSet<Integer> consumed=new HashSet<>();
    private List<Channels.Channel> terrestrial = List.of();
    private List<Channels.Channel> channels = List.of();
    private FrameLayout root,browserHost,overlay;
    private TvView tv;
    private TdtGuideVideo tdtGuideVideo;
    private PlaybackGuide playbackGuide;
    private boolean fullPlaybackGuide;
    private NativeHbb hbb;
    private TextView hud;
    private int index=-1;
    private long generation;
    private boolean destroyed, loading, tuning;
    private String loadError="";
    private SettingsHost settingsView;
    private SourceCatalog sourceCatalog;
    private TdtSelection tdtSelection;
    private boolean returningFromSettings;
    private Navigation.Screen settingsOrigin;
    private boolean preview;
    private boolean resumed, applicationOpened;
    private VideoView intro;
    private final Runnable introTimeout = this::finishIntro;
    private void demoChannels() {
        String[] names = {"La 1", "La 2", "Antena 3", "Cuatro", "Telecinco", "laSexta", "Clan", "24h",
                "Teledeporte", "TV3", "SX3", "Esport3", "DMAX", "Neox", "Nova", "Mega"};
        ArrayList<Channels.Channel> sample = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            sample.add(new Channels.Channel(i + 1, "preview", String.valueOf(i + 1), names[i], 0, Channels.Service.TV));
        }
        sample.add(new Channels.Channel(100, "preview", "101", "Radio Nacional", 0, Channels.Service.RADIO));
        sample.add(new Channels.Channel(101, "preview", "102", "Radio Clásica", 0, Channels.Service.RADIO));
        updateChannels(sample);
    }
    private String libraryTab="";
    private android.content.SharedPreferences hp(){return one.tv.system.preferences.OnePreferences.home(this);}
    private boolean flag(String k,boolean d){return hp().getBoolean(k,d);}
    private String pref(String k,String d){return hp().getString(k,d);}
    private String[] tabs(){return pref("tabs","TV,Música,Películas,Series").split(",");}
    private void library(String tab) {
        libraryTab = tab;
        nav.show(Navigation.Screen.HOME);
        render();
    }
    private final Runnable hideHud=()->{if(hud!=null)hud.setVisibility(View.GONE);};

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Catalog.worker.execute(() -> Catalog.open(this).refresh());
        sourceCatalog = new SourceCatalog(this);
        tdtSelection = new TdtSelection(this);
        preview = getPackageName().endsWith(".preview");
        if (!preview) TvUpdates.startup(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        immersive();
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFocusableInTouchMode(true);
        setContentView(root);
    }

    private void startIntro() {
        intro = new VideoView(this);
        intro.setAudioFocusRequest(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
        intro.setFocusable(false);
        intro.setOnCompletionListener(player -> finishIntro());
        intro.setOnErrorListener((player, what, extra) -> {
            Log.w(TAG, "Intro playback failed: " + what + "/" + extra);
            finishIntro();
            return true;
        });
        root.addView(intro, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        intro.setVideoURI(Uri.parse("android.resource://" + getPackageName() + "/" + R.raw.one_intro));
        if (intro != null) resumeIntro();
    }

    private void resumeIntro() {
        main.postDelayed(introTimeout, 15_000);
        intro.start();
    }

    private void releaseIntro() {
        main.removeCallbacks(introTimeout);
        if (intro == null) return;
        VideoView video = intro;
        intro = null;
        video.setOnCompletionListener(null);
        video.setOnErrorListener(null);
        video.stopPlayback();
        root.removeView(video);
    }

    private void finishIntro() {
        if (intro == null) return;
        releaseIntro();
        if (resumed) openApplication();
    }

    private void openApplication() {
        if (applicationOpened) return;
        applicationOpened = true;
        if (preview) {
            demoChannels();
        } else {
            tv = new TvView(this);
            tv.setFocusable(false);
            tv.setFocusableInTouchMode(false);
            root.addView(tv, new FrameLayout.LayoutParams(-1, -1));
            tdtGuideVideo = new TdtGuideVideo(tv, root);
        }
        browserHost = new FrameLayout(this);
        browserHost.setBackgroundColor(Color.TRANSPARENT);
        root.addView(browserHost, new FrameLayout.LayoutParams(-1, -1));
        hud = label("", 20);
        hud.setPadding(dp(24), dp(12), dp(24), dp(12));
        hud.setBackgroundColor(0xDD141A20);
        root.addView(hud, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        hud.setVisibility(View.GONE);
        overlay = new FrameLayout(this);
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        String start = pref("startup", "Inicio");
        if ("TV".equals(start) && flag("tab.TV", true)) {
            nav.show(Navigation.Screen.CHANNELS);
        } else if (!"Inicio".equals(start) && flag("tab." + start, true)) {
            libraryTab = start;
        }
        render();
        if (!preview) {
            if (checkSelfPermission(READ) == PackageManager.PERMISSION_GRANTED) load();
            else requestPermissions(new String[]{READ}, 31);
        }
        Log.i(TAG, "UI ready; pid=" + android.os.Process.myPid());
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused)immersive();}
    private void immersive(){getWindow().getDecorView().setSystemUiVisibility(5894);}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grants){super.onRequestPermissionsResult(r,p,grants);if(r==31){if(checkSelfPermission(READ)==PackageManager.PERMISSION_GRANTED)load();else{loadError="Permiso de acceso a canales no concedido.";refreshTerrestrialSettings();render();}}}
    private void load() {
        if (preview) {
            demoChannels();
            refreshTerrestrialSettings();
            render();
            return;
        }
        if (loading || destroyed) return;
        if (checkSelfPermission(READ) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{READ}, 31);
            return;
        }
        loading = true;
        loadError = "";
        refreshTerrestrialSettings();
        render();
        io.execute(() -> {
            List<Channels.Channel> data;
            String error;
            try {
                data = Channels.load(this);
                error = "";
            } catch (RuntimeException failure) {
                data = null;
                error = "No se pudo leer TDT";
                Log.e(TAG, "TDT query failed", failure);
            }
            List<Channels.Channel> result = data;
            String message = error;
            main.post(() -> {
                if (destroyed) return;
                if (result != null) updateChannels(result);
                loading = false;
                loadError = message;
                refreshTerrestrialSettings();
                Log.i(TAG, "TV channels=" + channels.size());
                if (nav.screen != Navigation.Screen.LIVE) render();
            });
        });
    }

    private void updateChannels(List<Channels.Channel> result) {
        long previous = index >= 0 && index < channels.size() ? channels.get(index).id : getPreferences(MODE_PRIVATE).getLong("lastChannel", -1);
        terrestrial = result;
        channels = new ArrayList<>();
        index = -1;
        for (Channels.Channel channel : result) {
            if (tdtSelection.type(channel) != Channels.Service.TV || !tdtSelection.includes(channel)) continue;
            if (channel.id == previous) index = channels.size();
            // A manually reclassified radio must also appear in the unified TV guide.
            channels.add(channel.service == Channels.Service.TV ? channel :
                    new Channels.Channel(channel.id, channel.input, channel.number, channel.name, channel.serviceId, Channels.Service.TV));
        }
    }

    private void refreshTerrestrialSettings() {
        if (settingsView != null) settingsView.updateTerrestrial(terrestrial, loading, loadError);
    }

    private int sessionId(){try{Object v=tv.getClass().getMethod("getSessionId").invoke(tv);return v instanceof Number?((Number)v).intValue():-1;}catch(Exception e){return -1;}}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(String t,float size){
        TextView v=new TextView(this);
        v.setText(t);v.setTextColor(Color.WHITE);
        float width=getResources().getDisplayMetrics().widthPixels;
        float height=getResources().getDisplayMetrics().heightPixels;
        float scale=Math.max(preview?0.25f:0.75f,Math.min(1.25f,Math.min(width/1920f,height/1080f)));
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                Math.round(size*scale*Float.parseFloat(pref("scale","100 %").split(" ")[0])/100f));
        v.setIncludeFontPadding(false);
        return v;
    }

    void dashboardTab(String tab) {
        if ("Inicio".equals(tab)) screen(Navigation.Screen.HOME);
        else if ("TV".equals(tab)) screen(Navigation.Screen.CHANNELS);
        else library(tab);
    }
    void dashboardTune(int position) { select(position); }
    void dashboardReload() { load(); }
    void dashboardSettings() { openSettings(); }

    private void screen(Navigation.Screen target) {
        libraryTab = "";
        nav.show(target);
        render();
    }

    private void openSettings() {
        settingsOrigin = nav.screen;
        nav.show(Navigation.Screen.SETTINGS);
        render();
    }

    private void closeSettings() {
        syncInteractiveTv(false);
        returningFromSettings = true;
        nav.show(settingsOrigin);
        render();
        returningFromSettings = false;
    }

    private void assignGuide(SourceCatalog.Kind kind, Consumer<EpgMatcher.Result> finish) {
        Channels.Service service = kind == SourceCatalog.Kind.EPG_RADIO
                ? Channels.Service.RADIO : Channels.Service.TV;
        List<String> names = new ArrayList<>();
        for (Channels.Channel channel : terrestrial) {
            if (tdtSelection.type(channel) == service && tdtSelection.includes(channel)) names.add(channel.name);
        }
        List<EpgMatcher.Guide> guides = new ArrayList<>();
        for (SourceCatalog.Entry entry : sourceCatalog.list(kind)) {
            guides.add(new EpgMatcher.Guide(entry.name(), () -> sourceCatalog.openGuide(entry)));
        }
        epgIo.execute(() -> {
            EpgMatcher.Result result = EpgMatcher.assign(names, guides);
            main.post(() -> {
                if (!destroyed) finish.accept(result);
            });
        });
    }

    private void pickSourceDocument(SourceCatalog.Kind kind) {
        try {
            startActivityForResult(kind.picker(), kind.requestCode);
        } catch (ActivityNotFoundException failure) {
            Toast.makeText(this, "El selector de archivos no está disponible en este dispositivo",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 92) {
            if (resultCode == RESULT_OK && data != null) {
                long channelId = data.getLongExtra("guideTdtChannel", -1);
                for (int i = 0; i < channels.size(); i++) {
                    if (channels.get(i).id == channelId) {
                        select(i);
                        break;
                    }
                }
            }
            return;
        }
        SourceCatalog.Kind kind = SourceCatalog.Kind.forRequest(requestCode);
        if (kind == null || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try {
            if (!sourceCatalog.addDocument(kind, data.getData())) {
                Toast.makeText(this, "Esta fuente ya está guardada", Toast.LENGTH_SHORT).show();
                return;
            }
            if (settingsView != null) settingsView.refreshSources(kind);
        } catch (IllegalArgumentException | SecurityException failure) {
            Toast.makeText(this, "No se pudo guardar el acceso a la fuente", Toast.LENGTH_LONG).show();
        }
    }

    void previewGuideOpacity() {
        if (preview || channels.isEmpty()) {
            PlaybackGuide.previewIptv(this);
            return;
        }
        select(index >= 0 && index < channels.size() ? index : 0);
        if (tuning) openPlaybackGuide(true, false);
    }

    private void openPlaybackGuide(boolean editOpacity, boolean full) {
        PlaybackGuide guide = PlaybackGuide.forTdt(this, List.copyOf(channels), index);
        playbackGuide = guide;
        if (editOpacity) guide.startOpacityEdit();
        fullPlaybackGuide = full;
        if (full) {
            if (hbb != null) hbb.menu(true);
            String input = channels.get(index).input;
            guide.startFullGuide(bounds -> {
                if (playbackGuide == guide && tdtGuideVideo != null) {
                    tdtGuideVideo.position(bounds, input);
                }
                return kotlin.Unit.INSTANCE;
            });
        }
        main.removeCallbacks(hideHud);
        hud.setVisibility(View.GONE);
        overlay.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        overlay.addView(playbackGuide.view(), new FrameLayout.LayoutParams(-1, -1));
        overlay.setVisibility(View.VISIBLE);
        overlay.bringToFront();
    }


    void closePlaybackGuide() {
        if (playbackGuide == null) return;
        playbackGuide = null;
        if (tdtGuideVideo != null) tdtGuideVideo.restore();
        overlay.removeAllViews();
        overlay.setVisibility(View.GONE);
        if (fullPlaybackGuide && hbb != null && nav.screen == Navigation.Screen.LIVE) {
            hbb.menu(false);
        }
        fullPlaybackGuide = false;
        root.requestFocus();
    }

    private void render() {
        closePlaybackGuide();
        if (nav.screen == Navigation.Screen.SETTINGS && settingsView != null) return;
        overlay.removeAllViews();
        settingsView = null;
        boolean live = nav.screen == Navigation.Screen.LIVE;
        if (hbb != null) hbb.menu(!live);
        if (!live) stopPlayback();
        overlay.setVisibility(live ? View.GONE : View.VISIBLE);
        if (live) {
            root.requestFocus();
            return;
        }
        hud.setVisibility(View.GONE);
        overlay.setBackgroundColor(android.graphics.Color.BLACK);
        if (nav.screen == Navigation.Screen.SETTINGS) {
            settingsView = new SettingsHost(this, hp(), this::closeSettings, this::load,
                    sourceCatalog, this::pickSourceDocument, tdtSelection,
                    () -> updateChannels(terrestrial), this::assignGuide);
            overlay.addView(settingsView.view(), new FrameLayout.LayoutParams(-1, -1));
            refreshTerrestrialSettings();
            return;
        }

        String active = nav.screen == Navigation.Screen.CHANNELS ? "TV"
                : libraryTab.isEmpty() ? "Inicio" : libraryTab;
        String status = "Todavía no hay canales TDT sintonizados en el televisor.";
        if (loading) status = "Cargando canales…";
        else if (!loadError.isEmpty()) status = loadError;
        else if (channels.isEmpty() && terrestrial.stream().anyMatch(c -> tdtSelection.type(c) == Channels.Service.TV))
            status = "Activa los canales en Ajustes → Fuentes → Canales → TDT.";
        View dashboard = new TvDashboard(this, hp(), active, channels, index, returningFromSettings, status, loading).view();
        overlay.addView(dashboard, new FrameLayout.LayoutParams(-1, -1));
        startIdleGuide();
    }
    private void syncInteractiveTv(boolean startingTdt) {
        if (preview || browserHost == null) return;
        boolean enabled = getSharedPreferences("playback", MODE_PRIVATE).getBoolean("interactive_tv", true);
        if (!enabled && hbb != null) {
            NativeHbb previous = hbb;
            hbb = null;
            previous.close();
        } else if (enabled && startingTdt && hbb == null) {
            hbb = new NativeHbb(this, browserHost);
        }
    }

    private boolean interactiveTvHasFocus() {
        return hbb != null && hbb.interactive() && browserHost.hasFocus();
    }

    private void select(int next){if(channels.isEmpty())return;stopIdleGuide();if(preview){index=Math.floorMod(next,channels.size());Toast.makeText(this,channels.get(index).label()+" · Canal de ejemplo",Toast.LENGTH_SHORT).show();screen(Navigation.Screen.HOME);return;}int i=Math.floorMod(next,channels.size());boolean same=index==i&&tuning;nav.selected();render();if(same){show(channels.get(index).label(),true);return;}nativeEpgProbe.cancel();index=i;Channels.Channel c=channels.get(i);long token=++generation;tuning=true;syncInteractiveTv(true);if(hbb!=null)hbb.channel(c.id,c.serviceId,c.name);show("Sintonizando "+c.label(),false);
        tv.setCallback(new TvView.TvInputCallback(){private boolean current(String input){return !destroyed&&generation==token&&c.input.equals(input);}
            @Override public void onVideoAvailable(String input){if(!current(input))return;if(hbb!=null)hbb.video(true,sessionId());if(tdtGuideVideo!=null)tdtGuideVideo.refresh();show(c.label(),true);Log.i(TAG,"video ready channel="+c.id);if(c.service==Channels.Service.TV)nativeEpgProbe.schedule(MainActivity.this,c.input,c.id,c.name,c.serviceId);}
            @Override public void onVideoUnavailable(String input,int reason){if(!current(input))return;nativeEpgProbe.cancel();if(hbb!=null)hbb.video(false,-1);Log.d(TAG,"video unavailable reason="+reason);}
            @Override public void onConnectionFailed(String input){if(current(input)){nativeEpgProbe.cancel();if(hbb!=null)hbb.video(false,-1);show("No se pudo conectar al sintonizador",false);}}
            @Override public void onDisconnected(String input){if(current(input)){nativeEpgProbe.cancel();if(hbb!=null)hbb.video(false,-1);show("Sintonizador desconectado",false);}}
        });
        try{tv.tune(c.input,TvContract.buildChannelUri(c.id));tv.setStreamVolume(1f);getPreferences(MODE_PRIVATE).edit().putLong("lastChannel",c.id).apply();Log.i(TAG,"tune channel="+c.id+" generation="+token);}catch(RuntimeException e){Log.e(TAG,"Tune failed",e);stopPlayback();show("Error de sintonización",false);}
    }

    private boolean idleGuideAllowed() {
        return !preview && !destroyed && resumed && applicationOpened && tv!=null && !tuning
                && nav.screen==Navigation.Screen.HOME && libraryTab.isEmpty()
                && settingsView==null && playbackGuide==null && !loading && !channels.isEmpty();
    }

    private void startIdleGuide() {
        main.removeCallbacks(idleGuideCheck);
        if(idleGuideAllowed() && !idleGuideRunning)main.postDelayed(idleGuideCheck,8000L);
    }

    private void checkIdleGuide() {
        if(!idleGuideAllowed() || idleGuideRunning)return;
        long token=++idleGuideGeneration;
        long now=SystemClock.elapsedRealtime();
        List<Channels.Channel> candidates=new ArrayList<>();
        for(Channels.Channel c:channels){
            Long last=idleGuideAttempts.get(c.id);
            if(last==null || now-last>=30*60000L)candidates.add(c);
        }
        epgIo.execute(()->{
            Channels.Channel next=null;
            for(Channels.Channel c:candidates){
                if(nativeEpgProbe.needsRefresh(this,c.input,c.id)){next=c;break;}
            }
            Channels.Channel chosen=next;
            main.post(()->{
                if(token!=idleGuideGeneration || !idleGuideAllowed() || idleGuideRunning)return;
                if(chosen==null){main.postDelayed(idleGuideCheck,60000L);return;}
                idleGuideAttempts.put(chosen.id,SystemClock.elapsedRealtime());
                idleGuideRunning=true;
                tv.setCallback(new TvView.TvInputCallback(){
                    private boolean current(String input){return idleGuideRunning && token==idleGuideGeneration &&
                            idleGuideAllowed() && chosen.input.equals(input);}
                    @Override public void onVideoAvailable(String input){
                        if(!current(input))return;
                        tv.setStreamVolume(0f);
                        nativeEpgProbe.schedule(MainActivity.this,chosen.input,chosen.id,chosen.name,chosen.serviceId);
                    }
                    @Override public void onConnectionFailed(String input){if(current(input))finishIdleGuide();}
                    @Override public void onDisconnected(String input){if(current(input))finishIdleGuide();}
                });
                try {
                    tv.setStreamVolume(0f);
                    tv.tune(chosen.input,TvContract.buildChannelUri(chosen.id));
                    tv.setStreamVolume(0f);
                    Log.i("OneEpgNative","Idle collection: "+chosen.name);
                    main.postDelayed(idleGuideFinish,25000L);
                }catch(RuntimeException e){
                    Log.w("OneEpgNative","Idle tune unavailable",e);
                    finishIdleGuide();
                }
            });
        });
    }

    private void finishIdleGuide(){
        stopIdleGuide();
        if(idleGuideAllowed())main.postDelayed(idleGuideCheck,3000L);
    }

    private void stopIdleGuide(){
        ++idleGuideGeneration;
        main.removeCallbacks(idleGuideCheck);
        main.removeCallbacks(idleGuideFinish);
        if(!idleGuideRunning)return;
        idleGuideRunning=false;
        nativeEpgProbe.cancel();
        if(tv==null)return;
        try {
            tv.setCallback(null);
            tv.setStreamVolume(0f);
            tv.reset();
        }catch(RuntimeException e){Log.w("OneEpgNative","Could not release idle session",e);}
    }

    private void stopPlayback() {
        stopIdleGuide();
        nativeEpgProbe.cancel();
        if (!tuning) return;
        if (tdtGuideVideo != null) tdtGuideVideo.restore();
        tuning = false;
        generation++;
        main.removeCallbacks(hideHud);
        tv.setCallback(null);
        if (hbb != null) hbb.video(false, -1);
        try {
            tv.setStreamVolume(0f);
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not mute TV session", failure);
        }
        try {
            tv.reset();
            Log.i(TAG, "TV session released");
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not reset TV session", failure);
        }
    }

    private void show(String t,boolean temp){if(nav.screen!=Navigation.Screen.LIVE||playbackGuide!=null)return;main.removeCallbacks(hideHud);hud.setText(t);hud.setVisibility(View.VISIBLE);if(temp)main.postDelayed(hideHud,3000);}
    private void back() {
        if (intro != null) {
            finishIntro();
            return;
        }
        if (settingsView != null) {
            if (!settingsView.backPanel()) closeSettings();
            return;
        }
        if (nav.screen == Navigation.Screen.HOME && !libraryTab.isEmpty()) {
            libraryTab = "";
            render();
            return;
        }
        if (nav.screen == Navigation.Screen.LIVE && hbb != null && hbb.interactive() && !hbb.atresBroadcast()
                && hbb.key(KeyEvent.KEYCODE_BACK)) return;
        switch (nav.back(SystemClock.elapsedRealtime())) {
            case WARN_EXIT:
                Toast.makeText(this, "Pulsa atrás de nuevo para salir", Toast.LENGTH_SHORT).show();
                break;
            case EXIT:
                finish();
                break;
            default:
                render();
        }
    }
    @Override public void onBackPressed(){back();}
    @Override public boolean dispatchKeyEvent(KeyEvent e){int code=e.getKeyCode();if(e.getAction()==KeyEvent.ACTION_DOWN)Log.i(TAG,"keycode="+code);if (nav.screen == Navigation.Screen.LIVE && (hbb == null || fullPlaybackGuide)
                && code >= KeyEvent.KEYCODE_PROG_RED && code <= KeyEvent.KEYCODE_PROG_BLUE) return true;if(nav.screen==Navigation.Screen.LIVE&&hbb!=null&&code==KeyEvent.KEYCODE_PROG_BLUE){
            if(e.getAction()==KeyEvent.ACTION_DOWN){
                if(consumed.contains(code))return true;
                if(e.getRepeatCount()==0&&hbb.blue()){consumed.add(code);return true;}
            }
            if(e.getAction()==KeyEvent.ACTION_UP&&consumed.remove(code))return true;
            return tv.dispatchKeyEvent(e);
        }
        if (playbackGuide != null && playbackGuide.key(e)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) consumed.add(code);
            else if (e.getAction() == KeyEvent.ACTION_UP) consumed.remove(code);
            return true;
        }
        if(e.getAction()==KeyEvent.ACTION_UP&&consumed.remove(code))return true;
        boolean guideKey = code == KeyEvent.KEYCODE_INFO || code == KeyEvent.KEYCODE_GUIDE
                || ((code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_RIGHT) && playbackGuide == null
                    && !interactiveTvHasFocus());
        if (guideKey && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0
                && nav.screen == Navigation.Screen.LIVE && index >= 0 && index < channels.size()) {
            if (playbackGuide != null) {
                closePlaybackGuide();
            } else {
                openPlaybackGuide(false, code == KeyEvent.KEYCODE_DPAD_RIGHT);
                Log.i(TAG, "Playback guide opened from key=" + code);
            }
            consumed.add(code);
            return true;
        }
        if(e.getAction()!=KeyEvent.ACTION_DOWN)return super.dispatchKeyEvent(e);
        if(code==KeyEvent.KEYCODE_BACK){if(e.getRepeatCount()==0)back();
            else if(nav.screen==Navigation.Screen.LIVE&&e.getEventTime()-e.getDownTime()>=1000)
                screen(Navigation.Screen.CHANNELS);
            consumed.add(code);return true;}
        if (settingsView != null && e.getRepeatCount() == 0) {
            boolean handled = code == KeyEvent.KEYCODE_DPAD_LEFT && settingsView.backPanel()
                    || code == KeyEvent.KEYCODE_DPAD_RIGHT && settingsView.openFocusedPanel();
            if (handled) {
                consumed.add(code);
                return true;
            }
        }
        if(nav.screen!=Navigation.Screen.LIVE)return super.dispatchKeyEvent(e);
        if(code==KeyEvent.KEYCODE_CHANNEL_UP||code==KeyEvent.KEYCODE_CHANNEL_DOWN){select(index+(code==KeyEvent.KEYCODE_CHANNEL_UP?1:-1));consumed.add(code);return true;}
        if(hbb!=null&&hbb.key(code)){consumed.add(code);return true;}
        if(code>=183&&code<=185)return super.dispatchKeyEvent(e);
        if(code==KeyEvent.KEYCODE_DPAD_LEFT&&(hbb==null||!hbb.interactive())){screen(Navigation.Screen.CHANNELS);consumed.add(code);return true;}
        if(code==KeyEvent.KEYCODE_DPAD_CENTER&&hbb!=null&&hbb.onHook()){hbb.blue();consumed.add(code);return true;}
        if(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER){if(index>=0)show(channels.get(index).label(),true);consumed.add(code);return true;}
        return super.dispatchKeyEvent(e);
    }
    @Override protected void onPause() {
        closePlaybackGuide();
        super.onPause();
        resumed = false;
        if (intro != null) {
            main.removeCallbacks(introTimeout);
            intro.pause();
        }
        if (hbb != null) hbb.menu(true);
        stopPlayback();
    }

    @Override protected void onStop() {
        super.onStop();
        releaseIntro();
    }

    @Override protected void onResume() {
        super.onResume();
        OnlineRatings.schedule(this);
        resumed = true;
        if (intro != null) {
            resumeIntro();
        } else if (!applicationOpened) {
            var launchPreferences = getSharedPreferences("app_launch", MODE_PRIVATE);
            if (launchPreferences.getBoolean("intro_started", false)) {
                openApplication();
            } else {
                // Remember the first launch even if the viewer skips the clip or leaves the app.
                launchPreferences.edit().putBoolean("intro_started", true).apply();
                startIntro();
            }
        }
        if (nav.screen == Navigation.Screen.LIVE && index >= 0 && !tuning) select(index);
        else startIdleGuide();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        generation++;
        releaseIntro();
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        epgIo.shutdownNow();
        stopPlayback();
        nativeEpgProbe.close();
        if (hbb != null) hbb.close();
        super.onDestroy();
    }
}
